"""Causal offline contract over invented, separately generated Java paths."""
from collections import Counter
from pathlib import Path
from concurrent.futures import ProcessPoolExecutor
import json
import hashlib

from ..clock import S, M, D, HORIZONS, INDEX, Member, Event, Contract, digest, utc, encode
from ..labels import freeze, settle, Protocol
from ..store import seal, read

HOME = Path("var/08b")
ASOF = utc("2027-01-08T00:00:00Z")
RIGHTS = Contract("INVENTED_RESEARCH_V1", utc("2027-03-01T00:00:00Z"))
SEEDS = dict(null=80301, momentum=80302, reversion=80303)
CALENDAR = "SYNTHETIC-36x160-1"
VERSION = "SNT08B-PATH-1"
CAT = Path("docs/snt-08a/evidence/catalogue.json")
REFERENCE = Path("fixtures/reference/synthetic-50-v1.json")
MARKET = ("lag1", "lag2", "lag3", "lag4", "lag5", "ew", "elapsed", "remaining")
UNITS = {"lag": "simple fraction/min", "ew": "5 observations alpha=0.4", "elapsed": "minutes",
         "remaining": "minutes", "company": "trailing 5m fraction", "points": "index points",
         "breadth": "weight fraction", "sector": "return/breadth/sample_sd fraction", "rsi": "0..100",
         "correlation": "fraction", "variance": "index points squared", "hhi": "fraction"}
SCHEMA = digest([VERSION, UNITS, hashlib.sha256(CAT.read_bytes()).hexdigest(), Protocol()])
REFERENCE_ID = hashlib.sha256(REFERENCE.read_bytes()).hexdigest()


def members(start, end):
    data = json.loads(REFERENCE.read_bytes())["slices"][0]["members"]
    return [Member(x["companyId"], x["issuerId"], x["securityId"], x["isin"], x["primaryListing"]["id"],
                   "synthetic-"+x["primaryListing"]["id"], x["sectorId"], D(".01"), "CASH_RAW",
                   REFERENCE_ID, CALENDAR, start, end, start-10*S, start, end+M) for x in data] + [
        Member(INDEX, INDEX, INDEX, INDEX, INDEX, INDEX, INDEX, D(1), "PRICE_INDEX",
               REFERENCE_ID, CALENDAR, start, end, start-10*S, start, end+M)]


def quote(m, price, at, delayed):
    observed = at-2*S
    kind = "OFFICIAL_INDEX" if m.listing == INDEX else "CASH_LTP"
    rev = digest([kind, m.listing, price, at, delayed])
    return Event(rev, rev, digest(m), kind, observed, observed, observed+100000, observed+200000,
                 at+S if delayed else at-S, RIGHTS.expires, dict(price=D(price)/100))


def history(stream, t):
    if len(stream) != 6 or any(q.published >= t or q.source != t-(5-i)*M-2*S
                               or q.identity != stream[-1].identity for i, q in enumerate(stream)):
        return {}
    px = [q.value["price"] for q in stream]
    returns = [float(b/a-1) for a, b in zip(px, px[1:])]
    ew = returns[0]
    for value in returns[1:]:
        ew = .6*ew+.4*value
    return dict(zip(MARKET[:5], reversed(returns)), ew=ew)


