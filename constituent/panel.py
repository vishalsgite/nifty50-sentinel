"""Synthetic fixture only. Final labels are constructed separately after blind forecasts."""
from collections import Counter
from concurrent.futures import ProcessPoolExecutor
from dataclasses import replace
from pathlib import Path
import json
import random
import statistics

from research.clock import Contract, D, Event, HORIZONS, M, S, digest, encode, utc
from research.baseline.corpus import members, history, MARKET, REFERENCE_ID, REFERENCE
from research.features import join
from research.folds import Plan, schedule
from research.labels import Protocol, freeze, settle
from research.store import seal, read

HOME = Path("var/09a")
CONFIG = json.loads(Path("constituent/protocol.json").read_bytes())
SEEDS = CONFIG["seeds"]
FIRST = utc(CONFIG["first"])
NOW = utc("2027-05-01T00:00:00Z")
RIGHTS = Contract("INVENTED_RESEARCH_V1", utc("2027-06-01T00:00:00Z"))
CALENDAR = "SYNTHETIC-52x160-1"
SESSIONS = tuple(FIRST+i*1440*M for i in range(CONFIG["sessions"]))
ROLES, FREEZES = next(schedule(SESSIONS, Plan(**{k: CONFIG[k] for k in
                          ("train","validation","calibration","evaluation","embargo")})))
WEIGHTS = [x["position"]["fraction"] for x in json.loads(REFERENCE.read_bytes())["slices"][0]["members"]]
GROUPS = dict(A=MARKET, B=("rsi","sma_distance","momentum"), C=("realized_variance","range_position"),
              D=("interval_volume","quote.spread","quote.imbalance"), E=("indexLag","indexEw"),
              F=("peerReturn","peerBreadth","peerDispersion"), G=("relative","peerLag"),
              H=("weight","points","vsIndex"))
COLUMNS = sum(GROUPS.values(), ())
SCHEMA = digest([CONFIG, GROUPS, REFERENCE_ID, Protocol(), CALENDAR, "INR/share", "CASH_RAW"])


def roster(start):
    return [replace(m, calendar=CALENDAR) for m in members(start, start+160*M)]


def packet(m, price, t, late=False):
    at = t-2*S
    key = digest([m.listing, t, price, late])
    return Event(key, key, digest(m), "CASH_LTP" if m.basis=="CASH_RAW" else "OFFICIAL_INDEX",
                 at, at, at+100000, at+200000, t+S if late else t-S, RIGHTS.expires, dict(price=D(price)/100))


def book(anchor, rng, stale):
    t, m = anchor.decision, anchor.member
    at = t-(7 if stale else 2)*S
    p = anchor.quote.value["price"]
    cells = dict(bid=p-D(".01"), ask=p+D(rng.randint(1, 4))/100,
                 bids=rng.randint(1, 1000), asks=rng.randint(1, 1000))
    rev = digest([m.listing, at, cells])
    e = Event(rev, rev, digest(m), "BOOK", at, at, at+1, at+2, at+3, RIGHTS.expires, cells)
    keys = ("quote.spread","quote.imbalance")
    fields, _, _ = join(anchor, [e], NOW, "MARKET_ONLY", keys+("quote.anchor","quote.age"), {}, {})
    return {k: float(fields[k]) for k in keys if k in fields}, e


def contextual(i, people, past, measure, t, published, index5):
    if published < t-M:
        raise ValueError("PRE_WINDOW_PUBLICATION")
    if published >= t or measure.get("withdrawn"):
        return {}
    peers = [j for j,m in enumerate(people) if m.sector == people[i].sector and m.listing != people[i].listing]
    own = measure["returns"][i]
    out = dict(measure["technical"][i], weight=measure["weights"][i], points=measure["points"][i])
    if own is not None and index5 is not None:
        out["vsIndex"] = own-index5
    values = [measure["returns"][j] for j in peers]
    if len(values) >= 2 and None not in values:
        mean = statistics.mean(values)
        out.update(peerReturn=mean, peerBreadth=sum((x>0)-(x<0) for x in values)/len(values),
                   peerDispersion=statistics.stdev(values))
        if own is not None:
            out["relative"] = own-mean
    if peers and all("lag1" in past[j] for j in peers):
        out["peerLag"] = statistics.mean(past[j]["lag1"] for j in peers)
    return {k:v for k,v in out.items() if v is not None}


def source(name, day, raw):
    start = SESSIONS[day]
    people = roster(start)
    if (utc(raw["start"]) != start or raw["scenario"]["seed"] != SEEDS[name]
            or raw["scenario"]["name"] != name or raw["version"] != CONFIG["version"]
            or raw["length"] != 160 or raw["listings"] != [m.listing for m in people[:-1]]
            or [f["minute"] for f in raw["measurements"]] != CONFIG["decisions"]):
        raise ValueError("EDITION")
    streams = [[packet(m, row[i], start+j*M, day%4==1 and j==56 and i in (day%50,50))
                for j,row in enumerate(raw["prices"])] for i,m in enumerate(people)]
    return start, people, streams


