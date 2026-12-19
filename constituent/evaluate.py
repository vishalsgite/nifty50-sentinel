"""Score only the witnessed bundles. No fitting, feedback or selection from this module."""
from collections import Counter
import csv
import json
import numpy as np
from research.clock import HORIZONS, digest, encode
from research.baseline.metrics import score, paired, skill
from research.store import read, seal
from .models import Panel, MEMBERS, SECTORS, VARIANTS, predict
from .panel import (HOME, RIGHTS, NOW, COLUMNS, FIRST, WEIGHTS, db, load, source, labels, header)
from .registry import restore


def outcomes(record):
    name = record["name"]
    expected = read(db(name),record["dataset"],"sources",RIGHTS,NOW)
    result = []
    with (HOME/(name+".jsonl")).open("rb") as f:
        for day,line in enumerate(f):
            if day>=40:
                raw = json.loads(line)
                if digest(raw)!=expected[day]:
                    raise ValueError("FINAL_SOURCE_CHANGED")
                result.extend(labels(*source(name,day,raw)))
    if len(result)!=4800:
        raise ValueError("FINAL_OBLIGATIONS")
    return result


def metrics(f,y,c,ids,a,expected):
    point, p, q = a["median"],a["probabilities"],a["quantiles"]
    out, loss = score(y[ids],c[ids],f.price[ids],point,p,q,expected)
    called = ~a["abstain"]
    right = p.argmax(1)==c[ids]
    out.update(argmax=float(right.mean()),called=int(called.sum()),
               calledAccuracy=float(right[called].mean()) if called.any() else None,
               correctCalledPerEligible=float((called & right).mean()),callCoverage=float(called.mean()))
    return out,loss


