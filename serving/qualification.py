"""Run the packaged broker-free qualification on a fresh local PostgreSQL database."""
import argparse
from collections import Counter
from concurrent.futures import ThreadPoolExecutor
import math
import ctypes
from hashlib import sha256
import json
import os
from pathlib import Path
import secrets
import signal
import socket
import subprocess
import sys
import time
from urllib.error import HTTPError, URLError
from urllib.parse import urlencode
from urllib.request import Request, urlopen

from indexlab.models import Engine
from indexlab.pipeline import explain
from indexlab.law import mix
from indexlab.verify import oracle
from research.clock import encode
from .worker import Worker


def await_value(fetch, description, seconds=35):
    deadline=time.monotonic()+seconds
    while time.monotonic()<deadline:
        value=fetch()
        if value:
            return value
        time.sleep(.08)
    raise AssertionError(description)


def free_port():
    with socket.socket() as listener:
        listener.bind(("127.0.0.1",0))
        return listener.getsockname()[1]


def command(*args, **kwargs):
    return subprocess.run(args,check=True,text=True,capture_output=True,**kwargs).stdout.strip()


def descendants(pid, python_only=True):
    if os.name=="nt":
        selected="if ($_.Name -like 'python*.exe') { $_.ProcessId }" if python_only else "$_.ProcessId"
        result=command("powershell","-NoProfile","-Command",
                       "$p=Get-CimInstance Win32_Process; function Find-Child([int]$owner) "
                       "{ $p | Where-Object ParentProcessId -eq $owner | ForEach-Object "
                       "{ "+selected+"; Find-Child $_.ProcessId } }; Find-Child "+str(pid))
        return [int(x) for x in result.split()]
    return [int(p) for p in Path(f"/proc/{pid}/task/{pid}/children").read_text().split()]


def pause(pid,stop):
    if os.name!="nt":
        os.kill(pid,signal.SIGSTOP if stop else signal.SIGCONT)
        return
    lib=ctypes.windll.kernel32
    lib.OpenProcess.restype=ctypes.c_void_p
    process=lib.OpenProcess(0x0800,False,pid)
    if not process:
        raise OSError("Cannot open fixture worker")
    try:
        fn=ctypes.windll.ntdll.NtSuspendProcess if stop else ctypes.windll.ntdll.NtResumeProcess
        status=fn(ctypes.c_void_p(process))
        assert status==0,status
    finally:
        lib.CloseHandle(ctypes.c_void_p(process))


