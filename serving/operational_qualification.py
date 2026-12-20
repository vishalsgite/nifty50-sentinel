"""Run the sealed acquisition fixture and observe persisted operational projection cuts."""
import argparse
from datetime import datetime, timedelta, timezone
from hashlib import sha256
import json
import os
from pathlib import Path
import secrets
import shutil
import subprocess
import uuid
import xml.etree.ElementTree as ET

from research.clock import encode
from .lane_qualification import LaneRun
from .qualification import command

BASKET=Path("src/test/java/com/zerored/sentinel/market/store/BasketPackage.java")
PACKAGE="com.zerored.sentinel.market.store."
HOOK="""
        // A distinct earlier boundary, drawn from the same independently witnessed acquisition stream.
        var previousCompany=company(app,start,CompanyIntelligence.Profile.MARKET_ONLY);
        var previousBasket=store.persist(new Request(Mode.MARKET_ONLY,previousCompany,start.minusSeconds(60),null));
        assertThat(store.witness(previousBasket)).isTrue();
        operationalReady(seed,previousBasket);
        operationalReady(seed,id);
        var projectionResponse=http.send(HttpRequest.newBuilder(URI.create(root
                        +"/api/private/v1/operational-qualification/"+id)).header("Authorization","Bearer "+reader)
                .GET().build(),HttpResponse.BodyHandlers.ofString());
        assertThat(projectionResponse.statusCode()).describedAs(projectionResponse.body()).isEqualTo(200);
        var audited=JSON.readTree(projectionResponse.body()).path("projection");
        assertThat(audited.path("predictorEligible").asBoolean()).isFalse();
        assertThat(audited.path("companies").size()).isEqualTo(50);
        assertThat(audited.path("intelligence").size()).isGreaterThan(0);
"""
READY="""
    private static void operationalReady(MarketQaSupport seed,UUID revision) throws Exception {
        PackagedIntelligenceFixture.await(() -> seed.jdbc.queryForObject(
                "SELECT count(*) FROM "+seed.table("operational_forecast_cut")+" WHERE basket_revision=?",
                Integer.class,revision)==1,java.time.Duration.ofSeconds(15),"independent operational projection");
    }
"""
TAIL="""
        var projectionTable=schema+".operational_forecast_cut";
        PackagedIntelligenceFixture.await(()->jdbc.queryForObject("SELECT count(*) FROM "+projectionTable+
                        " WHERE profile='MARKET_ONLY' AND projection IS NOT NULL",Integer.class)>=3,
                java.time.Duration.ofSeconds(18),"consecutive and corrected operational projections");
        System.out.println("SNT11A OPERATIONAL observed company, sector and benchmark projections with exact withholding");
"""


def patch_fixture(out):
    private=out/"fixture-override"
    private.mkdir()
    source=BASKET.read_text(encoding="utf-8")
    assert '        UUID researchPredecessor=null;' in source
    source=source.replace('        UUID researchPredecessor=null;',HOOK+'\n        UUID researchPredecessor=null;')
    source=source.replace('        var before=clock.now();','        operationalReady(seed,financial);\n        var before=clock.now();')
    source=source.replace("record Pending(UUID original,UUID pending,Request request,Instant before)",
                          "record Pending(UUID original,UUID pending,Request request,Instant before,Instant originalRetain)")
    source=source.replace("new Pending(id,pending,request,before)","new Pending(id,pending,request,before,data.retainUntil())")
    source=source.replace('assertThat(store.read(record.original(),clock.now()).state().attribution().intervalResidual()).isEqualByComparingTo("2");',
        'var recheck=clock.now(); var original=store.read(record.original(),recheck); '
        'if (recheck.isBefore(record.originalRetain())) { assertThat(original).isNotNull(); '
        'assertThat(original.state().attribution().intervalResidual()).isEqualByComparingTo("2"); } '
        'else { assertThat(original).isNull(); System.out.println("SNT11A AUTHORITY original GMIE view expired during restart"); }')
    source=source.replace('    private static UUID company(',READY+'\n    private static UUID company(')
    source=source.replace('        System.out.println("SNT07 BASKET',TAIL+'\n        System.out.println("SNT07 BASKET')
    java=private/"BasketPackage.java"
    java.write_text(source,encoding="utf-8")
    paths=next(Path("target/surefire-reports").glob("TEST-*.xml"))
    cp=ET.parse(paths).find(".//property[@name='java.class.path']").get("value")
    args=private/"compilation.args"
    args.write_text('-classpath "'+cp.replace(chr(92),"/")+'"')
    command("javac","@"+str(args),"-proc:none","-d",str(private),str(java))
    return private


