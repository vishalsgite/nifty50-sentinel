"""Post-seal oracle. Integer outcomes, separate inverse-CDF and covariance implementations."""
from collections import Counter
from dataclasses import replace
from fractions import Fraction
import json
import sys
import numpy as np

from research.clock import encode, digest
from research.store import read
from .data import HOME, RIGHTS, NOW, M, Q, ORIGINAL, TARGETS, database, require, block
from .pipeline import restore
from .evaluate import witnessed, rows_for


def historical_check(local_witness=None):
    from constituent.registry import opened
    from constituent.panel import RIGHTS as prior, NOW as then
    from .models import historical
    # The accepted SNT-09A witness is independently retained in its published verification.
    with open("docs/snt-09a/evidence/verification.json","rb") as f:
        pin = json.load(f)["forecastWitness"]
    _,previous = opened("blind",local_witness or pin,prior,then)
    for record in previous:
        with open("docs/snt-09a/evidence/"+record["name"]+".json","rb") as f:
            require(record==json.load(f)["record"],"PRIOR_REGISTRATION")
    return {p["name"]:sum(len(v["rows"]) for h in TARGETS for v in historical(p,h,prior,then))
            for p in previous}


def oracle(stats,price,atoms,mass,v):
    total = mass.sum()
    prob = mass/total
    band = max(1.,price/10000)
    down = prob[atoms < -band].sum()
    neutral = prob[abs(atoms)<=band].sum()
    up = prob[atoms > band].sum()
    p = np.array([down,neutral,up])
    require(abs(p.sum()-1)<1e-12 and np.allclose(p,v["probabilities"],rtol=0,atol=1e-12),"MASS")
    # Quantile definition via the left and right limits of the empirical CDF.
    order = np.argsort(atoms)
    levels = np.array([5,10,50,90,95])
    cum = np.cumsum(mass[order])*100
    q = atoms[order[(cum[:,None]<levels*total).sum(0)]]
    require(np.allclose(q/price,v["quantiles"],atol=1e-12,rtol=0)
            and np.allclose(q+price,v["levels"],atol=1e-8,rtol=0)
            and np.allclose((q+price)[[0,4]],v["central90"],rtol=0,atol=1e-8)
            and np.allclose((q+price)[[1,3]],v["central80"],rtol=0,atol=1e-8)
            and abs(q[2]+price-v["medianLevel"])<1e-8 and min(atoms)>-price,"QUANTILES")
    mean = np.average(atoms,weights=mass)
    variance = np.average((atoms-mean)**2,weights=mass)
    stats["maxPointError"] = max(stats["maxPointError"],float(abs(mean-v["meanPoints"])),
                  float(abs(np.average(abs(atoms),weights=mass)-v["expectedAbsolutePoints"])),
                  float(abs(price+mean-v["meanLevel"])),float(abs(price*v["meanReturn"]-mean)))
    stats["maxVarianceError"] = max(stats["maxVarianceError"],float(abs(variance-v["variancePoints"])))
    stats["laws"] += 1


