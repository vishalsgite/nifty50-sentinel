"""Independent synthetic SNT-07 Decimal checks. No production formulas imported."""
from decimal import Decimal as D, getcontext
import json
from pathlib import Path

getcontext().prec = 65
source = json.loads(Path("target/basket-oracle-input.json").read_text(), parse_float=D)
state, dep = source["state"], source["dependence"]
errors = {}


def check(group, actual, expected, tolerance=D("1e-25")):
    error = abs(D(actual) - expected)
    assert error <= tolerance, (group, actual, expected, error)
    errors.setdefault(group, []).append(error)


ids = range(1, 51)
qty = {i: D(i * 150) for i in ids}
start = {i: D(10000 + i * 7) / 100 for i in ids}
end = {i: start[i] + D(i * 17 % 23 - 11) / 100 for i in ids}
cap = sum(qty[i] * start[i] for i in ids)
points = {i: qty[i] * (end[i] - start[i]) / 97 for i in ids}
a = {i: start[i] * qty[i] / 97 for i in ids}
check("index", state["reconstructedStart"], cap / 97)
check("index", state["reconstructedEnd"], sum(qty[i] * end[i] for i in ids) / 97)
check("index", state["intervalResidual"], 3 - sum(points.values()))
for i, row in zip(ids, state["companies"], strict=True):
    check("company", row["points"], points[i])
    check("company", row["weight"], 97 * a[i] / cap)
    check("company", row["simple"], end[i] / start[i] - 1)
for s in range(5):
    check("sector", state["sectors"][f"S{s}"]["points"], sum(points[i] for i in ids if i % 5 == s))

times = range(5, 65)
series = [[D((i*t + 7*t*t) % 113 - 56) / 10000 for t in times] for i in ids]
series.append([D(t % 7 - 3) / 1000 for t in times])
for s in range(5):
    group = [i for i in ids if i % 5 == s]
    series.append([sum(a[i] * series[i-1][k] for i in group) / sum(a[i] for i in group) for k in range(60)])


def cov(x, y):
    return (sum(u*v for u, v in zip(x, y, strict=True)) - sum(x)*sum(y)/60) / 59


all_cov = [[cov(x, y) for y in series] for x in series]
for i in range(56):
    for j in range(56):
        check("covariance", dep["covariance"][i][j], all_cov[i][j], D("1e-18"))
        rho = all_cov[i][j] / (all_cov[i][i] * all_cov[j][j]).sqrt()
        check("correlation", dep["correlation"][i][j], rho, D("1e-12"))
variance = sum(a[i]*all_cov[i-1][j-1]*a[j] for i in ids for j in ids)
check("variance", dep["basketVariance"], variance, D("1e-10"))
summary = {k: dict(comparisons=len(x), maximumAbsolute=str(max(x))) for k, x in errors.items()}
print(json.dumps(summary, indent=2))
Path("target/snt07-oracle-summary.json").write_text(json.dumps(summary, indent=2) + "\n")
