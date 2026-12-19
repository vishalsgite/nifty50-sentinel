"""Summarize only approved synthetic aggregates. Never copy forecasts, model files or issuer rows."""
import csv
import json
from pathlib import Path

root = Path("var/08b")
out = root/"summary"
out.mkdir(exist_ok=True)
tables = {"comparison": [], "ablation": [], "uncertainty": []}
for scenario in ("null", "momentum", "reversion"):
    data = json.loads((root/(scenario+"-metrics.json")).read_bytes())
    for horizon, reports in data.items():
        for group in ("company", "index"):
            s = reports[group]
            a = s["candidate"]
            base = dict(scenario=scenario, horizon=horizon, scope=group)
            tables["comparison"].append(base | {k: a[k] for k in (
                "expected", "scored", "coverage", "abstain", "mae", "rmse", "meanAbsoluteReturn",
                "medianAbsoluteReturn", "accuracy", "balanced", "brier", "logLoss", "wis")} |
                dict(benchmarkBrier=s["reference"]["brier"], brierSkill=s["brierSkill"],
                     coverage80=a["intervals"]["80"]["coverage"], coverage90=a["intervals"]["90"]["coverage"]))
            for variant, scores in s["variants"].items():
                tables["ablation"].append(base | dict(variant=variant) | scores)
            for block, stats in s["uncertainty"]["byBlock"].items():
                tables["uncertainty"].append(base | dict(block=block, **stats))
    (out/(scenario+".json")).write_bytes((json.dumps(data, sort_keys=True, separators=(",", ":"))+"\n").encode())
for table, rows in tables.items():
    with (out/(table+".csv")).open("w", encoding="utf8", newline="") as stream:
        fields = list(dict.fromkeys(k for row in rows for k in row))
        writer = csv.DictWriter(stream, fieldnames=fields, lineterminator="\n")
        writer.writeheader()
        writer.writerows(rows)
