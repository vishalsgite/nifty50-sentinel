"""Training, validation selection and label-free issuance. All stages use external content pins."""
from concurrent.futures import ProcessPoolExecutor
from datetime import datetime,timezone
from hashlib import sha256
import json
import platform
from pathlib import Path
import time
import numpy as np

from constituent.registry import environment as predecessor
from research.baseline.metrics import score, CLASSES
from research.clock import digest, encode, M
from research.store import read, seal
from .data import (CFG, HOME, FIRST, ORIGINAL, EDITION, TARGETS, COLUMNS, RIGHTS, NOW, require,
                   header, database, block, roster)
from .law import mix
from .models import Batch, Engine, train


def environment():
    sources = ["protocol.json","generate.py","IndexPanel.java","data.py","models.py","law.py","pipeline.py"]
    return dict(code=digest({p:sha256((Path("indexlab")/p).read_bytes().replace(b"\r\n",b"\n")).hexdigest()
                             for p in sources}),parent=digest(predecessor()),python=platform.python_version(),
                numpy=np.__version__,edition=EDITION,synthetic=True)


def metrics(items,labels,prices,scheduled):
    y = np.array([v["index"] for v in labels])
    c = np.array([CLASSES.index(v["direction"]) for v in labels])
    p = np.array([v["probabilities"] for v in items])
    q = np.array([v["quantiles"] for v in items])
    out,loss = score(y,c,np.asarray(prices),q[:,2],p,q,scheduled)
    called = np.array([v["direction"]!="UNCERTAIN" for v in items])
    correct = p.argmax(1)==c
    out.update(argmax=float(correct.mean()),recommendations=int(called.sum()),
               calledAccuracy=float(correct[called].mean()) if called.any() else None,
               correctCalledPerEligible=float((correct & called).mean()),
               correctCalledPerScheduled=float((correct & called).sum()/scheduled))
    return out,loss


def select(h,fit,validation,truth):
    validation.aligned(h,truth,FIRST+62*1440*M)
    engine = Engine(h,fit,validation)
    js = np.flatnonzero(validation.full)
    prices = validation.price[js]
    labels = [truth[i][h] for i in js]
    laws = [engine.laws(i)[0] for i in js]
    def risk(group):
        items = [law.describe(p) for law,p in zip(group,prices,strict=True)]
        return metrics(items,labels,prices,len(js))[1].mean(0).tolist()
    risks = {k:risk([row[k] for row in laws]) for k in laws[0]}
    refs = {key:min(CFG["direct"],key=lambda k:risks[k][j]) for j,key in enumerate(("brier","mae","wis"))}
    direct = refs["brier"]
    def blend(k):
        return [mix(row["bottom"],row[direct],k) for row in laws]
    fractions = CFG["hybridBottomMass"]
    for k in fractions:
        risks["mix"+str(k)] = risk(blend(k))
    fraction = min(fractions,key=lambda k:risks["mix"+str(k)][0])
    risks["hybrid"] = risks["mix"+str(fraction)]
    best = min((direct,"bottom","hybrid"),key=lambda k:risks[k][0])
    return dict(references=refs,selected=best,bottomMass=fraction,risks=risks,paired=len(js),
                covariance=engine.coupling.diagnostics)


def fit_record(record):
    cuts,y = block(record,"train")
    cal,z = block(record,"calibration")
    val,w = block(record,"validation")
    a,b,c = Batch(cuts),Batch(cal),Batch(val)
    name = record["name"]
    fits,selection = {},{}
    for h in TARGETS:
        fits[h] = train(h,a,y,b,z)
        selection[h] = select(h,fits[h],c,w)
    model = seal(database(name),header(name),dict(binding=record,environment=environment(),fits=fits,
                 selection=selection,development=digest([cuts,y,cal,z,val,w])),RIGHTS,NOW)
    return record | dict(model=model)


def restore(record,rights,now):
    name = record["name"]
    def section(k):
        return read(database(name),record["model"],k,rights,now)
    require(section("binding")=={k:record[k] for k in ("dataset","name")}
            and section("environment")==environment(),"REGISTRATION_MISMATCH")
    fits,selection = section("fits"),section("selection")
    require(set(fits)==set(selection)==set(TARGETS),"MODEL_TARGETS")
    return fits,selection


