"""SNT-09B-R synthetic evidence. One explicit authority for generation, joins and replay."""
from concurrent.futures import ProcessPoolExecutor
from dataclasses import dataclass
from functools import lru_cache
from pathlib import Path
import json
import random

from constituent.panel import contextual, COLUMNS
from indexlab.data import (FIRST, TARGETS, EDITION, IDS, REFERENCE_ID, roster, require,
                           issue as legacy_issue)
from research.clock import Contract, D, Event, M, S, digest, encode, utc
from research.features import join
from research.baseline.corpus import history
from research.labels import freeze
from research.store import read, seal

HOME = Path("var/09b-r")
CFG = json.loads(Path("indexrepair/protocol.json").read_bytes())
NOW = utc("2028-05-01T00:00:00Z")


@dataclass(frozen=True)
class Grant(Contract):
    phase: str = CFG["schema"]

    def require(self,now):
        if (self.phase!=CFG["schema"] or self.grant!=CFG["grant"] or self.revoked or
                self.population!="SYNTHETIC" or not FIRST<=now<self.expires):
            raise PermissionError("INVALID_AUTHORITY")


RIGHTS = Grant(CFG["grant"],utc("2028-07-01T00:00:00Z"))


@dataclass(frozen=True)
class Context:
    grant: Grant
    replay: int

    def check(self,t):
        if self.grant!=RIGHTS or self.replay<t:
            raise PermissionError("WRONG_PHASE_OR_CLOCK")
        self.grant.require(self.replay)


@lru_cache(maxsize=8192)
def identity(member):
    return digest(member)


def evidence(ctx,m,kind,source,published,value,withdrawn=False,expires=None):
    owner = identity(m)
    expiry = ctx.grant.expires if expires is None else expires
    key = digest([ctx.grant,owner,kind,source])
    revision = digest([key,published,value,withdrawn,expiry])
    return Event(key,revision,owner,kind,source,source,source+1,source+2,published,expiry,
                 value,withdrawn=withdrawn)


def status(ctx,m,e,kind,t,cutoff):
    ctx.check(t)
    if e is None:
        return "MISSING"
    if (e.identity!=identity(m) or e.kind!=kind or not m.eligible(t) or e.source<m.start
            or not e.source<=e.exchange<=e.received<=e.durable<=e.published
            or not max(e.published,t,ctx.replay)<e.expires<=ctx.grant.expires
            or e!=evidence(ctx,m,kind,e.source,e.published,e.value,e.withdrawn,e.expires)):
        return "INVALID_AUTHORITY"
    if e.published>=cutoff:
        return "LATE"
    if e.withdrawn:
        return "WITHDRAWN"
    return "READY"


def event_anchor(ctx,m,r,t):
    # The original paise division produces an integer exponent for whole rupees.
    e = evidence(ctx,m,"CASH_LTP",t-2*S,t-S,dict(price=D(int(D(str(r["price"]))*100))/100))
    require(e.revision==r["revision"] and e.published==r["known"],"ANCHOR_PROOF")
    return freeze(m,t,"M1",[e],ctx.replay)


def book_features(ctx,a,e):
    t = a.decision
    if (a.status!="READY" or status(ctx,a.member,a.quote,"CASH_LTP",t,t)!="READY"
            or not 0<t-a.quote.source<=5*S):
        return {},"INVALID_ANCHOR"
    reason = status(ctx,a.member,e,"BOOK",t,t)
    if reason!="READY" or t-e.source>5*S or e.exchange>=t:
        return {},reason if reason!="READY" else "STALE"
    keys = ("quote.spread","quote.imbalance")
    fields,_,_ = join(a,[e],ctx.replay,"MARKET_ONLY",keys+("quote.anchor","quote.age"),{}, {})
    x = {k:float(fields[k]) for k in keys if k in fields}
    return x,"READY" if len(x)==2 else "INVALID_BOOK"


def book(ctx,a,rng,stale):
    t,p = a.decision,a.quote.value["price"]
    at = t-(7 if stale else 2)*S
    cells = dict(bid=p-D(".01"),ask=p+D(rng.randint(1,4))/100,
                 bids=rng.randint(1,1000),asks=rng.randint(1,1000))
    e = evidence(ctx,a.member,"BOOK",at,at+3,cells)
    x,reason = book_features(ctx,a,e)
    return x,dict(event=e,status=reason,grant=digest(ctx.grant),replay=ctx.replay)


def issue(day,n,i):
    if n==31 and ((i==50 and day%4==0) or (i==0 and day%3==0)):
        return "MISSING"
    if n==26 and i==50 and day%5==1:
        return "WITHDRAWN"
    if n==33 and i==5 and day%4==0:
        return "MISSING"
    if n==45 and i==50 and day%5==0:
        return "MISSING"
    if n==55 and i==13 and day%6==1:
        return "LATE_OUTCOME"
    if n==108 and i==50 and day%6==2:
        return "STALE"
    if n==148 and i==7 and day%7==3:
        return "WITHDRAWN"
    if n==160 and day%8==2 and i==50:
        return "LATE_OUTCOME"
    if n==70 and i==3 and day%7==2:
        return "INVALID_AUTHORITY"
    return legacy_issue(day,n,i)