class Run:
    def __init__(self,args):
        self.args=args
        self.out=args.out
        self.out.mkdir(parents=True)
        self.port=free_port()
        self.dbport=free_port()
        self.name="sentinel_10a_"+secrets.token_hex(6)
        self.password=secrets.token_urlsafe(32)
        self.bearer=secrets.token_urlsafe(48)
        self.pin=sha256((args.artifacts/"catalog.json").read_bytes()).hexdigest()
        self.catalog=json.loads((args.artifacts/"catalog.json").read_bytes())
        self.model=self.catalog["model"]["id"]
        self.cuts={c["slot"]:c["id"] for c in self.catalog["cuts"]}
        self.app=None
        self.code=Path.cwd()
        self.extra_env={}
        self.logs=0

    def database(self):
        env=os.environ|{"POSTGRES_PASSWORD":self.password,"POSTGRES_DB":self.name}
        subprocess.run(["docker","run","--detach","--pull","never","--name",self.name,
                        "--label","sentinel.phase=snt-10a","-p",f"127.0.0.1:{self.dbport}:5432",
                        "-e","POSTGRES_PASSWORD","-e","POSTGRES_DB",self.args.image],
                       env=env,check=True,capture_output=True)
        self.wait_db()

    def wait_db(self):
        await_value(lambda:subprocess.run(["docker","exec",self.name,"pg_isready","-h","127.0.0.1","-U","postgres","-d",self.name],
                    capture_output=True).returncode==0,"database ready")

    def sql(self,sql):
        return command("docker","exec",self.name,"psql","-X","-v","ON_ERROR_STOP=1","-U","postgres",
                       "-d",self.name,"-qAt","-c",sql)

    def launch(self,artifacts=None):
        self.logs+=1
        self.log=(self.out/f"app-{self.logs}.jsonl").open("wb")
        env={k:v for k,v in os.environ.items() if not k.startswith(("SENTINEL_","SPRING_"))}
        config=dict(DB_URL=f"jdbc:postgresql://127.0.0.1:{self.dbport}/{self.name}", DB_USER="postgres",
                    DB_PASSWORD=self.password, DB_NAME=self.name, PORT=str(self.port), DB_POOL_TIMEOUT_MS="750",
                    REFERENCE_READ_BEARER=self.bearer, FORECAST_ENABLED="true", FORECAST_BEARER=self.bearer, FORECAST_PYTHON=sys.executable,
                    FORECAST_CODE=str(self.code), FORECAST_ARTIFACTS=str((artifacts or self.args.artifacts).resolve()),
                    FORECAST_CATALOG_SHA256=self.pin)
        env.update({"SENTINEL_"+k:v for k,v in config.items()})
        env.update(dict(SENTINEL_FORECAST_QUEUE="2",SENTINEL_FORECAST_LEASE_MS="11000",
                        SENTINEL_FORECAST_TIMEOUT_MS="5000",SENTINEL_FORECAST_POLL_MS="50"))
        env.update(self.extra_env)
        flags=subprocess.CREATE_NO_WINDOW if os.name=="nt" else 0
        self.app=subprocess.Popen(["java","-jar",self.args.jar],env=env,stdout=self.log,stderr=subprocess.STDOUT,
                                  creationflags=flags)

    def stop(self):
        if self.app and self.app.poll() is None:
            if os.name=="nt":
                command("taskkill","/PID",str(self.app.pid),"/T","/F")
            else:
                for pid in descendants(self.app.pid):
                    os.kill(pid,signal.SIGKILL)
                self.app.kill()
            self.app.wait(timeout=15)
        if self.app:
            self.log.close()

    def http(self,path="",status=200,method="GET",auth=True,parameters=None):
        suffix="?"+urlencode(parameters) if parameters else ""
        req=Request(f"http://127.0.0.1:{self.port}/api/private/v1/forecasts"+path+suffix,method=method,
                    headers={"Authorization":"Bearer "+self.bearer} if auth else {})
        try:
            with urlopen(req,timeout=4) as response:
                actual,body=response.status,response.read()
        except HTTPError as e:
            actual,body=e.code,e.read()
        assert actual==status,(path,actual,status)
        return json.loads(body) if body else None

    def ready(self):
        def check():
            assert self.app.poll() is None, f"Packaged application exited. See private log {self.logs}."
            try:
                return self.http("/readiness")["ready"]
            except (URLError,AssertionError) as error:
                if isinstance(error,AssertionError) and error.args[0][1]!=503:
                    raise
                return False
        await_value(check,"application readiness")

    def submit(self,slot,horizon,status=200,profile="MARKET_ONLY",model=None):
        return self.http("",status,"POST",parameters=dict(cut=self.cuts[slot],model=model or self.model,
                         horizon=horizon,profile=profile)).get("id")

    def status(self,job):
        return self.http("/"+job)

    def result(self,job):
        def check():
            view=self.status(job)
            assert view["state"] not in {"FAILED","WITHDRAWN"},view
            return self.http("/"+job+"/result") if view["publishedAt"] else None
        return await_value(check,"result visibility")

    def metrics(self,name):
        url=f"http://127.0.0.1:{self.port}/actuator/metrics/{name}"
        try:
            with urlopen(Request(url,headers={"Authorization":"Bearer "+self.bearer}),timeout=3) as response:
                return json.loads(response.read())["measurements"]
        except HTTPError:
            return []

    def exercise(self):
        self.database()
        self.launch()
        self.ready()
        self.http("/catalog",401,auth=False)
        self.submit("complete","M2",422)
        for profile in ("FINANCIAL","GMIE_SYNTHETIC","COMBINED"):
            self.submit("complete","M1",422,profile=profile)
        self.submit("complete","M1",422,model="a"*64)
        self.sql("""
            CREATE FUNCTION sentinel.test_publication_stop() RETURNS trigger LANGUAGE plpgsql AS $$
            BEGIN
                IF NEW.visible_at IS NOT NULL THEN RAISE EXCEPTION 'fixture witness interruption'; END IF;
                RETURN NEW;
            END $$;
            CREATE TRIGGER test_publication_stop BEFORE UPDATE ON sentinel.forecast_job
            FOR EACH ROW EXECUTE FUNCTION sentinel.test_publication_stop();
            """)
        with ThreadPoolExecutor(8) as pool:
            duplicates=list(pool.map(lambda _:self.submit("complete","M1"),range(8)))
        assert len(set(duplicates))==1
        first=duplicates[0]
        second=self.submit("complete","M3")
        self.submit("complete","M5",429)
        await_value(lambda:self.status(first)["state"]=="PREPARED","persisted before witness")
        self.http("/"+first+"/result",409)
        committed=self.sql(f"SELECT result_digest FROM sentinel.forecast_job WHERE id='{first}'")
        self.stop()
        self.sql("DROP TRIGGER test_publication_stop ON sentinel.forecast_job")
        self.launch()
        self.ready()
        initial=self.result(first)
        assert initial["resultDigest"]==committed and initial["attempt"]==1
        jobs={("complete","M1"):first,("complete","M3"):second}
        timings=[]
        for slot in ("complete","partial"):
            for h in self.catalog["model"]["horizons"]:
                start=time.perf_counter()
                job=jobs.get((slot,h)) or self.submit(slot,h)
                jobs[slot,h]=job
                r=self.result(job)
                timings.append(dict(slot=slot,horizon=h,wallMillis=(time.perf_counter()-start)*1000,
                                    inferenceNanos=r["inferenceNanos"],validationNanos=r["validationNanos"]))
        worker=Worker(self.args.artifacts,self.pin)
        count=dict(companyIssued=0,companyWithheld=0,indexIssued=0,indexWithheld=0,numericalForecasts=0)
        independent=Counter()
        for (slot,h),job in jobs.items():
            row=self.result(job)["result"]
            cut=self.cuts[slot]
            _,batch,_=worker.cuts[cut]
            engine=Engine(h,worker.fits[h],batch)
            laws,diagnostics=engine.laws(0)
            choice=worker.choices[h]
            expected=explain(engine,0,laws.copy(),diagnostics,choice)
            if "bottom" in laws:
                laws["hybrid"]=mix(laws["bottom"],laws[choice["references"]["brier"]],choice["bottomMass"])
            for k,law in laws.items():
                oracle(independent,row["anchor"],law.points,law.mass,row["estimates"][k])
            for key,value in expected.items():
                assert row[key]==value or key=="companies",key
            for actual,reference in zip(row["companies"],expected["companies"],strict=True):
                for key in reference:
                    assert actual[key]==reference[key],key
                if actual["distribution"] is not None:
                    from constituent.law import forecast
                    i=next(i for i,x in enumerate(expected["companies"]) if x["listing"]==actual["listing"])
                    direct=forecast([engine.loc[i]],[engine.scale[i]],engine.atoms[:,i],
                                    [actual["anchor"]],[worker.cuts[cut][2][i].tick])
                    output=actual["distribution"]
                    assert output=={k:v[0].tolist() for k,v in direct.items()}
                    atoms=sorted(float(engine.loc[i]+engine.scale[i]*x) for x in engine.atoms[:,i])
                    size=len(atoms)
                    band=max(float(worker.cuts[cut][2][i].tick)/actual["anchor"],.0001)
                    counts=[sum(x < -band for x in atoms),sum(-band<=x<=band for x in atoms),sum(x>band for x in atoms)]
                    assert output["probabilities"]==[x/size for x in counts]
                    for rank,q in zip((5,10,50,90,95),output["quantiles"],strict=True):
                        assert abs(atoms[(rank*size+99)//100-1]-q)<1e-12
                    err=abs(math.fsum(atoms)/size-output["mean"])*actual["anchor"]
                    independent["cashLaws"]+=1
                    independent["maxCashPriceError"]=max(independent["maxCashPriceError"],err)

            count["companyIssued"]+=row["modeledCount"]
            count["companyWithheld"]+=50-row["modeledCount"]
            count["indexIssued"]+=row["indexStatus"]=="ISSUED"
            count["indexWithheld"]+=row["indexStatus"]=="WITHHELD"
            count["numericalForecasts"]+=row["modeledCount"]+len(row["estimates"])
        assert count==dict(companyIssued=891,companyWithheld=9,indexIssued=9,indexWithheld=9,numericalForecasts=981),count
        assert independent["cashLaws"]==891 and independent["laws"]==90
        assert independent["maxCashPriceError"]<1e-8 and independent["maxPointError"]<1e-8
        assert independent["maxVarianceError"]<1e-7
        subject=initial["result"]["instrument"]
        url="/"+first+"/subjects/"+subject
        maturity=initial["result"]["settlement"]
        assert self.http(url)["outcome"]=="PENDING"
        self.sql(f"""INSERT INTO sentinel.forecast_outcome_evidence(job_id,subject,revision,disposition,
                     observed_as_of,evidence_expires_at)
                     VALUES ('{first}','{subject}','{'a'*64}','MATURE',{maturity+1},clock_timestamp()+interval '1 day')""")
        await_value(lambda:self.http(url)["outcome"]=="MATURE","mature outcome visibility")
        self.sql(f"""INSERT INTO sentinel.forecast_outcome_evidence(job_id,subject,revision,predecessor,disposition,
                     observed_as_of,evidence_expires_at)
                     VALUES ('{first}','{subject}','{'b'*64}','{'a'*64}','MISSING',{maturity+2},
                             clock_timestamp()+interval '1 day')""")
        await_value(lambda:self.http(url)["outcome"]=="MISSING","missing outcome correction visibility")
        assert self.result(first)["resultDigest"]==committed
        # Check process and database restart against already-issued immutable revisions.
        children=descendants(self.app.pid)
        assert children
        if os.name=="nt":
            command("taskkill","/PID",str(children[-1]),"/F")
        else:
            for child in children:
                os.kill(child,signal.SIGKILL)
        self.ready()
        replay=self.submit("replay","M1")
        historical=self.result(replay)
        assert historical["result"]["sourceDisposition"]=="HISTORICAL_REPLAY"
        assert self.submit("replay","M1")==replay
        assert self.result(first)["resultDigest"]==committed
        command("docker","stop",self.name)
        self.http("/"+first+"/result",503)
        command("docker","start",self.name)
        self.wait_db()
        assert self.result(first)["resultDigest"]==committed
        resources={}
        if os.name=="nt":
            pids=[self.app.pid]+descendants(self.app.pid,python_only=False)
            snapshot=command("powershell","-NoProfile","-Command",
                "Get-Process -Id "+",".join(map(str,pids))+" | Select-Object ProcessName,CPU,WorkingSet64,PeakWorkingSet64 | ConvertTo-Json -Compress")
            resources["processSnapshot"]=json.loads(snapshot)
        self.http("/authority/"+self.cuts["partial"]+"/revoke",204,"POST")
        self.http("/"+jobs["partial","M1"]+"/result",410)
        assert self.status(jobs["partial","M1"])["state"]=="WITHDRAWN"
        alternative=self.result(self.submit("partial-direct","M1"))["result"]
        assert alternative["indexStatus"]=="WITHHELD" and alternative["indexReason"]=="INCOMPLETE_BASKET"
        assert alternative["selected"]=="hybrid" and len(alternative["estimates"])==7 and alternative["modeledCount"]==49
        # Interrupt the database while a separate replay request has an active lease.
        children=descendants(self.app.pid)
        for child in reversed(children):
            pause(child,True)
        interrupted=self.submit("replay","M10")
        try:
            await_value(lambda:self.status(interrupted)["state"]=="RUNNING","database interruption active lease",4)
            command("docker","stop","-t","0",self.name)
        finally:
            for child in children:
                pause(child,False)
        self.http("/"+interrupted,503)
        command("docker","start",self.name)
        self.wait_db()
        assert self.result(interrupted)["attempt"]>=2
        # Force an old lease to expire while its worker is held at the process boundary.
        children=descendants(self.app.pid)
        for child in reversed(children):
            pause(child,True)
        retry=self.submit("replay","M3")
        try:
            await_value(lambda:self.status(retry)["state"]=="RUNNING","worker holds lease",4)
            self.sql(f"UPDATE sentinel.forecast_job SET lease_until=clock_timestamp()-interval '1 second' WHERE id='{retry}'")
        finally:
            for child in children:
                pause(child,False)
        assert self.result(retry)["attempt"]==2
        children=descendants(self.app.pid)
        for child in reversed(children):
            pause(child,True)
        exhausted=self.submit("replay","M25")
        try:
            await_value(lambda:self.status(exhausted)["state"]=="RUNNING","worker started final attempt",4)
            self.sql(f"""UPDATE sentinel.forecast_job SET lease_until=clock_timestamp()-interval '1 second',
                       attempt=3 WHERE id='{exhausted}'""")
        finally:
            for child in children:
                pause(child,False)
        await_value(lambda:self.status(exhausted)["state"]=="FAILED","retry exhaustion")
        assert self.status(exhausted)["reason"]=="LEASE_EXHAUSTED"
        self.http("/"+exhausted+"/result",409)
        # Revoke a grant while the worker holds an in-progress lease. It cannot persist a payload.
        children=descendants(self.app.pid)
        for child in reversed(children):
            pause(child,True)
        blocked=self.submit("replay","M5")
        try:
            await_value(lambda:self.status(blocked)["state"]=="RUNNING","running at revocation",4)
            self.http("/authority/"+self.cuts["replay"]+"/revoke",204,"POST")
        finally:
            for child in children:
                pause(child,False)
        await_value(lambda:self.status(blocked)["state"]=="WITHDRAWN","authority invalidated")
        await_value(lambda:self.sql(f"SELECT state='WITHDRAWN' AND result IS NULL FROM sentinel.forecast_job WHERE id='{blocked}'")=="t",
                    "revocation prevented result")
        self.http("/authority/"+self.model+"/revoke",204,"POST")
        self.http("/"+first+"/result",410)
        assert self.sql("SELECT count(*) FROM sentinel.forecast_job")=="24"
        return dict(counts=count,population=dict(complete=459,partial=459,logicalJobs=24),
                    verified=["duplicate","concurrent_submission","overload","prepared_restart","worker_restart",
                              "database_restart","result_immutability","outcome_witness","revoked_reads",
                              "wrong_horizon","wrong_model","unsupported_profiles","unauthenticated",
                              "historical_replay","expired_fence","revoked_during_inference","database_interruption_active_lease",
                              "selected_withheld_with_direct_diagnostics","retry_exhaustion","mature_to_missing_outcome_revision"],
                    independent=independent,timings=timings,resources=resources,metrics={k:self.metrics("sentinel.forecast."+k) for k in
                        ("artifact.load","catalog.load","inference","validation","persistence","queue.wait","publication")})


def main():
    p=argparse.ArgumentParser()
    p.add_argument("artifacts",type=Path)
    p.add_argument("out",type=Path)
    p.add_argument("--image",default="postgres:16")
    p.add_argument("--jar",default="target/nifty50-sentinel-0.1.0-SNAPSHOT.jar")
    args=p.parse_args()
    run=Run(args)
    try:
        report=run.exercise()
        (args.out/"aggregate.json").write_bytes(encode(report)+b"\n")
        print(report["counts"],report["verified"])
    finally:
        run.stop()
        subprocess.run(["docker","stop",run.name],check=False,capture_output=True)


if __name__=="__main__":
    main()