def labels(start, people, streams):
    rows = []
    for minute in CONFIG["decisions"]:
        t = start+minute*M
        for m,stream in zip(people[:-1], streams):
            targets = {}
            for h,n in HORIZONS.items():
                a = freeze(m, t, h, [stream[minute]], NOW)
                end = stream[minute+n if n else 160]
                y = settle(a, [end], NOW)
                targets[h] = dict(status=y["status"], end=y["end"], maturity=y["maturity"],
                                  direction=y.get("direction"), value=y.get("simple_return"),
                                  endpoint=end.revision, anchor=a.quote.revision if a.quote else None)
            rows.append(dict(decision=t, listing=m.listing, targets=targets))
    return rows


def build(name, day, raw):
    start, people, streams = source(name, day, raw)
    rng = random.Random(SEEDS[name]*100+day)
    rows, books = [], []
    for measure in raw["measurements"]:
        minute = measure["minute"]
        t = start+minute*M
        published = t-M+measure["publicationSeconds"]*S
        past = [history(stream[minute-5:minute+1], t) for stream in streams]
        idx = streams[-1]
        index5 = float(idx[minute-1].value["price"]/idx[minute-6].value["price"]-1) if all(
            idx[k].published < t for k in (minute-1,minute-6)) else None
        for i,m in enumerate(people[:-1]):
            q = streams[i][minute]
            a = freeze(m,t,"M1",[q],NOW)
            x = dict(past[i], elapsed=minute, remaining=160-minute)
            if a.quote:
                liquid, e = book(a,rng,(day+minute+i)%19==0)
                books.append(e)
                x.update(liquid)
            if past[-1]:
                x.update(indexLag=past[-1]["lag1"], indexEw=past[-1]["ew"])
            x.update(contextual(i, people[:-1], past, measure, t, published, index5))
            rows.append(dict(session=start, decision=t, listing=m.listing, edition=m.edition, basis=m.basis,
                             price=q.value["price"] if a.quote else None, revision=q.revision if a.quote else None,
                             known=q.published if a.quote else None, window=t-M, published=published,
                             measurement=digest(measure) if published<t else None, x=x))
    sections = dict(rows=rows, members=people, packets=streams, books=books, measurements=raw["measurements"])
    if ROLES[start] in FREEZES:
        sections["labels"] = labels(start, people, streams)
    return sections


def db(name):
    if name not in SEEDS:
        raise ValueError("UNKNOWN_PATH")
    return HOME/(name+".sqlite")


def header(name):
    return dict(grant=digest(RIGHTS), expires=RIGHTS.expires, schema=SCHEMA, name=name, synthetic=True)


def generate(name):
    ids, sources, counts = [], [], Counter()
    with (HOME/(name+".jsonl")).open("rb") as f:
        for day,line in enumerate(f):
            raw = json.loads(line)
            sections = build(name, day, raw)
            sources.append(digest(raw))
            ids.append(seal(db(name), header(name) | dict(source=sources[-1]), sections, RIGHTS, NOW))
            for row in sections["rows"]:
                counts["missingAnchor" if not row["price"] else "ready"] += 1
                counts["late" if row["published"] >= row["decision"] else "visible"] += 1
    if len(ids)!=52 or len(set(ids))!=52:
        raise ValueError("SESSION_POPULATION")
    dataset = seal(db(name),header(name),dict(development=ids[:-12],final=ids[-12:],sources=sources),RIGHTS,NOW)
    return dict(name=name,dataset=dataset,development=digest(ids[:-12]),counts=counts)


def load(name, dataset, final, rights, now):
    rights.require(now)
    part = "final" if final else "development"
    ids = read(db(name), dataset, part, rights, now)
    rows, truth = [], []
    for sid,identity in zip(SESSIONS[-12:] if final else SESSIONS[:-12], ids, strict=True):
        group = read(db(name),identity,"rows",rights,now)
        if [(r["session"],r["decision"],r["listing"]) for r in group] != [
                (sid,sid+n*M,m.listing) for n in CONFIG["decisions"] for m in roster(sid)[:-1]]:
            raise ValueError("MISALIGNED_SESSION")
        if ROLES[sid] != "EMBARGO":
            rows.extend(group)
            if not final:
                truth.extend(read(db(name),identity,"labels",rights,now))
    return digest(ids), rows, truth


if __name__ == "__main__":
    with ProcessPoolExecutor(max_workers=3) as pool:
        manifests = list(pool.map(generate, SEEDS))
    (HOME/"datasets.json").write_bytes(encode(manifests))
    print(manifests)
