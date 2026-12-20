"""Frozen company primitive extraction and index-only references."""
import numpy as np
from constituent import models as cash
from constituent.law import verify, residuals
from research.baseline.models import learn_scale, transform
from research.clock import digest, M
from .data import (MARKET, TARGETS, FIRST, Q, CFG, EDITION, roster, require, COLUMNS, IDS)
from .law import Coupling, Law


class Batch:
    def __init__(self,cuts):
        rows = []
        for c in cuts:
            sid,t = c["session"],c["decision"]
            people = roster(sid)
            require(c["edition"]==EDITION and [x["listing"] for x in c["rows"]]==IDS and
                    sid==FIRST+c["day"]*1440*M and t-sid in [n*M for n in CFG["decisions"]]
                    and all(m.eligible(t) for m in people),"MEMBERSHIP")
            for r,m in zip(c["rows"]+[c["index"]],people,strict=True):
                require(r["identity"]==digest(m) and r.get("decision",t)==t and r.get("session",sid)==sid
                        and (r["price"] is None or (r["revision"] and t-5000000<=r["known"]<t)),
                        "STALE_OR_WRONG_AUTHORITY")
            require(not c["index"]["x"].keys()-set(MARKET),"INDEX_ALLOWLIST")
            rows.extend(c["rows"])
        self.cuts = cuts
        self.panel = cash.Panel(rows)
        self.available = (np.array(self.panel.status)=="ELIGIBLE").reshape(-1,50)
        self.price = np.array([c["index"]["price"] for c in cuts],float)
        self.x = np.array([[c["index"]["x"].get(k) for k in MARKET] for c in cuts],float)
        self.direct = (np.isfinite(self.price) & (self.price>0) & np.isfinite(self.x).all(1)
                       & np.array([not c["boundary"] for c in cuts]))
        self.full = self.direct & self.available.all(1)
        self.exposure = self.panel.price.reshape(-1,50)*Q/CFG["divisor"]

    def aligned(self,h,truth,before):
        targets = []
        for c,block in zip(self.cuts,truth,strict=True):
            v = block[h]
            n = TARGETS[h]
            u = c["decision"]+n*M if n else c["session"]+160*M
            require(v["h"]==h and v["t"]==c["decision"] and v["end"]==u and u+2*M==v["maturity"]<before
                    and v["edition"]==EDITION and v["anchors"]==digest([r["revision"] for r in c["rows"]]),
                    "INCOMPATIBLE_OR_UNMATURED")
            targets.append(v)
        y = np.array([r["cash"] for r in targets],float)
        index = np.array([r["index"] for r in targets],float)
        require(y.shape==(len(self.cuts),50) and np.isfinite(y[self.full]).all()
                and np.isfinite(index[self.direct]).all(),"INCOMPLETE_TARGETS")
        return y,index


def primitive(panel,ids,model):
    loc,scale = cash.location_scale(panel,ids,model)
    require(len(loc)==len(ids) and np.isfinite([loc,scale]).all() and (scale>0).all(),"INVALID_PRIMITIVE")
    return loc,scale


def historical(record,h,rights,now):
    """Recover selected SNT-09A laws under their original trusted registration without opening labels."""
    from constituent.registry import restore
    from constituent.panel import db
    from research.store import read
    m = restore(record,rights,now)[h]
    kind = m["selected"]
    path = db(record["name"])
    f = cash.Panel(read(path,record["inputs"],"rows",rights,now))
    saved = read(path,record["forecasts"][h],"outputs",rights,now)[kind]
    eligible = f.eligible
    for group,model in zip(cash.groups(f,kind),m["variants"][kind],strict=True):
        take = np.flatnonzero(np.isin(eligible,group))
        j = eligible[take]
        loc,s = primitive(f,j,model)
        verify({k:np.asarray(v)[take] for k,v in saved.items()},loc,s,model["atoms"],f.price[j],f.tick[j])
        yield dict(model=record["model"],horizon=h,rows=[f.rows[i] for i in j],
                   price=f.price[j],location=loc,scale=s,atoms=model["atoms"])


def index_design(x,pre,kind):
    z = transform(x,pre)
    if kind=="interaction":
        return np.column_stack((z,z[:,1]*z[:,7],z[:,1]*z[:,6],abs(z[:,1:6])))
    return z


def bucket(x):
    return np.sign(x[:,0]).astype(int)+3*(x[:,6]>=60)


