"""Packaged Sentinel, independent Kafka consumer and a separate reference database."""
import argparse
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timedelta, timezone
import json
import os
from pathlib import Path
import secrets
import subprocess
import time
import xml.etree.ElementTree as ET

from research.clock import encode
from .qualification import Run, await_value, command, free_port
from .worker import Worker

KAFKA_TOOLS="/opt/kafka/bin/"


class LaneRun(Run):
    def __init__(self,args):
        super().__init__(args)
        self.broker=self.name.replace("sentinel_10a","sentinel_10b_kafka")
        self.broker_port=free_port()
        self.reference=self.name+"_ref"
        self.topic="sentinel.fixture.lane-c."+secrets.token_hex(6)
        self.recipient="fixture-"+secrets.token_hex(6)
        self.reader=None
        self.wrong=None
        self.paused=False
        self.key=(self.out/"recipient.key").resolve()
        self.key.write_bytes(secrets.token_bytes(32))
        self.bad_key=(self.out/"wrong.key").resolve()
        self.bad_key.write_bytes(secrets.token_bytes(32))
        self.extra_env.update({
            "SENTINEL_FORECAST_QUEUE":"18",
            "SENTINEL_FORECAST_OUTBOUND_ENABLED":"true",
            "SENTINEL_FORECAST_OUTBOUND_BOOTSTRAP":f"127.0.0.1:{self.broker_port}",
            "SENTINEL_FORECAST_OUTBOUND_TOPIC":self.topic,
            "SENTINEL_FORECAST_OUTBOUND_RECIPIENT":self.recipient,
            "SENTINEL_FORECAST_OUTBOUND_RECIPIENT_KEY_FILE":str(self.key),
            "SENTINEL_FORECAST_OUTBOUND_RECIPIENT_EXPIRES_AT":(datetime.now(timezone.utc)+timedelta(hours=1)).isoformat(),
            "SENTINEL_FORECAST_OUTBOUND_SECURITY":"PLAINTEXT",
            "SENTINEL_FORECAST_OUTBOUND_ALLOW_PLAINTEXT":"true",
            "SENTINEL_FORECAST_OUTBOUND_DEADLINE_MS":"1400",
            "SENTINEL_FORECAST_OUTBOUND_POLL_MS":"50"})
        report=next(Path("target/surefire-reports").glob("TEST-*.xml"))
        cp=ET.parse(report).find(".//property[@name='java.class.path']").get("value")
        self.cp=self.out/"reference-classpath.args"
        self.cp.write_text('-classpath "'+cp.replace(chr(92),"/")+'"')

    def kafka(self):
        config={
            "KAFKA_NODE_ID":"1","KAFKA_PROCESS_ROLES":"broker,controller",
            "KAFKA_CONTROLLER_QUORUM_VOTERS":"1@127.0.0.1:9093",
            "KAFKA_CONTROLLER_LISTENER_NAMES":"CONTROLLER",
            "KAFKA_LISTENER_SECURITY_PROTOCOL_MAP":"OUT:PLAINTEXT,IN:PLAINTEXT,CONTROLLER:PLAINTEXT",
            "KAFKA_LISTENERS":"OUT://:9092,CONTROLLER://:9093,IN://:9094",
            "KAFKA_ADVERTISED_LISTENERS":f"OUT://127.0.0.1:{self.broker_port},IN://127.0.0.1:9094",
            "KAFKA_INTER_BROKER_LISTENER_NAME":"IN","KAFKA_OFFSETS_TOPIC_REPLICATION_FACTOR":"1",
            "KAFKA_TRANSACTION_STATE_LOG_REPLICATION_FACTOR":"1","KAFKA_TRANSACTION_STATE_LOG_MIN_ISR":"1",
            "KAFKA_GROUP_INITIAL_REBALANCE_DELAY_MS":"0","KAFKA_AUTO_CREATE_TOPICS_ENABLE":"false",
            "KAFKA_LOG_RETENTION_MS":"3600000","KAFKA_HEAP_OPTS":"-Xms256m -Xmx384m"}
        args=["docker","run","-d","--pull","never","--name",self.broker,"--label","sentinel.phase=snt-10b",
              "-p",f"127.0.0.1:{self.broker_port}:9092"]
        for key in config:
            args.extend(["-e",key])
        subprocess.run(args+["apache/kafka:3.9.0"],env=os.environ|config,check=True,capture_output=True)
        command("docker","exec",self.broker,KAFKA_TOOLS+"kafka-topics.sh","--bootstrap-server","127.0.0.1:9094",
                "--create","--topic",self.topic,"--partitions","1","--replication-factor","1")

    def refsql(self,sql):
        return command("docker","exec",self.name,"psql","-X","-v","ON_ERROR_STOP=1","-U","postgres",
                       "-d",self.reference,"-qAt","-c",sql)

    def refenv(self,denied=False):
        return os.environ|{"SNT10B_REF_"+key:value for key,value in dict(
            TOPIC=self.topic,BOOTSTRAP=f"127.0.0.1:{self.broker_port}",RECIPIENT=self.recipient,
            KEY_FILE=str(self.bad_key if denied else self.key), GROUP="denied" if denied else "reference",
            DATABASE_SCHEMA="lane_ref_denied" if denied else "lane_ref",
            DB=f"jdbc:postgresql://127.0.0.1:{self.dbport}/{self.reference}",DB_PASSWORD=self.password,CRASH_CUT=self.cuts["partial"]).items()}

    def consumer(self,mode,denied=False):
        log=self.out/(f"consumer-{mode}-{denied}.log")
        with log.open("ab") as output:
            return subprocess.Popen(["java","-Duser.timezone=UTC","@"+str(self.cp),"com.zerored.sentinel.forecast.LaneReferenceConsumer",mode],
                                    env=self.refenv(denied),stdout=output,stderr=subprocess.STDOUT,
                                    creationflags=subprocess.CREATE_NO_WINDOW if os.name=="nt" else 0)

    def delivered(self,job,kind="FORECAST"):
        return await_value(lambda:self.refsql(f"""SELECT count(*) FROM lane_ref.entry
                         WHERE forecast_id='{job}' AND kind='{kind}' AND knowledge IS NOT NULL""")!="0",
                         f"{kind} independently witnessed",50)

    def stopped(self,process):
        if process and process.poll() is None:
            if os.name=="nt":
                command("taskkill","/PID",str(process.pid),"/T","/F")
            else:
                process.kill()
            process.wait(timeout=10)

    def exercise_lane(self):
        self.database()
        self.sql("CREATE DATABASE "+self.reference)
        self.kafka()
        self.reader=self.consumer("normal")
        self.wrong=self.consumer("normal",True)
        self.launch()
        self.ready()
        def schedule(horizon):
            begin=time.perf_counter_ns()
            return horizon,self.submit("complete",horizon),begin
        with ThreadPoolExecutor(5) as pool:
            scheduled=dict((h,(i,start)) for h,i,start in pool.map(schedule,self.catalog["model"]["horizons"]))
        first=scheduled["M1"][0]
        worker=Worker(self.args.artifacts,self.pin)
        matching=0
        sql_costs=[]
        for h,(job,begin) in scheduled.items():
            persisted=self.result(job)
            self.delivered(job)
            wire=json.loads(self.refsql(f"SELECT payload::text FROM lane_ref.entry WHERE forecast_id='{job}' AND kind='FORECAST'"))
            result=persisted["result"]
            expected=worker.infer(dict(protocol="SNT10A-1",cut=self.cuts["complete"],model=self.model,horizon=h))["result"]
            assert result==expected==json.loads(wire["forecastJson"]) and wire["digest"]==persisted["resultDigest"]
            assert result["modeledCount"]==50 and result["indexStatus"]=="ISSUED"
            matching+=51
            sql_costs.append(dict(horizon=h,inferenceNanos=persisted["inferenceNanos"],
                                 validationNanos=persisted["validationNanos"],
                                 observedUpperBoundMillis=(time.perf_counter_ns()-begin)/1e6))
        await_value(lambda:self.refsql("SELECT count(*) FROM lane_ref_denied.rejection")!="0","recipient denial")
        assert self.refsql("SELECT count(*) FROM lane_ref_denied.entry")=="0"
        explain_view=self.http("/"+first+"/explainability")
        assert explain_view["selectedForecast"]==explain_view["result"]["estimates"][explain_view["result"]["selected"]]
        sample=explain_view["result"]["companies"][0]
        assert self.http("/"+first+"/explainability/"+sample["listing"])["view"]=="COMPANY"
        assert self.http("/"+first+"/explainability/"+sample["sector"])["view"]=="SECTOR"
        # Keep the full cut above free of deliberate broker or consumer interruptions.
        resource_rows=[json.loads(line) for line in command("docker","stats","--no-stream","--format","{{json .}}",
                                                            self.name,self.broker).splitlines()]
        resources=[dict(cpu=item["CPUPerc"],memory=item["MemUsage"]) for item in resource_rows]
        self.stopped(self.reader)
        self.reader=self.consumer("crash")
        # After Kafka commits, refuse the SQL acknowledgement for the next partial fixture.
        self.sql("""
            CREATE FUNCTION sentinel.reject_lane_ack() RETURNS trigger LANGUAGE plpgsql AS $$
            BEGIN IF NEW.state='SENT' AND NEW.kind='FORECAST' THEN RAISE EXCEPTION 'test ack interruption'; END IF;
            RETURN NEW; END $$;
            CREATE TRIGGER reject_lane_ack BEFORE UPDATE ON sentinel.forecast_lane_outbox
            FOR EACH ROW EXECUTE FUNCTION sentinel.reject_lane_ack();
        """)
        partial=self.submit("partial","M1")
        p=self.result(partial)
        assert p["result"]["indexStatus"]=="WITHHELD" and p["result"]["modeledCount"]==49
        self.delivered(partial)
        assert self.reader.wait(timeout=35)==42
        assert self.sql(f"SELECT state FROM sentinel.forecast_lane_outbox WHERE job_id='{partial}'")=="SENDING"
        self.stop()
        self.stopped(self.wrong)
        command("docker","stop","-t","0",self.name)
        command("docker","start",self.name)
        self.wait_db()
        self.sql("DROP TRIGGER reject_lane_ack ON sentinel.forecast_lane_outbox")
        self.sql(f"""UPDATE sentinel.forecast_lane_outbox SET lease_until=clock_timestamp()-interval '1 second'
                     WHERE job_id='{partial}' AND state='SENDING'""")
        self.reader=self.consumer("normal")
        self.wrong=self.consumer("normal",True)
        self.launch()
        self.ready()
        await_value(lambda:self.sql(f"SELECT state FROM sentinel.forecast_lane_outbox WHERE job_id='{partial}'")=="SENT","ack recovery")
        await_value(lambda:int(self.refsql(f"SELECT deliveries FROM lane_ref.entry WHERE forecast_id='{partial}'"))>=2,"broker duplicate")
        assert self.result(partial)["resultDigest"]==p["resultDigest"]
        # Kafka unavailable while a valid forecast is committed. The separate outbox survives.
        command("docker","pause",self.broker)
        self.paused=True
        diagnostic=self.submit("partial-direct","M1")
        q=self.result(diagnostic)["result"]
        assert q["indexStatus"]=="WITHHELD" and len(q["estimates"])==7
        assert self.sql(f"SELECT state IN ('PENDING','SENDING') FROM sentinel.forecast_lane_outbox WHERE job_id='{diagnostic}'")=="t"
        command("docker","unpause",self.broker)
        self.paused=False
        self.delivered(diagnostic)
        # A deliberately delayed replay remains beyond the producer claim until source revocation.
        self.sql(f"""
            CREATE FUNCTION sentinel.delay_lane_forecast() RETURNS trigger LANGUAGE plpgsql AS $$
            BEGIN IF NEW.payload->>'cut'='{self.cuts["replay"]}' AND NEW.payload->>'horizon'='M3' THEN
                NEW.next_at=clock_timestamp()+interval '20 seconds';
            END IF; RETURN NEW; END $$;
            CREATE TRIGGER delay_lane_forecast BEFORE INSERT ON sentinel.forecast_lane_outbox
            FOR EACH ROW EXECUTE FUNCTION sentinel.delay_lane_forecast();
        """)
        replay=self.submit("replay","M1")
        self.delivered(replay)
        assert self.result(replay)["result"]["sourceDisposition"]=="HISTORICAL_REPLAY"
        banned=self.submit("replay","M3")
        self.result(banned)
        self.http("/authority/"+self.cuts["replay"]+"/revoke",204,"POST")
        self.sql(f"""UPDATE sentinel.forecast_lane_outbox SET next_at=clock_timestamp()
                     WHERE job_id='{banned}' AND kind='FORECAST' AND state='PENDING'""")
        self.delivered(banned,"INVALIDATION")
        assert self.refsql(f"SELECT kind FROM lane_ref.entry WHERE forecast_id='{banned}'")=="INVALIDATION"
        assert self.sql(f"SELECT state FROM sentinel.forecast_lane_outbox WHERE job_id='{banned}' AND kind='FORECAST'")=="SUPPRESSED"
        self.delivered(replay,"INVALIDATION")
        self.http("/"+replay+"/result",410)
        result=self.result(first)
        maturity=result["result"]["settlement"]
        for i,disposition in enumerate(("MATURE","MISSING"),1):
            revision=str(i)*64
            parent="NULL" if i==1 else "'"+("1"*64)+"'"
            self.sql(f"""INSERT INTO sentinel.forecast_outcome_evidence(job_id,subject,revision,predecessor,
                disposition,observed_as_of,evidence_expires_at) VALUES ('{first}','NIFTY_50','{revision}',{parent},
                '{disposition}',{maturity+i},clock_timestamp()+interval '30 minutes')""")
            await_value(lambda:self.refsql(f"""SELECT count(*) FROM lane_ref.entry WHERE forecast_id='{first}'
                AND kind='OUTCOME' AND payload->>'disposition'='{disposition}'""")=="1","settlement independently witnessed")
        self.http("/authority/"+self.model+"/revoke",204,"POST")
        self.delivered(first,"INVALIDATION")
        probe=command("java","-Duser.timezone=UTC","@"+str(self.cp),"com.zerored.sentinel.forecast.LaneReferenceProbe",first,env=self.refenv())
        await_value(lambda:self.sql("SELECT count(*) FROM sentinel.forecast_lane_outbox WHERE state IN ('PENDING','SENDING')")=="0",
                    "fully drained")
        # The independent reference clock and the producer database clock share the test host.
        timing=json.loads(self.sql("""
            SELECT json_agg(json_build_object('horizon',j.horizon,
                     'scheduled',j.scheduled_at,'claimed',j.started_at,'persisted',j.persisted_at,'visible',j.visible_at,
                     'anchorNanos',j.inference_nanos,'validationNanos',j.validation_nanos,
                     'outboxCreated',o.created_at,'publisherClaimed',o.first_claimed_at,'brokerAck',o.kafka_committed_at))
            FROM sentinel.forecast_job j JOIN sentinel.forecast_lane_outbox o ON j.id=o.job_id AND o.kind='FORECAST'
            WHERE j.cut_id=(SELECT id FROM sentinel.forecast_authority WHERE kind='CUT' AND registration->>'slot'='complete')
            """))
        for row in timing:
            job=scheduled[row["horizon"]][0]
            row["consumerKnowledge"]=self.refsql(f"SELECT knowledge FROM lane_ref.entry WHERE forecast_id='{job}' AND kind='FORECAST'")
        outbox=dict((f"{k}:{v}",int(n)) for k,v,n in (line.split("|") for line in self.sql(
            "SELECT kind,state,count(*) FROM sentinel.forecast_lane_outbox GROUP BY kind,state").splitlines()))
        custody=dict((k,int(n)) for k,n in (line.split("|") for line in self.refsql(
            "SELECT kind,count(*) FROM lane_ref.entry GROUP BY kind").splitlines()))
        assert outbox=={"FORECAST:SENT":12,"FORECAST:SUPPRESSED":1,"INVALIDATION:SENT":13,"OUTCOME:SENT":2},outbox
        assert custody=={"FORECAST":12,"INVALIDATION":13,"OUTCOME":2},custody
        assert matching==459
        return dict(all50Expected=459,all50Issued=matching,forecastJobs=13,outbox=outbox,
                    independentCustody=custody,unexplained=0,timing=timing,referenceProbe=probe.split(),
                    consumerDuplicates=int(self.refsql("SELECT sum(deliveries-1) FROM lane_ref.entry")),
                    recipientRejected=int(self.refsql("SELECT count(*) FROM lane_ref_denied.rejection")),
                    horizonCosts=sql_costs,resourceSnapshot=resources,sourceProfile="SYNTHETIC_ONLY",selection="FROZEN")

    def shutdown(self):
        self.stopped(self.reader)
        self.stopped(self.wrong)
        self.stop()
        if self.paused:
            subprocess.run(["docker","unpause",self.broker],check=False,capture_output=True)
        for container in (self.broker,self.name):
            subprocess.run(["docker","stop",container],check=False,capture_output=True)


def main():
    cli=argparse.ArgumentParser()
    cli.add_argument("artifacts",type=Path)
    cli.add_argument("out",type=Path)
    cli.add_argument("--jar",default="target/nifty50-sentinel-0.1.0-SNAPSHOT.jar")
    cli.add_argument("--image",default="postgres:16")
    args=cli.parse_args()
    run=LaneRun(args)
    try:
        evidence=run.exercise_lane()
        (run.out/"aggregate.json").write_bytes(encode(evidence)+b"\n")
        print({k:evidence[k] for k in ("all50Issued","outbox","independentCustody","consumerDuplicates","recipientRejected")})
    finally:
        run.shutdown()


if __name__=="__main__":
    main()