def packet(ctx,raw,day,m,i,n):
    fault = issue(day,n,i)
    if fault.startswith("MISSING"):
        return None
    at = m.start+n*M
    source = max(m.start,at-(22 if fault=="STALE" else 2)*S)
    pub = at+120*S if fault=="LATE_OUTCOME" else at if fault=="LATE" else source+S
    return evidence(ctx,m,"CASH_LTP" if i<50 else "OFFICIAL_INDEX",source,pub,
                    dict(price=D(raw["prices"][n][i])/100),fault=="WITHDRAWN",
                    source if fault=="INVALID_AUTHORITY" else None)


def qualified(ctx,m,e,n,t):
    kind = "CASH_LTP" if m.basis=="CASH_RAW" else "OFFICIAL_INDEX"
    code = status(ctx,m,e,kind,t,t)
    if code=="READY" and (e.source!=max(m.start,m.start+n*M-2*S) or e.value["price"]<=0):
        code = "STALE"
    return (e if code=="READY" else None),code


def check(name,day,raw):
    require(raw["scenario"]["name"]==name and raw["scenario"]["seed"]==CFG["seeds"][name]
            and raw["version"]==CFG["schema"] and raw["listings"]==IDS and raw["length"]==160
            and utc(raw["start"])==FIRST+day*1440*M
            and [f["minute"] for f in raw["measurements"]]==CFG["decisions"],"SOURCE_CONTRACT")


def features(name,day,raw,ctx):
    check(name,day,raw)
    sid = utc(raw["start"])
    people = roster(sid)
    rng = random.Random(CFG["seeds"][name]*100+day)
    result = []
    # Prefix provenance prevents hidden quote values resurfacing through a Java recursive indicator.
    packets = [[packet(ctx,raw,day,m,i,j) for j in range(89)] for i,m in enumerate(people)]
    @lru_cache(maxsize=None)
    def bar_source(i,j):
        # A packet arriving after the bar was computed cannot retrospectively qualify it.
        return qualified(ctx,people[i],packets[i][j],j,sid+max(1,j)*M)[0] is not None

    for measure in raw["measurements"]:
        n = measure["minute"]
        t = sid+n*M
        ctx.check(t)
        pub = t-M+measure["publicationSeconds"]*S
        past,quotes,chain,reasons,windows = [],[],[],[],[]
        for m,series in zip(people,packets,strict=True):
            grid = [qualified(ctx,m,series[j],j,t) for j in range(n-6,n+1)]
            window = [e for e,_ in grid]
            windows.append(window)
            quotes.append(window[-1])
            reasons.append(grid[-1][1])
            past.append(history(window[1:],t) if all(window[1:]) else {})
            chain.append([e.revision if e else code for e,code in grid])
        hist = windows[-1]
        index5 = float(hist[5].value["price"]/hist[0].value["price"]-1) if hist[0] and hist[5] else None
        safe = dict(technical=[],returns=[],points=[],weights=[])
        for i,m in enumerate(people[:-1]):
            start,end = bar_source(i,n-6),bar_source(i,n-1)
            complete = all(bar_source(i,j) for j in range(n))
            safe["technical"].append(measure["technical"][i] if complete else {})
            for key in ("returns","points"):
                safe[key].append(measure[key][i] if start and end else None)
            safe["weights"].append(measure["weights"][i] if all(bar_source(k,n-6) for k in range(50)) else None)
        revision = digest([ctx.grant,sid,n,pub,safe]) if pub<t else None
        rows = []
        for i,m in enumerate(people[:-1]):
            q = quotes[i]
            x = dict(past[i],elapsed=n,remaining=160-n)
            trail = None
            if q:
                cells,trail = book(ctx,freeze(m,t,"M1",[q],ctx.replay),rng,(day+i+n)%23==0)
                x.update(cells)
            if past[-1]:
                x.update(indexLag=past[-1]["lag1"],indexEw=past[-1]["ew"])
            x.update(contextual(i,people[:-1],past,safe,t,pub,index5))
            rows.append(dict(session=sid,decision=t,listing=m.listing,identity=identity(m),basis=m.basis,
                edition=REFERENCE_ID,price=float(q.value["price"]) if q else None,book=trail,
                known=q.published if q else None,revision=q.revision if q else None,
                window=t-M,published=pub,measurement=revision,missing=reasons[i] if not q else "",x=x))
        q = quotes[-1]
        boundary = ("REBALANCE" if day%11==0 and n==88 else
                    "UNRESOLVED_ACTION" if day%13==1 and n==80 else "")
        result.append(dict(session=sid,decision=t,day=day,rows=rows,edition=EDITION,history=chain,
                    authority=digest(ctx),phase=CFG["schema"],boundary=boundary,
                    index=dict(price=float(q.value["price"]) if q else None,revision=q.revision if q else None,
                        known=q.published if q else None,x=dict(past[-1],elapsed=n,remaining=160-n),
                        identity=identity(people[-1])),observedPoints=safe["points"] if revision else None))
    return result


