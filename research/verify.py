"""Independent calendar, label and grouping oracle over the immutable readback."""
from collections import Counter
from datetime import datetime, timezone, timedelta
from fractions import Fraction
from pathlib import Path
from tempfile import TemporaryDirectory
import json

from .build import run, RIGHTS, NOW
from .store import read

H = {"M1": 1, "M3": 3, "M5": 5, "M10": 10, "M15": 15, "M25": 25, "M30": 30, "M60": 60,
     "REMAINING_SESSION": 119}


def require(ok):
    if not ok:
        raise AssertionError("Independent population or numerical discrepancy")


def audit(path, result):
    def section(k):
        return read(path, result["id"], k, RIGHTS, NOW)
    rows, labels, info, values = (section(k) for k in ("rows", "evaluation", "audit", "inference"))
    index = section("identifiers")
    require(set(index) == set(labels))
    require(len(rows) == len(labels) == len(info) == len(values) == 6426)
    require(set(labels) == set(info) == set(values) == {r["key"] for r in rows})
    base = datetime(2026, 12, 15, 4, 46, tzinfo=timezone.utc)
    by_t = {}
    for day in range(14):
        t = int((base+timedelta(days=day)).timestamp())*1000000
        by_t[t] = day
    from_reference = json.loads(Path("fixtures/reference/synthetic-50-v1.json").read_bytes())
    order = [r["primaryListing"]["id"] for r in from_reference["slices"][0]["members"]]+["NIFTY_50"]
    expected = {(t, k, h) for t in by_t for k in order for h in H}
    counts = Counter()
    for key, label in labels.items():
        record = info[key]
        t, listing, h = record["decision"], record["listing"], record["horizon"]
        require(index[key] == dict(decision=t, listing=listing, horizon=h))
        expected.remove((t, listing, h))
        i, d = order.index(listing), by_t[t]
        start = 3200+d if i == 50 else 110+i+d
        sign = (d+i+(0 if h == "REMAINING_SESSION" else H[h]))%3-1
        change = sign*(2 if i == 50 else Fraction(1, 4))
        u = t+H[h]*60000000
        require(label["end"] == u and label["maturity"] == u+120000000 and label["endpoint"]["source"] == u-1000000)
        require(label["status"] == "MATURE" and Fraction(label["startPrice"]) == start)
        require(Fraction(label["endPrice"]) == start+change and Fraction(label["absolute_change"]) == change)
        require(label["direction"] == ["DOWN", "NEUTRAL", "UP"][sign+1])
        require(abs(Fraction(label["simple_return"])-Fraction(change, start)) < Fraction(1, 10**25))
        require(abs(Fraction(label["percentage_change"])-Fraction(change*100, start)) < Fraction(1, 10**23))
        counts.update(values[key].keys())
    require(not expected)
    for i, fold in enumerate(section("folds")):
        train = 4+i%3
        for k, (assigned, reason) in fold["assignment"].items():
            d = by_t[info[k]["decision"]]
            role = ("EXCLUDED" if i >= 3 and d < train-4 else "TRAIN" if d < train
                    else "EMBARGO" if d in (train, train+3, train+5)
                    else "VALIDATE" if d in (train+1, train+2)
                    else "CALIBRATE" if d == train+4 else "FINAL" if d >= 12 and train == 6
                    else "LOCKED" if d >= 12 else "EXCLUDED")
            require(role == assigned and reason == "MATURE")
    require(result["folds"] == 6)
    result.update(missing=0, duplicates=0, assignmentChecks=6*6426, present=dict(counts))
    return values


def verify():
    Path("var").mkdir(exist_ok=True)
    path = Path("var/snt08a.sqlite")
    reports = []
    for profile in ("MARKET_ONLY", "FINANCIAL", "GMIE_SYNTHETIC"):
        result = run(profile, path)
        values = audit(path, result)
        if not reports:
            market = values
        else:
            require(set(values) == set(market))
            for k in market:
                require(market[k] == {n: v for n, v in values[k].items() if not n.startswith(("financial.", "gmie."))})
        reports.append(result)
    with TemporaryDirectory(dir="var") as temp:
        repeat = run("MARKET_ONLY", Path(temp)/"replay.sqlite")
        require(repeat["id"] == reports[0]["id"])
    return dict(profiles=reports, independentReplay=repeat["id"], realDecisions=0)


if __name__ == "__main__":
    output = verify()
    Path("var/08-population.json").write_bytes((json.dumps(output, indent=2, sort_keys=True)+"\n").encode())
    print([(r["profile"], r["id"], r["observed"]) for r in output["profiles"]])
