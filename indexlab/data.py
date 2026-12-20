"""Separate feature snapshots and settlement. Final labels are only requested by evaluation."""
from concurrent.futures import ProcessPoolExecutor
from dataclasses import replace
from pathlib import Path
import json
import random

import numpy as np
from constituent.panel import contextual, book, COLUMNS
from constituent.models import IDS
from research.baseline.corpus import members, history, REFERENCE, REFERENCE_ID, MARKET
from research.clock import Event, Contract, M, S, D, HORIZONS, utc, digest, encode
from research.labels import freeze, settle, Protocol
from research.store import seal, read

HOME = Path("var/09b")
CFG = json.loads(Path("indexlab/protocol.json").read_bytes())
FIRST = utc(CFG["first"])
NOW = utc("2028-05-01T00:00:00Z")
RIGHTS = Contract("INVENTED_RESEARCH_V1",utc("2028-07-01T00:00:00Z"))
CALENDAR = "SNT09B-87x160-UTC"
TARGETS = {h:HORIZONS[h] for h in CFG["horizons"]}
POSITIONS = [x["position"] for x in json.loads(REFERENCE.read_bytes())["slices"][0]["members"]]
Q = np.array([float(D(str(p["investibleWeightFactor"]))*p["sharesOutstanding"]) for p in POSITIONS])
ORIGINAL = np.array([p["fraction"] for p in POSITIONS])
EDITION = digest([REFERENCE_ID, CALENDAR, CFG["divisor"], Q.tolist(), TARGETS, Protocol(), COLUMNS])


def require(condition,reason):
    if not condition:
        raise ValueError(reason)


require(len(Q)==50 and np.array_equal(Q,[p["adjustedShares"] for p in POSITIONS]) and
        (Q>0).all() and abs(ORIGINAL.sum()-1)<1e-12, "REFERENCE")


def database(name):
    require(name in CFG["seeds"],"UNKNOWN_PATH")
    return HOME/(name+".sqlite")


def header(name):
    return dict(name=name,grant=digest(RIGHTS),expires=RIGHTS.expires,edition=EDITION,policy=digest(CFG))


def roster(sid):
    return [replace(m,calendar=CALENDAR) for m in members(sid,sid+160*M)]


def event(m,t,ticks,issue=""):
    at = t-(22 if issue=="STALE" else 2)*S
    rev = digest([digest(m),at,ticks,issue])
    return Event(rev,rev,digest(m),"CASH_LTP" if m.basis=="CASH_RAW" else "OFFICIAL_INDEX",
                 at,at,at+1,at+2,t if issue=="LATE" else at+S,RIGHTS.expires,
                 {"price":D(ticks)/100},withdrawn=issue=="WITHDRAWN")


def issue(day,n,i):
    # Feed faults are attached to quote packets, independent of completed bar evidence.
    if i==49 and n==48 and day%6==0:
        return "MISSING_HEAVY"
    if i==1 and n==56 and day%7==0:
        return "STALE"
    if i==30 and n==64 and day%8==0:
        return "WITHDRAWN"
    if i==50 and n==72 and day%9==0:
        return "LATE"
    return ""


def stream(raw,day,m,i,n):
    flag = issue(day,n,i)
    if flag=="MISSING_HEAVY":
        return []
    return [event(m,m.start+n*M,raw["prices"][n][i],flag)]


def check(name,day,raw):
    require(raw["scenario"]["name"]==name and raw["scenario"]["seed"]==CFG["seeds"][name]
            and raw["version"]==CFG["schema"] and raw["listings"]==IDS and raw["length"]==160
            and utc(raw["start"])==FIRST+day*1440*M
            and [v["minute"] for v in raw["measurements"]]==CFG["decisions"],"SOURCE_CONTRACT")