def explain(engine,i,laws,diag,choice):
    f = engine.batch
    cut = f.cuts[i]
    h = engine.h
    n = TARGETS[h]
    j = slice(i*50,i*50+50)
    loc,s = engine.loc[j],engine.scale[j]
    a = f.exposure[i]
    observed = np.isfinite(a)
    predicted = f.available[i] & (not bool(cut["boundary"]))
    anchor = cut["index"]["price"]
    means = loc+s*engine.atoms.mean(0)
    points = a*means
    direct = choice["references"]["brier"]
    if "bottom" in laws:
        laws["hybrid"] = mix(laws["bottom"],laws[direct],choice["bottomMass"])
    estimates = {k:v.describe(anchor) for k,v in laws.items()}
    require(not predicted.any() or (loc[predicted]+s[predicted]*engine.atoms[0,predicted]>-1).all(),
            "NONPOSITIVE_CASH_SUPPORT")
    companies,sectors = [],{}
    for b,m in enumerate(roster(cut["session"])[:-1]):
        r = cut["rows"][b]
        known = bool(predicted[b])
        item = dict(listing=m.listing,sector=m.sector,anchor=r["price"],revision=r["revision"],
                    originalWeight=ORIGINAL[b],effectiveWeight=a[b]/a.sum() if observed.all() else None,
                    missing=[k for k in COLUMNS if k not in r["x"]],
                    reason=None if known else (cut["boundary"] or r["missing"] or "INSUFFICIENT_HISTORY"),
                    location=loc[b] if known else None,scale=s[b] if known else None,
                    expectedReturn=means[b] if known else None,expectedPoints=points[b] if known else None,
                    observed5m=cut["observedPoints"][b] if cut["observedPoints"] else None)
        companies.append(item)
        d = sectors.setdefault(m.sector,dict(members=0,modeled=0,covered=0.,points=None))
        d["members"] += 1
        if known:
            d["modeled"] += 1
            d["covered"] += ORIGINAL[b]
            d["points"] = (d["points"] or 0.)+points[b]
    indices = np.flatnonzero(predicted)
    partial = float(points[indices].sum()) if len(indices) else None
    gross = float(abs(points[indices]).sum())
    tracking = float(engine.coupling.aligned[:,-1].mean()) if f.full[i] else None
    bridges = {}
    if "bottom" in estimates:
        level = estimates["bottom"]
        require(np.isclose(level["variancePoints"],diag["variance"],rtol=1e-10,atol=1e-8)
                and abs(level["meanPoints"]-partial-tracking)<1e-8
                and abs(sum(v["points"] for v in sectors.values())-partial)<1e-8,"CONSERVATION")
        bridges = {k:v["meanPoints"]-partial for k,v in estimates.items()}
    reason = cut["boundary"] or ("INDEX_UNAVAILABLE" if not f.direct[i] else
                               "INCOMPLETE_BASKET" if not f.full[i] else None)
    return dict(decision=cut["decision"],session=cut["session"],horizon=h,
                end=cut["decision"]+n*M if n else cut["session"]+160*M,anchor=anchor,
                indexRevision=cut["index"]["revision"],inputs=digest(cut),basis="PRICE_INDEX",edition=EDITION,
                status=reason or "COMPLETE",companies=companies,sectors=sectors,
                observedCount=int(observed.sum()),modeledCount=len(indices),
                observedWeight=float(ORIGINAL[observed].sum()),missingObserved=float(ORIGINAL[~observed].sum()),
                predictedWeight=float(ORIGINAL[predicted].sum()),missingPredicted=float(ORIGINAL[~predicted].sum()),
                reconstructed=float(a.sum()) if observed.all() else None,
                levelResidual=anchor-a.sum() if observed.all() and anchor else None,
                expectedCompanyPoints=partial,trackingMean=tracking,unallocatedBridge=bridges,
                expectedAdvancers=int((means[predicted]>0).sum()),
                expectedDecliners=int((means[predicted]<0).sum()),
                concentration=float(np.sum((points[indices]/gross)**2)) if gross else None,
                dependence=diag,selected=choice["selected"],estimates=estimates)


def issue_record(record):
    fits,selection = restore(record,RIGHTS,NOW)
    cuts,labels = block(record,"final")
    require(labels is None,"FUTURE_LABEL")
    f = Batch(cuts)
    ids = {}
    for h in TARGETS:
        engine = Engine(h,fits[h],f)
        rows = [explain(engine,i,*engine.laws(i),selection[h]) for i in range(len(cuts))]
        binding = record | dict(horizon=h,profile=CFG["profile"],authority="SYNTHETIC",schema=CFG["schema"])
        ids[h] = seal(database(record["name"]),header(record["name"]),dict(binding=binding,rows=rows),RIGHTS,NOW)
    return record | dict(forecasts=ids)


def opened(pin,stage,rights=RIGHTS,now=NOW):
    path = HOME/"registry.sqlite"
    receipt = read(path,pin,"receipt",rights,now)
    require(receipt["stage"]==stage,"STAGE")
    records = read(path,receipt["bundle"],stage,rights,now)
    require([r["name"] for r in records]==list(CFG["seeds"]),"POPULATION")
    return receipt,records


def run(stage,pin):
    start = time.perf_counter()
    if stage=="train":
        records = json.loads((HOME/"datasets.json").read_bytes())
        require(digest(records)==pin,"SOURCE_PIN")
    elif stage=="blind":
        _,records = opened(pin,"train")
    else:
        raise ValueError("UNKNOWN_STAGE")
    with ProcessPoolExecutor(max_workers=3) as pool:
        result = list(pool.map(fit_record if stage=="train" else issue_record,records))
    path = HOME/"registry.sqlite"
    bundle = seal(path,header("bundle"),{stage:result},RIGHTS,NOW)
    receipt = dict(stage=stage,parent=pin,bundle=bundle,usableUTC=datetime.now(timezone.utc).isoformat(),
                   elapsedSeconds=time.perf_counter()-start)
    witness = seal(path,header("bundle"),dict(receipt=receipt),RIGHTS,NOW)
    print(receipt,witness)


if __name__=="__main__":
    import sys
    run(*sys.argv[1:])