def direct_fit(x,y,kind):
    require(kind in CFG["direct"] and len(x)>=48 and np.isfinite(y).all(),"DIRECT_SUPPORT")
    model = dict(kind=kind)
    if kind in ("ridge","interaction"):
        pre = learn_scale(x)
        z = index_design(x,pre,kind)
        beta = cash.ridge(z,y,.35)
        model.update(pre=pre,beta=beta)
        if kind=="interaction":
            model["logScale"] = cash.ridge(z,np.log(.00005+abs(y-z@beta)),1.)
    if kind=="conditional":
        b = bucket(x)
        model.update(cells={str(k):float(np.median(y[b==k])) for k in np.unique(b) if (b==k).sum()>=4},
                     fallback=float(np.median(y)))
    if kind=="ar":
        lag = x[:,0]
        slope = (lag-lag.mean())@(y-y.mean())/(((lag-lag.mean())**2).sum()+1e-12)
        model.update(slope=float(slope),intercept=float(y.mean()-slope*lag.mean()))
    return model


def direct_params(model,x):
    k = model["kind"]
    if k in ("ridge","interaction"):
        z = index_design(x,model["pre"],k)
        return z@model["beta"],np.exp(z@model["logScale"]) if k=="interaction" else np.ones(len(x))
    if k=="ar":
        point = x[:,0]*model["slope"]+model["intercept"]
    elif k=="conditional":
        point = np.array([model["cells"].get(str(i),model["fallback"]) for i in bucket(x)])
    else:
        point = dict(zero=np.zeros(len(x)),persistence=x[:,0],ew=x[:,5])[k]
    return point,np.ones(len(x))


def train(h,train_batch,training,cal,calibration):
    y,ix = train_batch.aligned(h,training,FIRST+32*1440*M)
    yc,ic = cal.aligned(h,calibration,FIRST+49*1440*M)
    ids = np.flatnonzero(np.isfinite(y.ravel()))
    estimator = cash.fit(train_batch.panel,y.ravel(),ids,"pooled")
    aligned = np.flatnonzero(cal.full)
    require(len(aligned)>=60,"TOO_FEW_COMPLETE_VECTORS")
    flat = (aligned[:,None]*50+np.arange(50)).ravel()
    loc,scale = primitive(cal.panel,flat,estimator)
    errors = (yc[aligned]-loc.reshape(-1,50))/scale.reshape(-1,50)
    delta = ic[aligned]*cal.price[aligned]-(cal.exposure[aligned]*yc[aligned]).sum(1)
    delta[abs(delta)<1e-10] = 0.  # roundoff below the SNT-07 arithmetic tolerance
    direct = {}
    for k in CFG["direct"]:
        model = direct_fit(train_batch.x[train_batch.direct],ix[train_batch.direct],k)
        mu,s = direct_params(model,cal.x[cal.direct])
        direct[k] = model | dict(atoms=residuals(ic[cal.direct],mu,s))
    return dict(horizon=h,edition=EDITION,model=estimator,direct=direct,training=int(len(ids)),
                trainingIndex=int(train_batch.direct.sum()),calibrationIndex=int(cal.direct.sum()),
                cuts=[cal.cuts[i]["decision"] for i in aligned],listings=IDS,
                vectors=np.column_stack((errors,delta)).tolist(),seed=CFG["shuffleSeed"]+list(TARGETS).index(h))


class Engine:
    def __init__(self,h,model,batch):
        require(model["horizon"]==h and len(model["cuts"])>=60 and model["edition"]==EDITION and model["listings"]==IDS and
                len(set(model["cuts"]))==len(model["vectors"])==len(model["cuts"]) and
                max(model["cuts"])<FIRST+49*1440*M,"MODEL_AUTHORITY")
        self.coupling = Coupling(model["vectors"],model["seed"])
        self.atoms = np.sort(self.coupling.aligned[:,:50],axis=0)
        self.batch = batch
        self.h = h
        self.loc = np.full(len(batch.panel.rows),np.nan)
        self.scale = self.loc.copy()
        ids = batch.panel.eligible
        if len(ids):
            self.loc[ids],self.scale[ids] = primitive(batch.panel,ids,model["model"])
        self.direct = {}
        for k,m in model["direct"].items():
            j = np.flatnonzero(batch.direct)
            mu,s = direct_params(m,batch.x[j])
            self.direct[k] = {i:Law.uniform(batch.price[i]*(a+b*np.asarray(m["atoms"])))
                              for i,a,b in zip(j,mu,s,strict=True)}

    def laws(self,i):
        if not self.batch.direct[i]:
            return {},{}
        laws = {k:v[i] for k,v in self.direct.items()}
        if not self.batch.full[i]:
            return laws,{}
        rows = slice(50*i,50*i+50)
        a = self.batch.exposure[i]
        bottom,product,diag = self.coupling.project(self.loc[rows],self.scale[rows],a)
        laws.update(bottom=bottom,product=product)
        return laws,diag
