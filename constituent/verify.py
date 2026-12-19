"""Independent integer-paise outcome oracle and scalar probability, MAE and interval checks."""
import argparse
from dataclasses import replace
from fractions import Fraction
from math import fsum, isclose
import json
import numpy as np

from research.clock import encode
from research.store import read
from .panel import HOME, RIGHTS, NOW, db
from .registry import opened, restore


def verify(witness):
    w,records = opened("blind",witness,RIGHTS,NOW)
    training,registered = opened("train",w["parent"],RIGHTS,NOW)
    if [{k:r[k] for k in reg} for r,reg in zip(records,registered,strict=True)]!=registered:
        raise ValueError("BROKEN_CHAIN")
    summary = dict(training=training,blind=w,forecastWitness=witness,panels={})
    for r in records:
        name = r["name"]
        path = db(name)
        for patch,grant,instant in (({},replace(RIGHTS,revoked=True),NOW),({},RIGHTS,RIGHTS.expires),
                                    ({"model":"f"*64},RIGHTS,NOW),({"development":"c"*64},RIGHTS,NOW)):
            try:
                restore(r|patch,grant,instant)
            except (ValueError,PermissionError):
                continue
            raise AssertionError("unsafe restore")
        report = json.loads((HOME/"aggregate"/(name+".json")).read_bytes())
        truth = read(path,report["labelpin"],"truth",RIGHTS,NOW)
        rows = read(path,r["inputs"],"rows",RIGHTS,NOW)
        ids = read(path,r["inputs"],"eligible",RIGHTS,NOW)
        if ids != [i for i in range(4800) if rows[i]["price"] is not None]:
            raise AssertionError("wrong retained identities")
        raw = [json.loads(line) for line in (HOME/(name+".jsonl")).read_bytes().splitlines()][40:]
        support = {}
        for key in read(path,r["inputs"],"columns",RIGHTS,NOW):
            support[key] = sum(key in rows[i]["x"] for i in ids)
        worst = np.zeros(3)
        comparisons = {}
        total = 0
        selected = {}
        for h,n in [(f"M{k}",k) for k in (1,3,5,10,15,25,30,60)]+[("REMAINING_SESSION",0)]:
            result = report["results"][h]
            payload = read(path,r["forecasts"][h],"outputs",RIGHTS,NOW)
            selected[h] = result["selected"]
            actual = []
            for i,row in enumerate(rows):
                d,j = divmod(i,400)
                minute = 32+8*(j//50)
                end = minute+n if n else 160
                pos = j%50
                basis = raw[d]["prices"]
                a,b = basis[minute][pos],basis[end][pos]
                y = truth[i]["targets"][h]
                if row["listing"]!=raw[d]["listings"][pos] or y["end"]!=row["session"]+end*60000000:
                    raise AssertionError("identity or endpoint")
                if (40+d)%4==1 and minute==56 and pos==(40+d)%50:
                    if y["status"]!="NO_ANCHOR" or row["price"] is not None:
                        raise AssertionError("late anchor")
                    continue
                band = max(10000,a)
                label = 2 if (b-a)*10000>band else 0 if (a-b)*10000>band else 1
                ret = float(Fraction(b-a,a))
                if (Fraction(row["price"])!=Fraction(a,100) or y["status"]!="MATURE" or
                        y["direction"]!=("DOWN","NEUTRAL","UP")[label] or abs(ret-float(y["value"]))>1e-15):
                    raise AssertionError("outcome")
                actual.append((label,ret,a/100))
            chosen = payload[result["selected"]]
            base = payload[result["reference"]["brier"]]
            signs = [v[0] for v in actual]
            def probability_loss(item):
                p = np.array(item["probabilities"])
                return np.sum((p-np.eye(3)[signs])**2,axis=1)
            differences = probability_loss(base)-probability_loss(chosen)
            session_means = [float(differences[np.array(ids)//400==j].mean()) for j in range(12)]
            sorted_p = np.sort(np.array(chosen["probabilities"]),axis=1)
            weak = sorted_p[:,2]<.45
            close = sorted_p[:,2]-sorted_p[:,1]<.05
            if not np.array_equal(weak|close,chosen["abstain"]):
                raise AssertionError("policy mismatch")
            risk = result["validation"]
            for j,metric in enumerate(("brier","mae","wis")):
                if risk[result["reference"][metric]][j]!=min(risk[k][j] for k in
                        ("zero","median","persistence","ew","ar","linear")):
                    raise AssertionError("metric benchmark selection")
            if risk[result["selected"]][0]!=min(v[0] for v in risk.values()):
                raise AssertionError("validation selection")
            comparisons[h] = dict(meanSessionGain=float(np.mean(session_means)),
                medianSessionGain=float(np.median(session_means)), lowConfidence=int(weak.sum()),
                narrowMarginOnly=int((~weak & close).sum()),classCounts=np.bincount(signs,minlength=3).tolist())
            for kind,law in payload.items():
                briers,maes,intervals = [],[],[]
                for i,(label,ret,p) in enumerate(actual):
                    probs = law["probabilities"][i]
                    q = law["quantiles"][i]
                    if (min(probs)<0 or abs(fsum(probs)-1)>1e-12 or sorted(q)!=q or q[0]<=-1
                            or not isclose(law["meanPrice"][i],p+p*law["mean"][i],abs_tol=1e-11,rel_tol=0)):
                        raise AssertionError("invalid law")
                    for k,u in enumerate((.05,.1,.5,.9,.95)):
                        band = max(.01/p,.0001)
                        if ((u<=probs[0]-1e-12 and q[k]>=-band) or (u>1-probs[2]+1e-12 and q[k]<=band)
                                or (probs[0]+1e-12<u<1-probs[2]-1e-12 and abs(q[k])>band)
                                or abs(law["priceQuantiles"][i][k]-(p+p*q[k]))>1e-11):
                            raise AssertionError("CDF incompatibility")
                    briers.append(1-2*probs[label]+fsum(x*x for x in probs))
                    maes.append(abs(p*ret-p*q[2]))
                    intervals.append(fsum((ret-v)*(u-int(ret<v)) for u,v in
                                          zip((.05,.1,.5,.9,.95),q))/2.5)
                expected = result["models"][kind]
                worst = np.maximum(worst,[abs(fsum(values)/len(actual)-expected[key])
                     for values,key in zip((briers,maes,intervals),("brier","mae","wis"))])
                total += len(actual)
        if total!=4797*9*9 or max(worst)>1e-12:
            raise AssertionError(worst)
        summary["panels"][name] = dict(sessions=12,obligations=4800*9,eligible=4797*9,withheld=27,
            support=support,comparisons=comparisons,variantsChecked=total,maxErrors=worst.tolist(),selected=selected,restoreRefusals=4)
    (HOME/"aggregate"/"verification.json").write_bytes(encode(summary))
    print(summary)


if __name__=="__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("witness")
    verify(parser.parse_args().witness)