def make_session(path, day, raw):
    start = utc(raw["start"])
    end = start+160*M
    roster = members(start, end)
    listings = [m.listing for m in roster]
    if (listings[:-1] != raw["listings"] or len(set(listings)) != 51 or raw["length"] != 160 or
            raw["version"] != VERSION or raw["scenario"]["seed"] != SEEDS[path]
            or raw["scenario"]["name"] != path or start != utc("2026-12-01T03:45:00Z")+day*1440*M
            or [f["minute"] for f in raw["measurements"]] != list(range(32, 89, 8))):
        raise ValueError("SOURCE_EDITION")
    prices = raw["prices"]
    predicted = []
    counts = Counter()
    # Delays are attached to packets, including when the same packet is an earlier target's endpoint.
    streams = [[quote(m, row[i], start+j*M, day%6 == 1 and j == 56 and i in (day%50, 50))
                for j, row in enumerate(prices)] for i, m in enumerate(roster)]
    for measure in raw["measurements"]:
        minute = measure["minute"]
        t = start+minute*M
        market = t-M
        published = market+measure["publicationSeconds"]*S
        status = ("LATE" if published > t else "AT_CUT" if published == t else
                  "PARTIAL" if measure["missing"] else "AVAILABLE")
        counts[status] += 1
        features, anchors, outcomes, lineage = {}, {}, {}, {}
        for m, stream in zip(roster, streams):
            past = stream[minute-5:minute+1]
            # Older valid packets can still be observed but cannot supply a contiguous fresh lag.
            x = history(past, t)
            x.update(elapsed=minute, remaining=160-minute)
            features[m.listing] = x
            latest = stream[minute]
            anchors[m.listing] = latest.value["price"] if latest.published < t else None
            lineage[m.listing] = [q.revision for q in past if q.published < t]
            outcomes[m.listing] = {}
            for h, n in HORIZONS.items():
                last = stream[minute+n if n else 160]
                a = freeze(m, t, h, past[-2:], ASOF)
                y = settle(a, [last], ASOF)
                counts[y["status"]] += 1
                outcomes[m.listing][h] = dict(status=y["status"], end=y["end"], maturity=y["maturity"],
                    price=a.quote.value["price"] if a.quote else None, observed=last.value["price"],
                    endpoint=last.revision, direction=y.get("direction"), value=y.get("simple_return"))
        context = {}
        if published < t:
            for prefix, source in (("company", "returns"), ("points", "points"), ("rsi", "rsi")):
                for name, v in zip(listings[:-1], measure[source], strict=True):
                    if v is not None:
                        context[prefix+"/"+name] = float(v)
            for k, v in measure["sector"].items():
                if v is not None:
                    context["sector/"+k] = float(v)
            for k in ("breadth", "correlation", "variance", "hhi"):
                if measure[k] is not None:
                    context[k] = float(measure[k])
        predicted.append(dict(session=start, decision=t, windowEnd=market, published=published, status=status,
                              features=features, anchors=anchors, context=context, outcomes=outcomes, history=lineage,
                              lostWeight=measure["lostWeight"], revision=digest(measure)))
    return dict(rows=predicted, counts=dict(counts), members=roster, packets=streams)


def database(name):
    if name not in SEEDS:
        raise ValueError("UNKNOWN_SCENARIO")
    return HOME/(name+".sqlite")


def generate(name):
    HOME.mkdir(parents=True, exist_ok=True)
    ids, totals = [], Counter()
    with Path("target/08b-"+name+".jsonl").open("rb") as f:
        for day, line in enumerate(f):
            raw = json.loads(line)
            session = make_session(name, day, raw)
            totals.update(session["counts"])
            session["labels"] = [row.pop("outcomes") for row in session["rows"]]
            header = dict(schema=SCHEMA, scenario=raw["scenario"], source=digest(raw), edition=REFERENCE_ID,
                          targets=HORIZONS, calendar=CALENDAR, grant=digest(RIGHTS), expires=RIGHTS.expires,
                          synthetic=True, policy=Protocol(), version=VERSION)
            ids.append(seal(database(name), header, session, RIGHTS, ASOF))
    if len(set(ids)) != 36 or len(ids) != 36 or totals["MATURE"]+totals["NO_ANCHOR"] != 36*8*51*9:
        raise ValueError("OBLIGATION_MISMATCH")
    sections = {"development": ids[:-8], "final": ids[-8:]}
    identity = seal(database(name), dict(schema=SCHEMA, grant=digest(RIGHTS), expires=RIGHTS.expires,
                                         cohort=name, seed=SEEDS[name]), sections, RIGHTS, ASOF)
    return dict(scenario=name, dataset=identity, development=digest(ids[:-8]), sessions=36, counts=totals)


def load(name, dataset, block, rights=RIGHTS, now=ASOF, labels=False):
    path = database(name)
    ids = read(path, dataset, block, rights, now)
    rows = [row for identity in ids for row in read(path, identity, "rows", rights, now)]
    if len(rows) != (224 if block == "development" else 64) or len(set(r["decision"] for r in rows)) != len(rows):
        raise ValueError("GROUP_CONFLICT")
    if labels:
        evaluation = [item for identity in ids for item in read(path, identity, "labels", rights, now)]
        for row, targets in zip(rows, evaluation, strict=True):
            row["outcomes"] = targets
    return digest(ids), rows


if __name__ == "__main__":
    with ProcessPoolExecutor(max_workers=3) as pool:
        report = list(pool.map(generate, SEEDS))
    (HOME/"corpus.json").write_bytes(encode(report))
    print(report)
