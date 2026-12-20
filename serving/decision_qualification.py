"""Sealed, local scheduled-decision qualification with a real database outage."""
import argparse
from datetime import datetime, timedelta, timezone
from hashlib import sha256
import json
from pathlib import Path
import secrets
import subprocess
import time
import uuid

from research.clock import encode
from .qualification import Run, await_value, command


def utc(epoch):
    return datetime.fromtimestamp(epoch,timezone.utc).isoformat()


def wait(epoch):
    while time.time()<epoch:
        time.sleep(min(.25,max(0,epoch-time.time())))


class DecisionRun(Run):
    def __init__(self,args):
        super().__init__(args)
        self.name="sentinel_it_"+secrets.token_hex(6)

    def exercise(self):
        first=(int(time.time())//60+2)*60
        start=first-32*60
        expiry=utc(first+240)
        asset=self.out/"calendar.json"
        asset.write_bytes(encode(dict(schemaVersion=1,scope="SYNTHETIC",id="schedule-fixture",version="1",
            zone="Asia/Kolkata",evidence="schedule-fixture",effectiveFrom=utc(start-86400),
            effectiveTo=utc(start+86400),knownAt=utc(start-60),expiresAt=expiry,
            windows=[dict(phase="SPECIAL_CONTINUOUS",from_=utc(start),to=utc(start+9600))])).replace(b'"from_":',b'"from":'))
        self.extra_env.update(SPRING_PROFILES_ACTIVE="integration",
            SENTINEL_TECHNICAL_FIXTURE_ENABLED="true",SENTINEL_TECHNICAL_CALENDAR_FILE=str(asset.resolve()),
            SENTINEL_TECHNICAL_CALENDAR_SHA256=sha256(asset.read_bytes()).hexdigest(),
            SENTINEL_TECHNICAL_READ_BEARER=self.bearer,SENTINEL_TECHNICAL_OPERATOR_BEARER=secrets.token_urlsafe(40),
            SENTINEL_TECHNICAL_FIXTURE_EXPIRES_AT=expiry,SENTINEL_TECHNICAL_BENCHMARK_SOURCE="synthetic-schedule",
            SENTINEL_TECHNICAL_BENCHMARK_AUTHORITY=str(uuid.uuid4()),SENTINEL_FORECAST_PROSPECTIVE_ENABLED="true",
            SENTINEL_FORECAST_PROSPECTIVE_APPROVAL=str(uuid.uuid4()),SENTINEL_FORECAST_PROSPECTIVE_EXPIRES_AT=expiry,
            SENTINEL_FORECAST_PROSPECTIVE_CASH_RIGHTS="schedule-fixture",SENTINEL_FORECAST_PROSPECTIVE_ELAPSED_MINUTES="32,33,34",
            SENTINEL_FORECAST_QUEUE="18")
        self.launch()
        self.ready()

        def rows():
            return json.loads(self.sql("""
                SELECT json_agg(json_build_object('decision',extract(epoch FROM decision)::bigint,
                    'enrolled',enrolled_at<decision,'attempt',attempted_at IS NOT NULL,'status',disposition,
                    'companies',company_subjects,'index',index_subjects,'horizons',cardinality(horizons),
                    'cut',cut_id IS NOT NULL,'terminal',finalized_at IS NOT NULL) ORDER BY decision)
                    FROM sentinel.prospective_decision
                """))
        starting=rows()
        assert len(starting)==3 and all(r["status"]=="SCHEDULED" and r["enrolled"] for r in starting)
        wait(first+32)
        assert rows()[0]["status"]=="AUTHORITY_UNAVAILABLE"
        wait(first+56)
        # Controlled outage in the isolated DB. The serving JVM remains alive.
        command("docker","stop",self.name)
        wait(first+91)
        command("docker","start",self.name)
        self.wait_db()
        await_value(lambda:rows()[1]["status"]=="MISSED_DEADLINE","expired slot after database recovery",20)
        wait(first+153)
        accounted=rows()
        assert [r["status"] for r in accounted]==["AUTHORITY_UNAVAILABLE","MISSED_DEADLINE","AUTHORITY_UNAVAILABLE"],accounted
        assert [r["attempt"] for r in accounted]==[True,False,True]
        assert all(r["companies"]==50 and r["index"]==1 and r["horizons"]==9 and r["terminal"]
                   and not r["cut"] for r in accounted)
        assert self.app.poll() is None
        assert self.sql("SELECT count(*) FROM sentinel.prospective_forecast_input")=="0"
        assert self.sql("SELECT count(*) FROM sentinel.forecast_job")=="0"
        return dict(slots=accounted,failedAssemblySlots=2,outageSlots=1,missedObligations=1377,
                    V29RecoveryWithoutLateForecast=True,packageSha256=sha256(Path(self.args.jar).read_bytes()).hexdigest())


def main():
    cli=argparse.ArgumentParser(description=__doc__)
    cli.add_argument("artifacts",type=Path)
    cli.add_argument("out",type=Path)
    cli.add_argument("--jar",default="target/nifty50-sentinel-0.1.0-SNAPSHOT.jar")
    cli.add_argument("--image",default="timescale/timescaledb-ha:pg16")
    run=DecisionRun(cli.parse_args())
    try:
        run.database()
        result=run.exercise()
        (run.out/"decision-aggregate.json").write_bytes(encode(result)+b"\n")
        print(result)
    finally:
        run.stop()
        subprocess.run(["docker","stop",run.name],capture_output=True)


if __name__=="__main__":
    main()
