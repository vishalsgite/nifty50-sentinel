"""Training, validation selection and label-free issuance. All stages use external content pins."""
from concurrent.futures import ProcessPoolExecutor
from datetime import datetime,timezone
from hashlib import sha256
import json
import platform
from pathlib import Path
import time
import numpy as np

from indexlab.pipeline import environment as predecessor, metrics, explain
from research.clock import digest
from research.store import read, seal
from .data import (CFG, HOME, EDITION, TARGETS, RIGHTS, NOW, require,
                   header, database, block)
from indexlab.law import mix
from indexlab.models import Engine
from .admission import Population, train


def environment():
    sources = ["protocol.json","generate.py","data.py","admission.py","pipeline.py"]
    return dict(code=digest({p:sha256((Path("indexrepair")/p).read_bytes().replace(b"\r\n",b"\n")).hexdigest()
                             for p in sources}),parent=digest(predecessor()),python=platform.python_version(),
                numpy=np.__version__,edition=EDITION,synthetic=True)


def select(h,fit,validation,truth):
    eligible = validation.admit(h,truth,"validation")
    engine = Engine(h,fit,validation)
    js = np.flatnonzero(eligible.paired)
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
    a,b,c = Population(cuts,"train"),Population(cal,"calibration"),Population(val,"validation")
    name = record["name"]
    fits,selection = {},{}
    for h in TARGETS:
        fits[h] = train(h,a,y,b,z)
        selection[h] = select(h,fits[h],c,w)
        fits[h]["admission"]["validation"] = c.admit(h,w,"validation").report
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


def issue_record(record):
    fits,selection = restore(record,RIGHTS,NOW)
    cuts,labels = block(record,"final")
    require(labels is None,"FUTURE_LABEL")
    f = Population(cuts,"final")
    ids = {}
    for h in TARGETS:
        engine = Engine(h,fits[h],f)
        rows = [explain(engine,i,*engine.laws(i),selection[h]) for i in range(len(cuts))]
        binding = record | dict(horizon=h,profile=CFG["profile"],authority=digest(RIGHTS),schema=CFG["schema"])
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
