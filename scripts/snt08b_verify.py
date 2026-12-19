"""Independent readback checks. Accept the trusted forecast manifest digest, never a serialized estimator."""
from collections import Counter
from dataclasses import replace
from fractions import Fraction
import json
import math
import sys
from unittest.mock import patch

from research.baseline.artifacts import restore, environment
from research.baseline.forecast import pinned
from research.baseline.corpus import HOME, ASOF, RIGHTS, load
from research.clock import HORIZONS, INDEX, M
from research.store import read


def require(ok):
    if not ok:
        raise AssertionError("Verification discrepancy")


def verify(pin):
    scenario = pin["scenario"]
    dataset = pin["dataset"]
    trained = restore(pin["model"], scenario, dataset, RIGHTS, ASOF)
    for invalid, at in [(replace(RIGHTS, revoked=True), ASOF), (RIGHTS, RIGHTS.expires)]:
        try:
            restore(pin["model"], scenario, dataset, invalid, at)
        except PermissionError:
            continue
        raise AssertionError("invalid rights")
    with patch("research.baseline.artifacts.SCHEMA", "wrong"):
        try:
            restore(pin["model"], scenario, dataset, RIGHTS, ASOF)
        except ValueError:
            pass
        else:
            raise AssertionError("incompatible model")
    manifest = read(HOME/"predictions.sqlite", pin["forecast"], "blind", RIGHTS, ASOF)
    _, test = load(scenario, dataset, "final", labels=True)
    report = json.loads((HOME/(scenario+"-metrics.json")).read_bytes())
    require(len(test) == 64 and len(set(r["session"] for r in test)) == 8)
    results, variants, conditions = Counter(), Counter(), Counter()
    maximum = 0.
    for h, minutes in HORIZONS.items():
        errors = {"company": [], "index": []}
        for name, targets in trained["models"].items():
            model = targets[h]
            group = "index" if name == INDEX else "company"
            variants.update(v["kind"] for v in model["variants"].values())
            collection = manifest["forecasts"][name][h]
            require(set(collection) == set(model["variants"]))
            for number, row in enumerate(test):
                y = row["outcomes"][name][h]
                anchor = row["anchors"][name]
                require(y["end"] == (row["decision"]+minutes*M if minutes else row["session"]+160*M))
                require(y["maturity"] == y["end"]+120000000)
                if not anchor:
                    require(y["status"] == "NO_ANCHOR")
                    results["noAnchor"] += 1
                    continue
                a, b = Fraction(anchor), Fraction(y["observed"])
                band = max(1 if name == INDEX else Fraction(1, 100), a/10000)
                answer = "UP" if b-a > band else "DOWN" if a-b > band else "NEUTRAL"
                require(y["direction"] == answer and abs(Fraction(y["value"])-(b-a)/a) < Fraction(1, 10**25))
                results["labels"] += 1
            for variant, out in collection.items():
                conditions.update(out["status"])
                require(len(out["status"]) == 64 and len(out["ids"]) == len(set(out["ids"])))
                require(out["unit"] == ("points" if name == INDEX else "INR/share"))
                for j, i in enumerate(out["ids"]):
                    row = test[i]
                    y = row["outcomes"][name][h]
                    a = float(row["anchors"][name])
                    prob, q = out["probabilities"][j], out["quantiles"][j]
                    require(a == out["price"][j] and len(prob) == 3 and all(0 <= p <= 1 for p in prob))
                    require(abs(math.fsum(prob)-1) < 1e-12 and len(q) == 5 and sorted(q) == q)
                    require(math.isclose(out["movement"][j], a*out["pointReturn"][j], abs_tol=1e-12))
                    require(math.isclose(out["pointPrice"][j], a+out["movement"][j], rel_tol=1e-12))
                    require(all(math.isclose(a+a*v, level, rel_tol=1e-12) for v, level in zip(q, out["priceQuantiles"][j])))
                    if variant == model["candidate"]:
                        errors[group].append((math.fsum((p-(y["direction"] == k))**2
                                                       for p, k in zip(prob, ("DOWN","NEUTRAL","UP"))),
                                              abs(float(y["observed"])-out["pointPrice"][j])))
        for group, items in errors.items():
            candidate = report[h][group]["candidate"]
            require(len(items) == candidate["scored"])
            for k, loss in enumerate(("brier", "mae")):
                discrepancy = abs(math.fsum(x[k] for x in items)/len(items)-candidate[loss])
                maximum = max(maximum, discrepancy)
                require(discrepancy < 1e-10)
    require(results["labels"]+results["noAnchor"] == 29376)
    require(sum(conditions.values()) == sum(variants.values())*64)
    return dict(results=results, variants=variants, dispositions=conditions, maxMetricError=maximum,
                rejected=["revoked", "expired", "schema"])


if __name__ == "__main__":
    doc = pinned(sys.argv[1])
    report = dict(forecastManifest=sys.argv[1], **doc, environment=environment())
    report["audit"] = {pin["scenario"]: verify(pin) for pin in doc["outputs"]}
    (HOME/"summary"/"verification.json").write_bytes((json.dumps(report, indent=2, sort_keys=True)+"\n").encode())
    print(report["audit"])
