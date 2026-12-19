"""Read-only adapter for a witnessed BasketStore.Revision from an entitled synthetic fixture."""
from decimal import Decimal as D
from .clock import INDEX, M, S, utc

GRIDS = {"MINUTE": "1m", "FIVE_MINUTES": "5m", "FIFTEEN_MINUTES": "15m"}
IDENTITY = ("listing", "company", "issuer", "security", "isin", "sector")
NAME = {"weight": "fraction", "points": "points", "vsIndex": "fraction", "vsSector": "fraction",
        "returnRank": "rank", "sectorRank": "rank", "signedPointRank": "rank", "simple": "fraction"}
DIST = {"points": "points", "equalReturn": "fraction", "conditionalWeightedReturn": "fraction",
        "relative": "fraction", "sampleSd": "fraction", "breadth.net": "fraction",
        "breadth.weightedNet": "fraction", "breadth.upWeight": "fraction", "breadth.downWeight": "fraction",
        "breadth.divergence": "fraction", "concentration.absolutePointHhi": "fraction",
        "concentration.heavySignedPressure": "fraction", "concentration.largestAbsoluteShare": "fraction",
        "concentration.winners": "points", "concentration.losers": "points"}


def visible(chain, t):
    """Resolve only this series' visible linear revision prefix, including explicit withdrawal."""
    by_id = {}
    for r in chain:
        if utc(r["available"]) < t and by_id.setdefault(r["id"], r) != r:
            raise ValueError("BASKET_CONFLICT")
    ordered = sorted(by_id.values(), key=lambda r: utc(r["available"]))
    prior, coordinate = None, None
    for r in ordered:
        if r["predecessor"] != (prior and prior["id"]) or (prior and utc(prior["available"]) >= utc(r["available"])):
            raise ValueError("MISSING_OR_FORKED_PREDECESSOR")
        a = r["state"]
        if a is not None:
            key = (a["profile"], a["start"], a["cut"]["market"], a["cut"]["horizon"])
            if coordinate and key != coordinate:
                raise ValueError("CROSS_SERIES")
            coordinate = key
        prior = r
    return prior if prior and prior["state"] else None


def check(rev, t, now, maximum=M):
    state = rev["state"]
    cut = state["cut"]
    end, known = utc(cut["market"]), utc(cut["knowledge"])
    start = utc(state["start"])
    published = utc(rev["available"])
    if now >= utc(state["retainUntil"]):
        raise PermissionError("BASKET_EXPIRED")
    if state["version"] != "SNT07-1.1" or state["volumeWindow"] != "CLOSING_MINUTE":
        return "UNVERSIONED_WINDOW"
    if not (published < t <= now):
        return "UNPUBLISHED"
    if not (start < end <= known <= utc(state["companyKnownAt"]) <= published and 0 < t-end <= maximum):
        return "STALE_OR_MISALIGNED"
    if not state["referenceHash"] or not state["calendarHash"]:
        return "UNQUALIFIED_REFERENCE"
    inputs = {x["listing"]: x for x in state["inputs"]}
    attr = state["attribution"]
    if (len(state["inputs"]) != 50 or len(inputs) != 50 or len(attr["companies"]) != 50
            or set(inputs) != {x["input"]["listing"] for x in attr["companies"]}
            or state["coverage"]["fullObservedBasket"]["count"] != 50 or attr["status"] != "EXACT"):
        return "PARTIAL_BASKET"
    if attr["tier"] not in ("A", "B") or state["weightAuthority"]["completeness"] != "COMPLETE":
        return "WEIGHT_AUTHORITY"
    for field, boundary in (("start", start), ("end", end)):
        index = state["index"+field.title()]
        if (not index or index["index"] != INDEX or index["calendar"] != state["calendarHash"]
                or not utc(index["observed"]) <= utc(index["known"]) < boundary or now >= utc(index["expires"])):
            return "NO_BENCHMARK"
        for x in inputs.values():
            p = x[field]
            if (not p or x[field+"Status"] != "ELIGIBLE" or not p["rights"] or now >= utc(p["expires"])
                    or not utc(p["lastTradeAt"]) <= utc(p["exchangeAt"]) <= utc(p["durableAt"]) < boundary):
                return "PRICE_PROOF"
    for x in inputs.values():
        if set(x["technical"]) != set(GRIDS):
            return "MISSING_FRAME"
        for f in x["technical"].values():
            if not (utc(f["market"]) <= end and utc(f["inputCut"]) <= utc(f["knownAt"]) < known):
                return "CALCULATION_CLOCK"
    for name in attr["companies"]:
        x = inputs[name["input"]["listing"]]
        if name["status"] != "AVAILABLE" or any(D(x[k]["paise"])/100 != name["input"][k] for k in ("start", "end")):
            return "BASIS_CONFLICT"
    return "AVAILABLE"


