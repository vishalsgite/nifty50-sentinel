"""Build role-specific masks without changing the inference population."""
from collections import Counter
import numpy as np

from indexlab.models import IDS, Batch, cash, primitive, direct_fit, direct_params, residuals
from research.clock import Event, D
from .data import (book_features, event_anchor, roster, CFG, FIRST, NOW, RIGHTS, Context, EDITION, M, TARGETS, binding, digest, require)


def validate_lineage(c):
    ctx = Context(RIGHTS,NOW)
    t = c["decision"]
    for m,r in zip(roster(c["session"])[:-1],c["rows"],strict=True):
        trail = r["book"]
        values = {k:r["x"][k] for k in ("quote.spread","quote.imbalance") if k in r["x"]}
        if r["price"] is None:
            require(not trail and not values,"MISSING_ANCHOR")
            continue
        require(trail and trail["grant"]==digest(RIGHTS) and trail["replay"]==NOW,"BOOK_GRANT")
        event = trail["event"]
        if isinstance(event,dict):
            v = event["value"]
            event = Event(**(event|dict(value=v|dict(bid=D(v["bid"]),ask=D(v["ask"])))))
        anchor = event_anchor(ctx,m,r,t)
        fields,reason = book_features(ctx,anchor,event)
        require(fields==values and reason==trail["status"],"BOOK_REPLAY")


class Population(Batch):
    def __init__(self,cuts,role):
        super().__init__(cuts)
        lo,hi = CFG["blocks"][role]
        self.role = role
        self.before = NOW if role=="final" else FIRST+hi*1440*M
        self.keys = []
        for c in cuts:
            require(lo<=c["day"]<hi and c["authority"]==digest(Context(RIGHTS,NOW))
                    and c["phase"]==CFG["schema"],"ROLE_OR_AUTHORITY")
            validate_lineage(c)
            self.keys.append(binding(c))
        require(len(set(self.keys))==len(cuts),"DUPLICATE_CUT")

    def admit(self,h,truth,role):
        require(role==self.role,"WRONG_ROLE")
        n = TARGETS[h]
        cash,index,codes = [],[],[]
        for c,key,block in zip(self.cuts,self.keys,truth,strict=True):
            v = block[h]
            end = c["decision"]+n*M if n else c["session"]+160*M
            require(v["t"]==c["decision"] and v["h"]==h and v["end"]==end and end+2*M==v["maturity"]
                    and v["binding"]==key and v["edition"]==EDITION and len(v["cash"])==50
                    and len(v["codes"])==len(v["revisions"])==51,"INCOMPATIBLE_TARGET")
            for code,value,rev in zip(v["codes"],v["cash"]+[v["index"]],v["revisions"],strict=True):
                require((code=="MATURE")==bool(value is not None) and
                        (value is None or (rev and np.isfinite(value))),"BAD_OUTCOME")
            cash.append(v["cash"])
            index.append(v["index"])
            codes.append(v["codes"] if v["maturity"]<self.before else ["PENDING"]*51)
        return Admission(self,np.array(cash,float),np.array(index,float),np.array(codes))


class Admission:
    def __init__(self,batch,cash,index,codes):
        self.cash,self.index = cash,index
        self.cash_ok = batch.available & (codes[:,:50]=="MATURE")
        self.index_ok = batch.direct & (codes[:,50]=="MATURE")
        self.joint = self.index_ok & self.cash_ok.all(1)
        self.paired = batch.full & self.index_ok
        self.ids = np.flatnonzero(self.cash_ok.ravel())
        feature = np.array(batch.panel.status).reshape(-1,50)
        def audit(status,outcomes,admitted):
            joint = Counter(f+"|"+y for f,y in zip(status.flat,outcomes.flat,strict=True))
            require(sum(joint.values())==admitted.size,"DISPOSITION")
            return dict(scheduled=admitted.size,eligible=int(admitted.sum()),
                        excluded=int((~admitted).sum()),status=joint)
        ix = np.array([c["boundary"] or ("NO_ANCHOR" if c["index"]["price"] is None
                       else "ELIGIBLE" if ok else "INSUFFICIENT_HISTORY")
                       for c,ok in zip(batch.cuts,batch.direct)])
        self.report = dict(cash=audit(feature,codes[:,:50],self.cash_ok),
                           index=audit(ix,codes[:,50],self.index_ok),joint=int(self.joint.sum()),
                           paired=int(self.paired.sum()),cohort=digest([batch.keys,self.ids.tolist(),
                           np.flatnonzero(self.index_ok).tolist(),np.flatnonzero(self.joint).tolist()]))


def train(h,train_batch,training,cal,calibration):
    tr = train_batch.admit(h,training,"train")
    ca = cal.admit(h,calibration,"calibration")
    y,ix = tr.cash,tr.index
    yc,ic = ca.cash,ca.index
    ids = tr.ids
    estimator = cash.fit(train_batch.panel,y.ravel(),ids,"pooled")
    aligned = np.flatnonzero(ca.joint)
    require(len(aligned)>=60,"TOO_FEW_COMPLETE_VECTORS")
    flat = (aligned[:,None]*50+np.arange(50)).ravel()
    loc,scale = primitive(cal.panel,flat,estimator)
    errors = (yc[aligned]-loc.reshape(-1,50))/scale.reshape(-1,50)
    delta = ic[aligned]*cal.price[aligned]-(cal.exposure[aligned]*yc[aligned]).sum(1)
    delta[abs(delta)<1e-10] = 0.  # roundoff below the SNT-07 arithmetic tolerance
    direct = {}
    for k in CFG["direct"]:
        model = direct_fit(train_batch.x[tr.index_ok],ix[tr.index_ok],k)
        mu,s = direct_params(model,cal.x[ca.index_ok])
        direct[k] = model | dict(atoms=residuals(ic[ca.index_ok],mu,s))
    return dict(admission=dict(train=tr.report,calibration=ca.report),horizon=h,edition=EDITION,model=estimator,direct=direct,training=int(len(ids)),
                trainingIndex=int(tr.index_ok.sum()),calibrationIndex=int(ca.index_ok.sum()),
                cuts=[cal.cuts[i]["decision"] for i in aligned],listings=IDS,
                vectors=np.column_stack((errors,delta)).tolist(),seed=CFG["shuffleSeed"]+list(TARGETS).index(h))