def slices(f,ids,threshold):
    elapsed = f.x[ids,COLUMNS.index("elapsed")]
    rv = f.x[ids,COLUMNS.index("realized_variance")]
    regime = ((f.session[ids]-FIRST)//86400000000)%12<6
    partial = np.isnan(f.x[ids]).any(axis=1)
    return {"early":elapsed<56,"later":elapsed>=56,"lowRV":rv<=threshold,"highRV":rv>threshold,
            "unknownRV":np.isnan(rv),"quietRegime":regime,"activeRegime":~regime,
            "partial":partial,"complete":~partial} | {s:f.sector[ids]==j for j,s in enumerate(SECTORS)}


def summarize(f,y,c,ids,laws,fit,threshold):
    reports,loss = {},{}
    for k,a in laws.items():
        reports[k],loss[k] = metrics(f,y,c,ids,a,len(f.rows))
    k = fit["selected"]
    a = laws[k]
    ref = np.column_stack([loss[fit["reference"][key]][:,j] for j,key in enumerate(("brier","mae","wis"))])
    cover = np.column_stack([(y[ids]>=a["quantiles"][:,j]) & (y[ids]<=a["quantiles"][:,4-j]) for j in (1,0)])
    interval = paired(f.session[ids],loss[k],ref,coverage=cover)
    def breakdown(mask,expected):
        report,_ = metrics(f,y,c,ids[mask],{z:v[mask] for z,v in a.items()},expected)
        return report | dict(reference=ref[mask].mean(0).tolist(),delta=(ref[mask]-loss[k][mask]).mean(0).tolist())
    companies = [breakdown(f.entity[ids]==j,int((f.entity==j).sum())) for j in range(len(MEMBERS))]
    strata = {s:breakdown(mask,int(mask.sum())) for s,mask in slices(f,ids,threshold).items() if mask.any()}
    weight = np.array(WEIGHTS)[f.entity[ids]]
    return dict(models=reports,companies=companies,strata=strata,paired=interval,
                equalCompany=np.mean([[v[z] for z in ("brier","mae","wis")] for v in companies],axis=0).tolist(),
                originalWeightLoss=(weight@loss[k]/96).tolist(),coveredWeight=float(weight.sum()/96),
                brierSkill=skill(loss[k][:,0].mean(),ref[:,0].mean()),
                delta=(ref-loss[k]).mean(0).tolist(),reference=fit["reference"], selected=k,
                counts=fit["counts"],validation=fit["validation"],ablation=fit["ablation"])


def evaluate(records,witness):
    evidence = HOME/"aggregate"
    evidence.mkdir(exist_ok=True)
    summary,entities,segments = [],[],[]
    for record in records:
        name = record["name"]
        fits = restore(record,RIGHTS,NOW)
        _,rows,_ = load(name,record["dataset"],True,RIGHTS,NOW)
        f = Panel(rows)
        ids = f.eligible
        path = db(name)
        if (read(path,record["inputs"],"rows",RIGHTS,NOW)!=rows or
                read(path,record["inputs"],"eligible",RIGHTS,NOW)!=ids.tolist()):
            raise ValueError("FORECAST_ALIGNMENT")
        truth = outcomes(record)
        labelpin = seal(path,header(name)|dict(dataset=record["dataset"]),dict(truth=truth),RIGHTS,NOW)
        _,dev,_ = load(name,record["dataset"],False,RIGHTS,NOW)
        threshold = float(np.nanmedian([r["x"].get("realized_variance",np.nan) for r in dev
                                        if r["session"]<FIRST+22*86400000000]))
        report = dict(record=record,labelpin=labelpin,status=Counter(f.status),volatilitySplit=threshold,results={})
        for h in HORIZONS:
            key = record["forecasts"][h]
            fit = fits[h]
            laws = {}
            payload = read(path,key,"outputs",RIGHTS,NOW)
            if (read(path,key,"ends",RIGHTS,NOW)!=[r["targets"][h]["end"] for r in truth]
                    or read(path,key,"selected",RIGHTS,NOW)!=fit["selected"] or set(payload)!=set(VARIANTS)):
                raise ValueError("WRONG_FORECAST")
            for k,v in payload.items():
                laws[k] = {z:np.asarray(a) for z,a in v.items()}
                expected = predict(f,ids,k,fit["variants"][k])
                if set(expected)!=set(v) or any(not np.array_equal(expected[z],laws[k][z]) for z in v):
                    raise ValueError("BLIND_REPLAY")
            y,c,roles = f.labels(h,truth)
            if not np.array_equal(ids,roles["FINAL"]):
                raise ValueError("INCOMPLETE_PAIRING")
            result = summarize(f,y,c,ids,laws,fit,threshold)
            for j,row in enumerate(result["companies"]):
                entities.append(dict(path=name,horizon=h,company=j,sector=MEMBERS[j].sector,
                                     **compact(row),brierGain=row["delta"][0],maeGain=row["delta"][1],
                                     wisGain=row["delta"][2]))
            for s,row in result["strata"].items():
                segments.append(dict(path=name,horizon=h,stratum=s,**compact(row),brierGain=row["delta"][0]))
            for k,row in result["models"].items():
                summary.append(dict(path=name,horizon=h,model=k,selected=k==fit["selected"],**compact(row)))
            report["results"][h] = result
        # Detailed reliability and confusion tables remain local for small slices.
        (HOME/(name+"-diagnostics.json")).write_bytes(encode(report))
        for r in report["results"].values():
            del r["companies"],r["strata"]
        (evidence/(name+".json")).write_bytes(encode(report))
    for key,items in (("models",summary),("companies",entities),("segments",segments)):
        with (evidence/(key+".csv")).open("w",newline="") as out:
            writer = csv.DictWriter(out,fieldnames=list(items[0]),lineterminator="\n")
            writer.writeheader()
            writer.writerows(items)
    (evidence/"blind.json").write_bytes(encode(witness))


def compact(row):
    return {k:row[k] for k in ("scored","brier","mae","meanAbsoluteReturn","wis","argmax","called",
                                "calledAccuracy","correctCalledPerEligible","abstain","logLoss")} | {
        "coverage"+s: v["coverage"] for s,v in row["intervals"].items()} | {
        "width"+s:v["width"] for s,v in row["intervals"].items()}
