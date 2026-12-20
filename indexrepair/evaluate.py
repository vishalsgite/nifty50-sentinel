"""Final disclosure after post-commit forecast witnesses. No estimator fitting here."""
from collections import Counter
from concurrent.futures import ProcessPoolExecutor
import csv
import json
import time

import numpy as np

from research.baseline.metrics import paired, skill
from indexlab.evaluate import attribution
from research.clock import digest, encode
from research.store import read, seal
from .data import (CFG, HOME, RIGHTS, NOW, TARGETS, FIRST, M, database, require, header,
                   targets, block, Q)
from .pipeline import restore, opened, metrics, Population, Engine, explain
from .data import Context


def witnessed(pin):
    receipt,records = opened(pin,"blind")
    _,registered = opened(receipt["parent"],"train")
    for r,a in zip(records,registered,strict=True):
        require({k:r[k] for k in a}==a and set(r["forecasts"])==set(TARGETS),"BROKEN_PARENT")
    return records


def settle_block(record,cuts):
    name = record["name"]
    path = database(name)
    hashes = read(path,record["dataset"],"sources",RIGHTS,NOW)
    truth = []
    with (HOME/(name+".jsonl")).open("rb") as f:
        for day,line in enumerate(f):
            if day>=CFG["blocks"]["final"][0]:
                raw = json.loads(line)
                require(digest(raw)==hashes[day],"SOURCE_PIN")
                for c in cuts[len(truth):len(truth)+len(CFG["decisions"])]:
                    require(c["day"]==day,"MISALIGNED_SESSION")
                    truth.append(targets(raw,c,NOW,Context(RIGHTS,NOW)))
    require(len(truth)==len(cuts),"INCOMPLETE_FINAL")
    key = seal(path,header(name)|dict(dataset=record["dataset"]),dict(truth=truth),RIGHTS,NOW)
    return key,truth


def rows_for(r,h):
    path = database(r["name"])
    key = r["forecasts"][h]
    binding = read(path,key,"binding",RIGHTS,NOW)
    require(binding=={k:r[k] for k in ("name","dataset","model")} |
            dict(horizon=h,profile="MARKET_ONLY",authority=digest(RIGHTS),schema=CFG["schema"]),"WRONG_BINDING")
    return read(path,key,"rows",RIGHTS,NOW)


def assess(rows,truth,choice):
    scheduled = len(rows)
    common = [i for i,r in enumerate(rows) if r["status"]=="COMPLETE" and truth[i]["codes"][-1]=="MATURE"]
    complete = [i for i in common if all(c=="MATURE" for c in truth[i]["codes"])]
    require(common and complete,"NO_PAIRED_POPULATION")
    selected = choice["selected"]
    ids = np.array(common)
    sessions = np.array([rows[i]["session"] for i in common])
    prices = np.array([rows[i]["anchor"] for i in common])
    labels = [truth[i] for i in common]
    high = np.array([((s-FIRST)//(1440*M))%8<4 for s in sessions])
    expected = set(CFG["direct"]) | {"bottom","product","hybrid"}
    results,losses,estimates = {},{},{}
    for k in sorted(expected):
        items = [rows[i]["estimates"][k] for i in common]
        estimates[k] = items
        result,losses[k] = metrics(items,labels,prices,scheduled)
        # Historical metric coverage refers to the paired denominator. Preserve standalone counts too.
        result["available"] = sum(k in r["estimates"] for r in rows)
        result["availability"] = result["available"]/scheduled
        result["unserved"] = scheduled-result["available"]
        result["issuanceAndOutcome"] = Counter(("ISSUED" if k in r["estimates"] else "WITHHELD")+"|"+v["codes"][-1]
                                            for r,v in zip(rows,truth,strict=True))
        result["unpairedAvailable"] = result["available"]-len(ids)
        results[k] = result
    ref = np.column_stack([losses[choice["references"][k]][:,j] for j,k in enumerate(("brier","mae","wis"))])
    for k,v in results.items():
        v["skill"] = skill(v["brier"],float(ref[:,0].mean()))
        v["gain"] = (ref-losses[k]).mean(0).tolist()
        v["regimeBrierMAEWis"] = {tag:losses[k][mask].mean(0).tolist()
                                  for tag,mask in (("high",high),("low",~high))}
        if k in ("bottom","hybrid","product",choice["references"]["brier"]):
            cover = np.array([[r["quantiles"][j]<=y["index"]<=r["quantiles"][4-j] for j in (1,0)]
                             for r,y in zip(estimates[k],labels,strict=True)])
            v["paired"] = paired(sessions,losses[k],ref,coverage=cover)
    return dict(selected=selected,reference=choice["references"],population=Counter(r["status"] for r in rows),
                scheduled=scheduled,paired=len(common),timeGroups=len(set(sessions)),models=results,
                attributionCount=len(complete),attribution=attribution([rows[i] for i in complete],[truth[i] for i in complete]))


def evaluation(r):
    fits,selection = restore(r,RIGHTS,NOW)
    cuts,_ = block(r,"final")
    batch = Population(cuts,"final")
    labelpin,truth = settle_block(r,cuts)
    results = {}
    for h in TARGETS:
        final = batch.admit(h,truth,"final")
        rows = rows_for(r,h)
        engine = Engine(h,fits[h],batch)
        for i,(row,y) in enumerate(zip(rows,truth,strict=True)):
            require(row["end"]==y[h]["end"] and row["decision"]==y[h]["t"]
                    and row["horizon"]==h and row["inputs"]==digest(cuts[i]),"UNPAIRED")
            require(encode(row)==encode(explain(engine,i,*engine.laws(i),selection[h])),"REPLAY_CONFLICT")
        results[h] = assess(rows,[v[h] for v in truth],selection[h])
        require(results[h]["paired"]==int(final.paired.sum()),"PAIRING")
        results[h]["admission"] = fits[h]["admission"] | dict(final=final.report)
    return dict(name=r["name"],labels=labelpin,results=results)


def main(pin):
    start = time.perf_counter()
    records = witnessed(pin)
    with ProcessPoolExecutor(max_workers=3) as pool:
        reports = list(pool.map(evaluation,records))
    folder = HOME/"aggregate"
    folder.mkdir(exist_ok=True)
    tab = []
    for report in reports:
        name = report["name"]
        (folder/(name+".json")).write_bytes(encode(report))
        for h,r in report["results"].items():
            for k,v in r["models"].items():
                tab.append(dict(path=name,horizon=h,model=k,selected=k==r["selected"],
                      **{j:v[j] for j in ("expected","available","scored","skill","brier","logLoss","mae",
                        "rmse","wis","argmax","balanced","recommendations","calledAccuracy","correctCalledPerEligible")},
                      cover80=v["intervals"]["80"]["coverage"],cover90=v["intervals"]["90"]["coverage"],
                      width80=v["intervals"]["80"]["width"],width90=v["intervals"]["90"]["width"]))
    with (folder/"comparison.csv").open("w",newline="") as f:
        writer = csv.DictWriter(f,fieldnames=list(tab[0]),lineterminator="\n")
        writer.writeheader()
        writer.writerows(tab)
    print(len(tab),time.perf_counter()-start)


if __name__=="__main__":
    import sys
    main(sys.argv[1])