def features(name,day,raw):
    check(name,day,raw)
    sid = utc(raw["start"])
    people = roster(sid)
    rng = random.Random(CFG["seeds"][name]*100+day)
    result = []
    for measure in raw["measurements"]:
        n = measure["minute"]
        t = sid+n*M
        pub = t-M+measure["publicationSeconds"]*S
        past,quotes,chain = [],[],[]
        for i,m in enumerate(people):
            events = [q for j in range(n-5,n+1) for q in stream(raw,day,m,i,j)]
            a = freeze(m,t,"M1",events[-2:],NOW)
            quotes.append(a.quote)
            past.append(history(events,t) if a.quote and not any(q.withdrawn for q in events) else {})
            chain.append([q.revision for q in events if q.published<t])
        index5 = raw["prices"][n-1][-1]/raw["prices"][n-6][-1]-1
        rows = []
        for i,m in enumerate(people[:-1]):
            q = quotes[i]
            x = dict(past[i],elapsed=n,remaining=160-n)
            if q:
                cells,b = book(freeze(m,t,"M1",[q],NOW),rng,(day+i+n)%23==0)
                chain[i].append(b.revision)
                x.update(cells)
            if past[-1]:
                x.update(indexLag=past[-1]["lag1"],indexEw=past[-1]["ew"])
            x.update(contextual(i,people[:-1],past,measure,t,pub,index5))
            rows.append(dict(session=sid,decision=t,listing=m.listing,identity=digest(m),basis=m.basis,
                        edition=REFERENCE_ID,price=float(q.value["price"]) if q else None,
                        known=q.published if q else None,revision=q.revision if q else None,
                        window=t-M,published=pub,measurement=digest(measure) if pub<t else None,
                        missing=issue(day,n,i),x=x))
        q = quotes[-1]
        ix = dict(past[-1],elapsed=n,remaining=160-n)
        result.append(dict(session=sid,decision=t,day=day,rows=rows,edition=EDITION,history=chain,
                      index=dict(price=float(q.value["price"]) if q else None,revision=q.revision if q else None,
                                 known=q.published if q else None,x=ix,identity=digest(people[-1])),
                      boundary="REBALANCE" if day%11==0 and n==88 else "",
                      observedPoints=measure["points"] if pub<t else None))
    return result


def targets(raw,cut,freeze_time):
    t,sid,day = cut["decision"],cut["session"],cut["day"]
    n = (t-sid)//M
    truth = {}
    for h,minutes in TARGETS.items():
        j = n+minutes if minutes else 160
        u = sid+j*M
        require(t<u<=sid+160*M and u+120*S<freeze_time,"PURGED_OR_UNMATURED")
        start = raw["prices"][n]
        end = raw["prices"][j]
        # Fast path for exact one-packet synthetic cash observations. Independent oracle checks these.
        cash = []
        for i,r in enumerate(cut["rows"]):
            require(not issue(day,j,i),"UNEXPECTED_ENDPOINT_FAULT")
            cash.append((end[i]-start[i])/start[i] if r["price"] and not cut["boundary"] else None)
        m = roster(sid)[-1]
        a = freeze(m,t,h,stream(raw,day,m,50,n),NOW)
        y = settle(a,stream(raw,day,m,50,j),NOW)
        require((a.quote.revision if a.quote else None)==cut["index"]["revision"] and
                y["end"]==u and y["maturity"]<freeze_time,"LABEL_MISMATCH")
        value = float(y["simple_return"]) if y["status"]=="MATURE" and not cut["boundary"] else None
        truth[h] = dict(t=t,end=u,maturity=y["maturity"],h=h,edition=EDITION,
                        anchors=digest([x["revision"] for x in cut["rows"]]),cash=cash,
                        index=value,direction=y.get("direction") if value is not None else None,
                        endpoint=digest([sid,j,end]),indexRevision=y["endpoint"].revision if value is not None else None)
    return truth


def materialize(name):
    sections, hashes = {},[]
    with (HOME/(name+".jsonl")).open("rb") as f:
        for day,line in enumerate(f):
            raw = json.loads(line)
            check(name,day,raw)
            hashes.append(digest(raw))
            for block,(lo,hi) in CFG["blocks"].items():
                if lo<=day<hi:
                    rows = features(name,day,raw)
                    sections.setdefault(block,[]).extend(rows)
                    if block!="final":
                        sections.setdefault(block+"_truth",[]).extend(targets(raw,r,FIRST+hi*1440*M) for r in rows)
    require(len(hashes)==CFG["sessions"],"SESSION_COUNT")
    sections["sources"] = hashes
    return dict(name=name,dataset=seal(database(name),header(name),sections,RIGHTS,NOW))


def block(record,role,rights=RIGHTS,now=NOW):
    name = record["name"]
    def fetch(key):
        return read(database(name),record["dataset"],key,rights,now)
    cuts = fetch(role)
    expected = [FIRST+(day*1440+n)*M for day in range(*CFG["blocks"][role]) for n in CFG["decisions"]]
    require([c["decision"] for c in cuts]==expected,"SESSION_COVERAGE")
    return cuts, None if role=="final" else fetch(role+"_truth")


if __name__=="__main__":
    with ProcessPoolExecutor(max_workers=3) as p:
        records = list(p.map(materialize,CFG["seeds"]))
    (HOME/"datasets.json").write_bytes(encode(records))
    print(digest(records))