def project(rev, t, now, calculations=None, definitions=None):
    status = check(rev, t, now)
    if status != "AVAILABLE":
        return status, {}
    a = rev["state"]
    end = utc(a["cut"]["market"])
    if end-utc(a["start"]) != M:
        return "WRONG_TRAILING_WINDOW", {}
    result = a["attribution"]
    names = {v["input"]["listing"]: v for v in result["companies"]}
    matrix = a["dependence"]
    common = {"basket.age": (t-end)//S, "basket.skew": a["endSkewMillis"],
              "basket.index": result["observedEnd"], "basket.residual": result["intervalResidual"],
              "basket.levelError": result["levelErrorEnd"], "basket.closingMinuteVolume": result["basket"]["volume"]}
    if matrix["status"] == "AVAILABLE" and matrix["psd"]:
        common.update({"panel.basketVariance": matrix["basketVariance"],
                       "panel.meanCorrelation": matrix["averageCompanyCorrelation"]})

    def dist(prefix, source):
        values = {}
        for key in DIST:
            v = source
            for k in key.split("."):
                v = v[k]
            values[prefix+"."+key] = v
        return values

    common.update(dist("basket", result["basket"]))
    out = {INDEX: {k: v for k, v in common.items() if v is not None}}
    for row in a["inputs"]:
        listing = row["listing"]
        n = names[listing]
        if n["input"]["sector"] != row["sector"]:
            raise ValueError("SECTOR_CONFLICT")
        fields = common | dist("sector", result["sectors"][row["sector"]])
        fields.update({"name."+k: n[k] for k in NAME})
        fields["name.originalWeight"] = n["input"]["weight"]
        peers = [v["simple"] for v in names.values() if v["input"]["listing"] != listing
                 and v["input"]["sector"] == row["sector"]]
        if peers and None not in peers:
            fields["name.loo"] = D(n["simple"])-sum(map(D, peers))/len(peers)
        if "panel.basketVariance" in common:
            i, j = (matrix["axis"].index(k) for k in (listing, INDEX))
            fields["panel.indexCovariance"] = matrix["covariance"][i][j]
            fields["panel.indexCorrelation"] = matrix["correlation"][i][j]
        for frame, feature in row["technical"].items():
            if utc(feature["market"]) != end:
                continue
            prefix = GRIDS[frame]+"."
            if calculations is None:
                for k, v in feature["participation"].items():
                    if k == "interval_volume":
                        fields[prefix+k] = v
            else:
                seen = set()
                for metric in calculations[feature["revision"]]:
                    key = metric["definition"]["key"]
                    if definitions is not None and definitions.get(key) != metric["definition"]:
                        raise ValueError("CALCULATION_EDITION")
                    if metric["window"] is not None:
                        key += "/"+str(metric["window"])
                    if key in seen or (metric["value"] is None) == (metric["reason"] is None):
                        raise ValueError("METRIC_CONFLICT")
                    seen.add(key)
                    fields[prefix+key] = metric["value"]
        out[listing] = {k: v for k, v in fields.items() if v is not None}
    return status, out
