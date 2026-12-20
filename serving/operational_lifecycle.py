"""Exercise the forecast route admission boundary and ambiguous failure handling."""
import argparse
from pathlib import Path
import time

from research.clock import encode
from .lane_qualification import LaneRun
from .qualification import await_value, command


def initial(run,job):
    return run.sql(f"""SELECT coalesce((SELECT state FROM sentinel.forecast_lane_outbox
        WHERE job_id='{job}' AND kind='FORECAST'),'ABSENT')""")


def protect_witness(run):
    run.sql("""
        CREATE OR REPLACE FUNCTION sentinel.fixture_hold_witness() RETURNS trigger LANGUAGE plpgsql AS $$
        BEGIN
            IF NEW.visible_at IS NOT NULL THEN RAISE EXCEPTION 'fixture holds witness'; END IF;
            RETURN NEW;
        END $$;
        CREATE TRIGGER fixture_hold_witness BEFORE UPDATE ON sentinel.forecast_job
          FOR EACH ROW EXECUTE FUNCTION sentinel.fixture_hold_witness()
        """)


def settle(run,job,target,i):
    parent="NULL" if i==1 else "'"+("1"*64)+"'"
    run.sql(f"""INSERT INTO sentinel.forecast_outcome_evidence
        (job_id,subject,revision,predecessor,disposition,observed_as_of,evidence_expires_at)
        VALUES ('{job}','NIFTY_50','{str(i)*64}',{parent},'{"MATURE" if i==1 else "MISSING"}',{target+i},
        clock_timestamp()+interval '20 minutes')""")