def check(record):
    name = record["name"]
    fits,selection = restore(record,RIGHTS,NOW)
    report = json.loads((HOME/"aggregate"/(name+".json")).read_bytes())
    truth = read(database(name),report["labels"],"truth",RIGHTS,NOW)
    data = [json.loads(line) for line in (HOME/(name+".jsonl")).read_bytes().splitlines()[63:]]
    cuts,_ = block(record,"final")
    stats = Counter()
    for patch,rights,now in [({},replace(RIGHTS,revoked=True),NOW),({},RIGHTS,RIGHTS.expires),
                             (dict(model="f"*64),RIGHTS,NOW),(dict(dataset="0"*64),RIGHTS,NOW)]:
        try:
            restore(record|patch,rights,now)
        except (ValueError,PermissionError):
            stats["denials"] += 1
        else:
            raise AssertionError("UNAUTHORIZED_RESTORE")
    for h,minutes in TARGETS.items():
        m = fits[h]
        vectors = np.array(m["vectors"])
        count = len(vectors)
        rng = np.random.default_rng(m["seed"])
        shuffled = np.stack([np.hstack([col[rng.permutation(count)] for _ in range(16)])
                             for col in vectors.T],axis=1)
        joint = np.concatenate((vectors,shuffled))
        mass = np.array([64]*count+[1]*len(shuffled),np.int64)
        cov = np.cov(joint,rowvar=False,fweights=mass,ddof=0)
        require(np.linalg.eigvalsh(cov)[0]>-1e-9,"PSD")
        by_model = {}
        for cut,row,l in zip(cuts,rows_for(record,h),truth,strict=True):
            stats["obligations"] += 1
            t = cut["decision"]
            n = (t-cut["session"])//M
            j = n+minutes if minutes else 160
            source = data[cut["day"]-63]["prices"]
            a,b = source[n],source[j]
            y = l[h]
            require(row["inputs"]==digest(cut) and row["horizon"]==h and row["decision"]==t and
                    row["end"]==cut["session"]+j*M and y["maturity"]==row["end"]+120000000,"TIME")
            if not row["estimates"]:
                require(y["index"] is None and row["status"] in ("INDEX_UNAVAILABLE","REBALANCE"),"MISSING")
                continue
            price = a[-1]/100
            change = b[-1]-a[-1]
            cls = 1 if abs(change)*10000<=max(1000000,a[-1]) else 2 if change>0 else 0
            require(price==row["anchor"] and y["direction"]==("DOWN","NEUTRAL","UP")[cls] and
                    abs(float(Fraction(change,a[-1]))-y["index"])<1e-15,"OUTCOME")
            ix = np.array([cut["index"]["x"][k] for k in ("lag1","lag2","lag3","lag4","lag5","ew","elapsed","remaining")])
            candidate = {}
            for k,d in m["direct"].items():
                scale = 1.
                if k in ("ridge","interaction"):
                    pre = d["pre"]
                    values = ix[pre["keep"]]
                    z = (np.minimum(np.maximum(values,pre["limits"][0]),pre["limits"][1])-pre["mu"])/pre["scale"]
                    design = np.r_[1.,z,np.zeros(len(z))]
                    if k=="interaction":
                        design = np.r_[design,z[0]*z[6],z[0]*z[5],abs(z[:5])]
                        scale = np.exp(np.dot(design,d["logScale"]))
                    loc = np.dot(design,d["beta"])
                elif k=="ar":
                    loc = d["intercept"]+d["slope"]*ix[0]
                elif k=="conditional":
                    loc = d["cells"].get(str(int(np.sign(ix[0]))+3*int(n>=60)),d["fallback"])
                else:
                    loc = {"zero":0.,"ew":ix[5],"persistence":ix[0]}[k]
                candidate[k] = ((loc+np.array(d["atoms"])*scale)*price,np.ones(len(d["atoms"]),np.int64))
            companies = row["companies"]
            mask = [v["expectedPoints"] is not None for v in companies]
            require(abs(sum(ORIGINAL[mask])-row["predictedWeight"])<1e-12 and
                    abs(sum(ORIGINAL[np.logical_not(mask)])-row["missingPredicted"])<1e-12,"MASS_LOSS")
            if all(mask):
                stats["full"] += 1
                # Independent oracle uses integer paise and explicit blocks of adjusted shares.
                capital = sum(int(q)*p for q,p in zip(Q,a))
                delta = sum(int(q)*(e-s) for q,e,s in zip(Q,b,a))
                require(abs(row["reconstructed"]-capital/50000)<1e-8,"LEVEL")
                if name=="exact":
                    require(delta==500*change and capital==500*a[-1],"EXACT_ORACLE")
                loc = np.array([v["location"] for v in companies])
                s = np.array([v["scale"] for v in companies])
                exposure = Q*np.asarray(a[:50])/50000
                means = exposure*(loc+vectors[:,:50].mean(0)*s)
                require(np.allclose(means,[v["expectedPoints"] for v in companies],atol=1e-8,rtol=0)
                        and abs(sum(z["points"] for z in row["sectors"].values())-means.sum())<1e-8,"POINTS")
                require(np.allclose(exposure/exposure.sum(),[v["effectiveWeight"] for v in companies],
                                    rtol=0,atol=1e-12),"WEIGHT")
                loading = np.r_[exposure*s,1.]
                variance = float(np.einsum("i,ij,j->",loading,cov,loading))
                stats["maxQuadraticError"] = max(stats["maxQuadraticError"],abs(variance-row["dependence"]["variance"]))
                points = (loc+joint[:,:50]*s)@exposure+joint[:,-1]
                candidate["bottom"] = (points,mass)
                candidate["product"] = (points[count:],mass[count:])
                ref = selection[h]["references"]["brier"]
                frac = int(4*selection[h]["bottomMass"])
                direct,dm = candidate[ref]
                candidate["hybrid"] = (np.r_[points,direct],np.r_[mass*frac*dm.sum(),dm*(4-frac)*mass.sum()])
            require(set(row["estimates"])==set(candidate),"MISSING_ESTIMATES")
            for k,(atoms,mult) in candidate.items():
                out = row["estimates"][k]
                oracle(stats,price,atoms,mult,out)
                if all(mask):
                    p,q = np.array(out["probabilities"]),np.array(out["quantiles"])
                    ret = change/a[-1]
                    wis = sum((ret-v)*(u-(1 if ret<v else 0)) for v,u in zip(q,[.05,.1,.5,.9,.95]))/2.5
                    by_model.setdefault(k,[]).append([1+p@p-2*p[cls],abs(change/100-price*q[2]),wis])
        for k,z in by_model.items():
            obs = report["results"][h]["models"][k]
            stats["maxLossError"] = max(stats["maxLossError"],float(np.max(np.abs(
                     np.mean(z,axis=0)-[obs["brier"],obs["mae"],obs["wis"]]))))
    require(stats["maxLossError"]<1e-10 and stats["maxPointError"]<1e-8 and
            max(stats["maxQuadraticError"],stats["maxVarianceError"])<1e-7,"ARITHMETIC")
    print(name,stats)
    return stats


if __name__=="__main__":
    results = {r["name"]:check(r) for r in witnessed(sys.argv[1])}
    (HOME/"aggregate"/"verification.json").write_bytes(encode(dict(results=results,prior=historical_check(*sys.argv[2:]))))