def outcome(ctx,m,r,e,t,u,asof,boundary,h):
    if boundary or u>min(m.end,m.until):
        return "STRUCTURAL",None
    if not r["revision"]:
        return "NO_ANCHOR",None
    if asof<=u+120*S:
        return "PENDING",None
    if r["identity"]!=identity(m) or not m.eligible(t):
        return "INVALID_AUTHORITY",None
    code = status(ctx,m,e,"CASH_LTP" if m.basis=="CASH_RAW" else "OFFICIAL_INDEX",t,u+120*S)
    if code!="READY":
        return ("NO_ENDPOINT" if code=="MISSING" else code),None
    if not 0<u-e.source<=(5 if h in ("M1","M3","M5") else 15)*S or e.exchange>=u:
        return "STALE",None
    if not e.value["price"]>0:
        return "INVALID_PRICE",None
    return "MATURE",float(e.value["price"]/D(str(r["price"]))-1)


def binding(cut):
    return digest([cut["authority"],cut["edition"],cut["session"],cut["decision"],cut["boundary"],
                   [[r["identity"],r["revision"],r["price"],r.get("basis","PRICE_INDEX")]
                    for r in cut["rows"]+[cut["index"]]]])


def targets(raw,cut,asof,ctx):
    t,sid,day = cut["decision"],cut["session"],cut["day"]
    ctx.check(max(t,asof))
    require(cut["authority"]==digest(ctx) and cut["phase"]==CFG["schema"],"WRONG_GRANT")
    people = roster(sid)
    n = (t-sid)//M
    truth = {}
    for h,minutes in TARGETS.items():
        j = n+minutes if minutes else 160
        u = sid+j*M
        values,codes,revisions = [],[],[]
        for i,(m,r) in enumerate(zip(people,cut["rows"]+[cut["index"]],strict=True)):
            e = packet(ctx,raw,day,m,i,j) if asof>u+120*S else None
            code,value = outcome(ctx,m,r,e,t,u,asof,cut["boundary"],h)
            values.append(value)
            codes.append(code)
            revisions.append(e.revision if e and e.published<asof else None)
        direction = None
        if values[-1] is not None:
            p = D(str(cut["index"]["price"]))
            b = max(D(1),p*D(".0001"))
            move = e.value["price"]-p
            direction = "UP" if move>b else "DOWN" if move< -b else "NEUTRAL"
        truth[h] = dict(t=t,end=u,maturity=u+120*S,h=h,edition=EDITION,binding=binding(cut),
                        cash=values[:-1],index=values[-1],direction=direction,
                        codes=codes,revisions=revisions)
    return truth


def database(name):
    require(name in CFG["seeds"],"UNKNOWN_PATH")
    return HOME/(name+".sqlite")


def header(name):
    return dict(name=name,grant=digest(RIGHTS),expires=RIGHTS.expires,edition=EDITION,policy=digest(CFG))


def materialize(name):
    ctx = Context(RIGHTS,NOW)
    sections,hashes = {},[]
    with (HOME/(name+".jsonl")).open("rb") as f:
        for day,line in enumerate(f):
            raw = json.loads(line)
            check(name,day,raw)
            hashes.append(digest(raw))
            for role,(lo,hi) in CFG["blocks"].items():
                if lo<=day<hi:
                    rows = features(name,day,raw,ctx)
                    sections.setdefault(role,[]).extend(rows)
                    if role!="final":
                        sections.setdefault(role+"_truth",[]).extend(targets(raw,r,FIRST+hi*1440*M,ctx) for r in rows)
    require(len(hashes)==CFG["sessions"],"SESSION_COUNT")
    sections["sources"] = hashes
    return dict(name=name,dataset=seal(database(name),header(name),sections,RIGHTS,NOW))


def block(record,role,rights=RIGHTS,now=NOW):
    Context(rights,now).check(FIRST+CFG["blocks"][role][1]*1440*M)
    def fetch(key):
        return read(database(record["name"]),record["dataset"],key,rights,now)
    cuts = fetch(role)
    expected = [FIRST+(day*1440+n)*M for day in range(*CFG["blocks"][role]) for n in CFG["decisions"]]
    require([c["decision"] for c in cuts]==expected,"SESSION_COVERAGE")
    return cuts, None if role=="final" else fetch(role+"_truth")


if __name__=="__main__":
    with ProcessPoolExecutor(max_workers=3) as p:
        records = list(p.map(materialize,CFG["seeds"]))
    (HOME/"datasets.json").write_bytes(encode(records))
    print(digest(records))