def exercise(run,reproduce):
    run.database()
    run.sql("CREATE DATABASE "+run.reference)
    run.extra_env["SENTINEL_FORECAST_OUTBOUND_ENABLED"]="false"
    run.extra_env["SENTINEL_FORECAST_OUTBOUND_ATTEMPTS"]="1"
    run.launch()
    run.ready()
    protect_witness(run)
    local=run.submit("complete","M1")
    await_value(lambda:run.status(local)["state"]=="PREPARED","local prepared")
    run.stop()
    run.sql("DROP TRIGGER fixture_hold_witness ON sentinel.forecast_job")
    run.extra_env["SENTINEL_FORECAST_OUTBOUND_ENABLED"]="true"
    run.extra_env["SENTINEL_FORECAST_OUTBOUND_PUBLISH"]="false"
    run.launch()
    run.ready()
    run.result(local)
    assert (initial(run,local)!="ABSENT")==reproduce
    if not reproduce:
        # Admission with an installed route is durable while the publisher is paused.
        staged=run.submit("complete","M3")
        run.result(staged)
        assert initial(run,staged)=="PENDING"
        protect_witness(run)
        admitted=run.submit("complete","M5")
        await_value(lambda:run.status(admitted)["state"]=="PREPARED","authorized prepared")
        run.stop()
        run.sql("DROP TRIGGER fixture_hold_witness ON sentinel.forecast_job")
        run.extra_env["SENTINEL_FORECAST_OUTBOUND_ENABLED"]="false"
        run.launch()
        run.ready()
        assert run.status(admitted)["state"]=="PREPARED"
        second_local=run.submit("partial-direct","M1")
        run.result(second_local)
        assert initial(run,second_local)=="ABSENT"
        run.stop()
        # Restore the same recipient. The old route cannot be silently replaced.
        run.extra_env["SENTINEL_FORECAST_OUTBOUND_ENABLED"]="true"
        expected=run.extra_env["SENTINEL_FORECAST_OUTBOUND_RECIPIENT"]
        run.extra_env["SENTINEL_FORECAST_OUTBOUND_RECIPIENT"]="fixture-other-grant"
        run.launch()
        assert run.app.wait(timeout=25)!=0
        run.stop()
        run.extra_env["SENTINEL_FORECAST_OUTBOUND_RECIPIENT"]=expected
        run.kafka()
        run.reader=run.consumer("normal")
        run.extra_env["SENTINEL_FORECAST_OUTBOUND_PUBLISH"]="true"
        run.launch()
        run.ready()
        run.result(admitted)
        run.delivered(admitted)
        run.delivered(staged)
        assert initial(run,local)=="ABSENT" and initial(run,second_local)=="ABSENT"
        # Park the broker while a new authorized result exhausts its one transport attempt.
        command("docker","pause",run.broker)
        run.paused=True
    failed=run.submit("partial","M1")
    result=run.result(failed)
    await_value(lambda:initial(run,failed)=="FAILED","initial delivery exhausted",40)
    for i in (1,2):
        settle(run,failed,result["result"]["settlement"],i)
        await_value(lambda:run.sql(f"SELECT count(*) FROM sentinel.forecast_outcome_evidence WHERE job_id='{failed}'"
                                  " AND witnessed_at IS NOT NULL")==str(i),"outcome witnessed")
    await_value(lambda:run.sql(f"SELECT count(*) FROM sentinel.forecast_lane_outbox WHERE job_id='{failed}'"
                              " AND kind='OUTCOME'")=="2","outcome terminal accounting")
    states=run.sql(f"SELECT state FROM sentinel.forecast_lane_outbox WHERE job_id='{failed}' AND kind='OUTCOME'")
    assert (states.splitlines()==["SUPPRESSED","SUPPRESSED"])!=reproduce,states
    if not reproduce:
        # An explicit operator retry keeps identity. A fresh bounded attempt also fails while the broker is absent.
        original=run.sql(f"SELECT event_id FROM sentinel.forecast_lane_outbox WHERE job_id='{failed}' AND kind='FORECAST'")
        run.http("/lane/retry/"+original,204,"POST")
        await_value(lambda:initial(run,failed)=="FAILED","explicit retry exhausted")
        assert run.sql(f"SELECT count(*) FROM sentinel.forecast_lane_retry WHERE event_id='{original}'")=="1"
        command("docker","unpause",run.broker)
        run.paused=False
        # Supersede the model after an initial failure. The affected identity gets a tombstone,
        # while the compatible successor is a distinct decision revision.
        from hashlib import sha256
        import shutil,json
        run.stop()
        installation=run.out/"successor"
        shutil.copytree(run.args.artifacts,installation)
        model=json.loads((installation/"model.json").read_bytes())
        model["servingRevision"]="SNT11A-fixture-successor"
        body=encode(model)
        (installation/"model.json").write_bytes(body)
        catalog=json.loads((installation/"catalog.json").read_bytes())
        catalog["model"]["predecessor"]=run.model
        run.model=sha256(body).hexdigest()
        catalog["model"]["id"]=run.model
        card=encode(catalog)
        (installation/"catalog.json").write_bytes(card)
        run.pin=sha256(card).hexdigest()
        run.launch(installation)
        run.ready()
        newer=run.submit("partial","M1")
        assert run.result(newer)["predecessor"]==failed
        run.delivered(newer)
        run.delivered(failed,"INVALIDATION")
        assert run.refsql(f"SELECT kind FROM lane_ref.entry WHERE forecast_id='{failed}'")=="INVALIDATION"
        run.http("/lane/retry/"+original,409,"POST")
        assert run.sql(f"SELECT state FROM sentinel.forecast_lane_outbox WHERE job_id='{failed}'"
                       " AND kind='INVALIDATION'")=="SENT"
    else:
        run.http("/authority/"+run.cuts["partial"]+"/revoke",204,"POST")
        await_value(lambda:run.sql(f"SELECT count(*) FROM sentinel.forecast_lane_outbox WHERE job_id='{failed}'"
                                  " AND kind='INVALIDATION'")=="1","failure invalidation staged")
    return dict(baselineLocalExported=reproduce,failedInitial=1,witnessedOutcomes=2,
                outcomesSuppressed=0 if reproduce else 2,successorDelivered=0 if reproduce else 1,
                rejectedRecipientReplacement=not reproduce,publisherPauseResume=not reproduce)


def main():
    parser=argparse.ArgumentParser()
    parser.add_argument("artifacts",type=Path)
    parser.add_argument("out",type=Path)
    parser.add_argument("--jar",default="target/nifty50-sentinel-0.1.0-SNAPSHOT.jar")
    parser.add_argument("--image",default="postgres:16")
    parser.add_argument("--reproduce",action="store_true")
    args=parser.parse_args()
    run=LaneRun(args)
    try:
        report=exercise(run,args.reproduce)
        (args.out/"aggregate.json").write_bytes(encode(report)+b"\n")
        print(report)
    finally:
        run.shutdown()


if __name__=="__main__":
    main()
