"""An actual short-lived cut expires while its qualified forecast waits for delivery."""
import argparse
from datetime import datetime, timedelta, timezone
from hashlib import sha256
import json
from pathlib import Path
import shutil

from research.clock import encode
from .lane_qualification import LaneRun
from .qualification import await_value


def main():
    parser=argparse.ArgumentParser()
    parser.add_argument("artifacts",type=Path)
    parser.add_argument("out",type=Path)
    parser.add_argument("--jar",default="target/nifty50-sentinel-0.1.0-SNAPSHOT.jar")
    parser.add_argument("--image",default="postgres:16")
    args=parser.parse_args()
    run=LaneRun(args)
    try:
        run.database()
        run.sql("CREATE DATABASE "+run.reference)
        run.kafka()
        run.reader=run.consumer("normal")
        installation=run.out/"expiry-catalog"
        shutil.copytree(args.artifacts,installation)
        catalog=json.loads((installation/"catalog.json").read_bytes())
        cut=next(card for card in catalog["cuts"] if card["slot"]=="complete")
        cut["expires"]=(datetime.now(timezone.utc)+timedelta(seconds=28)).isoformat()
        payload=encode(catalog)
        (installation/"catalog.json").write_bytes(payload)
        run.pin=sha256(payload).hexdigest()
        run.launch(installation)
        run.ready()
        run.sql("""
            CREATE FUNCTION sentinel.delay_expiring() RETURNS trigger LANGUAGE plpgsql AS $$
            BEGIN IF NEW.kind='FORECAST' THEN NEW.next_at=clock_timestamp()+interval '40 seconds'; END IF;
            RETURN NEW; END $$;
            CREATE TRIGGER delay_expiring BEFORE INSERT ON sentinel.forecast_lane_outbox
            FOR EACH ROW EXECUTE FUNCTION sentinel.delay_expiring();
        """)
        job=run.submit("complete","M15")
        assert run.result(job)["state"]=="ISSUED"
        await_value(lambda:run.status(job)["state"]=="WITHDRAWN","actual grant expiry",35)
        run.http("/"+job+"/result",410)
        run.sql(f"UPDATE sentinel.forecast_lane_outbox SET next_at=clock_timestamp() WHERE job_id='{job}' AND kind='FORECAST'")
        run.delivered(job,"INVALIDATION")
        assert run.refsql(f"SELECT kind FROM lane_ref.entry WHERE forecast_id='{job}'")=="INVALIDATION"
        counts=run.sql(f"SELECT kind||':'||state FROM sentinel.forecast_lane_outbox WHERE job_id='{job}' ORDER BY revision")
        assert counts.splitlines()==["FORECAST:SUPPRESSED","INVALIDATION:SENT"],counts
        reason=run.refsql(f"SELECT payload->>'disposition' FROM lane_ref.entry WHERE forecast_id='{job}'")
        assert reason=="GRANT_EXPIRED",reason
        # Register a successor of the same frozen numerical model under an explicit revision.
        old=run.submit("partial-direct","M15")
        original=run.result(old)
        run.delivered(old)
        run.stop()
        successor=run.out/"successor-catalog"
        shutil.copytree(installation,successor)
        model=json.loads((successor/"model.json").read_bytes())
        model["servingRevision"]="SNT10B-synthetic-successor"
        model_bytes=encode(model)
        (successor/"model.json").write_bytes(model_bytes)
        catalog["model"]["predecessor"]=run.model
        run.model=sha256(model_bytes).hexdigest()
        catalog["model"]["id"]=run.model
        payload=encode(catalog)
        (successor/"catalog.json").write_bytes(payload)
        run.pin=sha256(payload).hexdigest()
        run.launch(successor)
        run.ready()
        new=run.submit("partial-direct","M15")
        replacement=run.result(new)
        assert replacement["predecessor"]==old and replacement["resultDigest"]==original["resultDigest"]
        run.delivered(new)
        run.delivered(old,"INVALIDATION")
        assert run.status(old)["state"]=="SUPERSEDED"
        run.http("/"+old+"/result",410)
        revision=run.refsql(f"""SELECT payload->>'predecessor' FROM lane_ref.entry
                              WHERE forecast_id='{new}' AND kind='FORECAST'""")
        assert revision==old
        result=dict(expiredInBacklog=1,forecastDeliveries=0,invalidationDeliveries=1,reason=reason,
                    superseded=1,successorIssued=1,forecastDigestPreserved=True)
        (run.out/"aggregate.json").write_bytes(encode(result)+b"\n")
        print(result)
    finally:
        run.shutdown()


if __name__=="__main__":
    main()