class OperationalRun(LaneRun):
    def __init__(self,args):
        super().__init__(args)
        self.name="sentinel_it_"+secrets.token_hex(6)
        self.broker=self.name.replace("sentinel_it","sentinel_11a_kafka")

    def environment(self,enable):
        env={k:v for k,v in os.environ.items() if not k.startswith(("SENTINEL_","SPRING_"))}
        env.update({
            "SENTINEL_IT_DB_URL":f"jdbc:postgresql://127.0.0.1:{self.dbport}/{self.name}",
            "SENTINEL_IT_DB_USER":"postgres","SENTINEL_IT_DB_PASSWORD":self.password,
            "SENTINEL_SNT02_KAFKA":f"127.0.0.1:{self.broker_port}",
            "SENTINEL_OPERATIONAL_QUALIFICATION_ENABLED":"true" if enable else "false",
            "SENTINEL_OPERATIONAL_QUALIFICATION_APPROVAL":str(uuid.uuid4()),
            "SENTINEL_OPERATIONAL_QUALIFICATION_EXPIRES_AT":(datetime.now(timezone.utc)+timedelta(hours=1)).isoformat()})
        return env

    def child(self,main,directory,extra,override=None,system=None):
        report=next(Path("target/surefire-reports").glob("TEST-*.xml"))
        cp=ET.parse(report).find(".//property[@name='java.class.path']").get("value").split(os.pathsep)
        assertion=next(x for x in cp if "assertj-core-" in x and x.endswith(".jar"))
        folders=[str(Path("target/test-classes").resolve()),assertion]
        if override:
            folders.insert(0,str(override.resolve()))
        cmd=["java","-Duser.timezone=UTC","-Dloader.path="+",".join(folders),
             "-Dloader.main="+PACKAGE+main]
        cmd+=system or []
        cmd+=["-cp",self.args.jar,"org.springframework.boot.loader.launch.PropertiesLauncher",str(directory),*extra]
        stdout=self.out/("sealed-"+main+".log")
        with stdout.open("wb") as log:
            process=subprocess.run(cmd,env=self.environment(override is not None),stdout=log,stderr=subprocess.STDOUT,
                                   timeout=720,creationflags=subprocess.CREATE_NO_WINDOW if os.name=="nt" else 0)
        return process.returncode,stdout

    def operational(self):
        fixture=self.out/"application-fixtures"
        fixture.mkdir()
        override=patch_fixture(self.out)
        package=sha256(Path(self.args.jar).read_bytes()).hexdigest()
        code,log=self.child("PackagedIntelligenceFixture",fixture,["basket"],override)
        trace=log.read_text(encoding="utf-8",errors="replace")
        assert code==0 and "SNT11A OPERATIONAL" in trace,trace[-4000:]
        schema=self.sql("""SELECT table_schema FROM information_schema.tables WHERE table_name='operational_forecast_cut'
          AND table_schema LIKE 'sentinel_snt02_%'""")
        assert len(schema)==47 and schema.startswith("sentinel_snt02_"),schema
        summary=json.loads(self.sql(f"""
            SELECT json_build_object(
              'cuts',(SELECT json_agg(q) FROM (SELECT profile,disposition,count(*) AS n FROM {schema}.operational_forecast_cut GROUP BY 1,2) q),
              'obligations',(SELECT json_agg(w) FROM (SELECT authority_disposition,timing_disposition,count(*) AS n
                     FROM {schema}.operational_forecast_obligation GROUP BY 1,2) w),
              'horizons',(SELECT json_agg(DISTINCT horizon ORDER BY horizon) FROM {schema}.operational_forecast_obligation),
              'uniqueMarketBoundaries',(SELECT count(DISTINCT market_boundary) FROM {schema}.operational_forecast_cut WHERE profile='MARKET_ONLY'),
              'companyCounts',(SELECT json_agg(jsonb_array_length(projection->'companies') ORDER BY recorded_at)
                     FROM {schema}.operational_forecast_cut WHERE projection IS NOT NULL),
              'retainedProjectionFinance',(SELECT count(*) FROM {schema}.operational_forecast_cut q
                    CROSS JOIN LATERAL jsonb_array_elements(q.projection->'companies') x
                    WHERE jsonb_array_length(x->'financialValues')>0),
              'retainedProjectionGmie',(SELECT count(*) FROM {schema}.operational_forecast_cut q
                    WHERE jsonb_array_length(q.projection->'intelligence')>0),
              'projectedMarkets',(SELECT json_agg(p) FROM (SELECT profile,market_boundary,source_witness,recorded_at,assembly_nanos
                    FROM {schema}.operational_forecast_cut ORDER BY market_boundary,recorded_at) p),
              'maxAssemblyMillis',(SELECT max(assembly_nanos)/1000000.0 FROM {schema}.operational_forecast_cut),
              'lateSourceWitnesses',(SELECT count(*) FROM {schema}.operational_forecast_cut WHERE source_witness>market_boundary),
              'marketObservationRows',(SELECT count(*) FROM {schema}.market_observation),
              'marketOutboxRows',(SELECT count(*) FROM {schema}.market_outbox),
              'forecastIssued',(SELECT count(*) FROM {schema}.forecast_job),
              'laneRows',(SELECT count(*) FROM {schema}.forecast_lane_outbox))
            """))
        assert summary["uniqueMarketBoundaries"]==2 and len(summary["horizons"])==9
        assert sum(w["n"] for w in summary["obligations"])==1377
        assert summary["forecastIssued"]==summary["laneRows"]==0
        report=dict(summary=summary,observedCase=[line for line in trace.splitlines()
                    if line.startswith(("SNT07 ALIGNED basketPublished=","SNT07 BASKET","SNT11A OPERATIONAL","SNT11A AUTHORITY"))],
                    jarSha256=package)
        (self.out/"aggregate.json").write_bytes(encode(report)+b"\n")
        print(summary)

    def predecessor_checks(self):
        self.sql("CREATE DATABASE sentinel_intelligence")
        self.sql("CREATE DATABASE sentinel_snt03")
        env=self.environment(False)
        for prefix,db in (("SENTINEL_INTELLIGENCE_IT","sentinel_intelligence"),("SENTINEL_HISTORY_IT_DB","sentinel_snt03")):
            env[prefix+"_URL"]=f"jdbc:postgresql://127.0.0.1:{self.dbport}/{db}"
            env[prefix+"_USER"]="postgres"
            env[prefix+"_PASSWORD"]=self.password
        for dest,source in (("SENTINEL_HISTORY_IT_USER","SENTINEL_IT_DB_USER"),
                            ("SENTINEL_HISTORY_IT_PASSWORD","SENTINEL_IT_DB_PASSWORD")):
            env[dest]=env[source]
        tests=("FinancialPostgresIT,HistoryPostgresIT,TechnicalLedgerIT,CompanyIntelligencePostgresIT,ProspectiveScheduleIT,"
               "CalculationClosureIT#completedSourceRequeuedForWithdrawalHasFourNewOutcomes"
               "+historicalWindowsRetainTheEarliestDirtyCutWhenTheirEndCoalesces"
               "+delayedWithdrawalCommitCannotRewriteAnEarlierKnowledgeCut"
               "+ledgerCommitRecoversFromActualDeadlockAndConnectionTermination")
        log=self.out/"predecessor-tests.log"
        with log.open("wb") as stream:
            # mvn.cmd is the installer-supplied Maven launcher on Windows.
            maven=shutil.which("mvn")
            if maven is None:
                raise RuntimeError("Maven launcher is unavailable")
            cmd=[maven,"-B","-ntp","-o","-Ppostgres-it","-Dtest="+tests,"test"]
            result=subprocess.run(cmd,env=env,stdout=stream,stderr=subprocess.STDOUT,timeout=300)
        import re
        text=log.read_text(encoding="utf-8",errors="replace")
        counts=re.findall(r"Tests run: (\d+), Failures: (\d+), Errors: (\d+), Skipped: (\d+)",text)
        assert counts and result.returncode==0,text[-4000:]
        n,fail,errors,skipped=map(int,counts[-1])
        case=dict(passed=n-fail-errors-skipped,failed=fail,errors=errors,skipped=skipped)
        (self.out/"checks.json").write_bytes(encode(case)+b"\n")
        print(case)

    def capacity(self):
        fixture=self.out/"capacity-fixtures"
        fixture.mkdir()
        code,log=self.child("MarketCapacityIT",fixture,[],system=[
            "-Dsentinel.fixture.analytics=technical-financial-history",
            "-Dsentinel.fixture.rates=50,100,250,500,1000",
            "-Dsentinel.fixture.maximum-seconds="+str(self.args.seconds),
            "-Dsentinel.fixture.continue-rates=true","-Dsentinel.fixture.market-lag-seconds=920"])
        trace=log.read_text(encoding="utf-8",errors="replace")
        results=[json.loads(line.split("SNT02 CAPACITY ",1)[1]) for line in trace.splitlines() if line.startswith("SNT02 CAPACITY {")]
        failures=[line for line in trace.splitlines() if line.startswith("SNT04R TRIAL FAILED")]
        summary=dict(exitCode=code,secondsPerRate=self.args.seconds,trials=results,failures=failures)
        (self.out/"capacity-private.json").write_bytes(encode(summary)+b"\n")
        print(code,len(results),len(failures))
        assert results,trace[-3500:]


def main():
    cli=argparse.ArgumentParser()
    cli.add_argument("artifacts",type=Path)
    cli.add_argument("out",type=Path)
    cli.add_argument("--jar",default="target/nifty50-sentinel-0.1.0-SNAPSHOT.jar")
    cli.add_argument("--image",default="timescale/timescaledb-ha:pg16")
    cli.add_argument("--capacity",action="store_true")
    cli.add_argument("--checks",action="store_true")
    cli.add_argument("--seconds",type=int,default=8)
    args=cli.parse_args()
    run=OperationalRun(args)
    try:
        run.database()
        run.kafka()
        if args.capacity:
            run.capacity()
        elif args.checks:
            run.predecessor_checks()
        else:
            run.operational()
    finally:
        run.shutdown()


if __name__=="__main__":
    main()
