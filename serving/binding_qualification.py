"""Inject malformed worker responses only in a private copy used by the packaged regression."""
import argparse
from pathlib import Path
import shutil
import subprocess

from research.clock import encode
from .qualification import Run, await_value

HOOK = """
_original = Worker.infer
def _malformed(worker, request):
    response = _original(worker, request)
    result = response["result"]
    first = result["companies"][0]
    horizon = request["horizon"]
    if horizon == "M1":
        first.update(listing="foreign-listing",issuer="foreign-issuer",security="foreign-security")
    if horizon == "M3":
        result.update(instrument="foreign-index",sourceCut="foreign-cut",sourceGrant="foreign-grant",sourceSchema="foreign-schema")
    if horizon == "M5":
        other = next(c for c in result["companies"][1:] if c["sector"] == first["sector"])
        first["expectedPoints"] += 100
        other["expectedPoints"] -= 100
    return response
Worker.infer = _malformed
"""


def main():
    cli=argparse.ArgumentParser()
    cli.add_argument("artifacts",type=Path)
    cli.add_argument("out",type=Path)
    cli.add_argument("--jar",default="target/nifty50-sentinel-0.1.0-SNAPSHOT.jar")
    cli.add_argument("--image",default="postgres:16")
    args=cli.parse_args()
    run=Run(args)
    run.code=(args.out/"code").resolve()
    for directory in ("serving","indexrepair","indexlab","constituent","research","src","fixtures","docs"):
        shutil.copytree(directory,run.code/directory,ignore=shutil.ignore_patterns("__pycache__"))
    path=run.code/"serving/worker.py"
    source=path.read_text(encoding="utf-8")
    path.write_text(source.replace('if __name__ == "__main__":',HOOK+'\nif __name__ == "__main__":'),encoding="utf-8")
    run.extra_env={"SENTINEL_FORECAST_ATTEMPTS":"1"}
    try:
        run.database()
        run.launch()
        run.ready()
        for horizon in ("M1","M3","M5"):
            identifier=run.submit("complete",horizon)
            state=await_value(lambda: (v if (v:=run.status(identifier))["state"]=="FAILED" else None),horizon)
            assert state["reason"]=="INFERENCE_CONTRACT"
            assert run.sql(f"select result is null and visible_at is null from sentinel.forecast_job where id='{identifier}'")=="t"
            run.http("/"+identifier+"/result",409)
            run.ready()
        control=run.result(run.submit("complete","M15"))
        assert control["state"]=="ISSUED" and control["result"]["modeledCount"]==50
        result=dict(invalidResponses=3,persisted=0,visible=0,validControlCompanies=50,validControlIndex=1)
        (run.out/"aggregate.json").write_bytes(encode(result)+b"\n")
        print(result)
    finally:
        run.stop()
        subprocess.run(["docker","stop",run.name],check=False,capture_output=True)


if __name__=="__main__":
    main()
