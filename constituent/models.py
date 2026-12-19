"""Training-only normalization. Local, sector and pooled cash conditional laws."""
import numpy as np

from research.baseline.models import learn_scale, transform
from research.baseline.metrics import CLASSES, score
from research.clock import M, HORIZONS
from research.folds import assign
from .panel import CONFIG, COLUMNS, GROUPS, ROLES, FREEZES, FIRST, roster, REFERENCE_ID
from .law import residuals, forecast, winners

MEMBERS = roster(FIRST)[:-1]
IDS = [m.listing for m in MEMBERS]
SECTORS = sorted({m.sector for m in MEMBERS})
REFS, ADV = CONFIG["references"], CONFIG["candidates"]
VARIANTS = REFS+ADV


class Panel:
    def __init__(self, rows):
        self.rows = rows
        self.entity = np.array([IDS.index(r["listing"]) for r in rows])
        self.sector = np.array([SECTORS.index(MEMBERS[i].sector) for i in self.entity])
        self.price = np.array([r["price"] for r in rows], float)
        self.session = np.array([r["session"] for r in rows])
        self.tick = np.array([float(MEMBERS[i].tick) for i in self.entity])
        self.x = np.array([[r["x"].get(k) for k in COLUMNS] for r in rows], float)
        self.status = []
        for r in rows:
            t, x = r["decision"], r["x"]
            if (x.keys()-set(COLUMNS) or r["edition"]!=REFERENCE_ID or r["basis"]!="CASH_RAW"
                    or r["window"]!=t-M or r["published"]<t-M or "targets" in r):
                raise ValueError("FEATURE_CONTRACT")
            if (r["published"]>=t or not r["measurement"]) and x.keys() & set(
                    GROUPS["B"]+GROUPS["C"]+("interval_volume",)+GROUPS["F"]+GROUPS["G"]+GROUPS["H"]):
                raise ValueError("FUTURE_CONTEXT")
            if r["price"] is None:
                self.status.append("NO_ANCHOR")
            elif not r["revision"] or r["known"] is None or not t-M < r["known"] < t or t-r["known"] > 5_000_000:
                raise ValueError("ANCHOR_CLOCK")
            else:
                self.status.append("ELIGIBLE" if set(GROUPS["A"])<=x.keys() else "INSUFFICIENT_HISTORY")
        self.eligible = np.flatnonzero(np.array(self.status)=="ELIGIBLE")
        if (not np.isfinite(self.price[self.eligible]).all() or (self.price[self.eligible]<=0).any()
                or np.isinf(self.x).any() or not np.isfinite(self.x[self.eligible,:8]).all()):
            raise ValueError("NON_FINITE_INPUT")

    def labels(self, h, truth):
        records, y, direction = [], [], []
        for i,(r,b) in enumerate(zip(self.rows,truth,strict=True)):
            t, sid = r["decision"], r["session"]
            n = HORIZONS[h]
            end = t+n*M if n else sid+160*M
            a = b["targets"][h]
            if ((t,r["listing"])!=(b["decision"],b["listing"]) or a["end"]!=end
                    or a["maturity"]<end+2*M or a["anchor"]!=r["revision"]):
                raise ValueError("TARGET_MISMATCH")
            status = a["status"] if self.status[i]=="ELIGIBLE" else self.status[i]
            records.append(dict(key=(t,r["listing"]),decision=t,session=sid,end=end,maturity=a["maturity"],
                                known=r["known"] or t-1,status=status))
            y.append(float(a["value"]) if status=="MATURE" else np.nan)
            direction.append(CLASSES.index(a["direction"]) if status=="MATURE" else -1)
        assignments = list(assign(records,ROLES,FREEZES).values())
        roles = {k:np.array([i for i,v in enumerate(assignments) if v==(k,"MATURE")],int)
                 for k in (*FREEZES,"FINAL")}
        return np.array(y), np.array(direction), roles


def groups(f, kind):
    codes = f.sector if kind=="sector" else np.zeros(len(f.rows),int) if kind=="pooled" else f.entity
    return [np.flatnonzero(codes==k) for k in range(int(codes.max())+1)]


def ridge(x,y,penalty):
    reg = np.eye(x.shape[1])*penalty
    reg[0,0] = 0
    return np.linalg.solve(x.T@x/len(x)+reg,x.T@y/len(x)).tolist()


def design(f, ids, m):
    z = transform(f.x[ids][:,m["columns"]],m["pre"])
    if m["kind"]=="linear":
        return z
    # Interact only admitted value columns, never pairing an omitted family via a mask.
    names = [COLUMNS[m["columns"][i]] for i in m["pre"]["keep"]]
    interactions = [("lag1","realized_variance"), ("lag1","peerLag"), ("indexLag","peerReturn"),
                    ("lag1","elapsed"), ("momentum","range_position"), ("quote.imbalance","quote.spread")]
    extra = [z[:,1+names.index(a)]*z[:,1+names.index(b)] for a,b in interactions if a in names and b in names]
    return np.column_stack([z]+extra)


def location_scale(f, ids, m):
    k = m["kind"]
    x = f.x[ids]
    if k in ADV or k=="linear":
        z = design(f,ids,m)
        unit = np.array(m["units"])[f.entity[ids]]
        return unit*(z@m["beta"]), unit*np.exp(z@m["logScale"]) if k in ADV else unit
    point = {"zero":np.zeros(len(ids)), "median":np.full(len(ids),m["median"]),
             "persistence":x[:,0], "ew":x[:,5], "ar":m["intercept"]+x[:,0]*m["slope"]}[k]
    return point, np.ones(len(ids))


def fit(f,y,ids,kind,omit=None):
    if len(ids)<48 or not np.isfinite(y[ids]).all() or kind not in VARIANTS:
        raise ValueError("UNSUPPORTED_FIT")
    lag, target = f.x[ids,0], y[ids]
    m = dict(kind=kind)
    if kind in ADV or kind=="linear":
        cols = [j for j,k in enumerate(COLUMNS) if k not in GROUPS.get(omit,()) and
                (kind!="linear" or k in GROUPS["A"]+("rsi","indexLag"))]
        m.update(columns=cols,pre=learn_scale(f.x[ids][:,cols]))
        z = design(f,ids,m)
        units = np.ones(50)
        codes = f.entity[ids]
        for i in np.unique(codes):
            observations = target[codes==i]
            if len(observations)<48:
                raise ValueError("INSUFFICIENT_ENTITY")
            units[i] = max(np.sqrt(np.mean(observations**2)),.0001)
        scaled = target/units[codes]
        m.update(units=units.tolist(),beta=ridge(z,scaled,CONFIG["penalty"]))
        if kind in ADV:
            response = np.log(.05+abs(scaled-z@m["beta"]))
            m["logScale"] = ridge(z,response,CONFIG["scalePenalty"])
    else:
        slope = np.dot(lag-lag.mean(),target-target.mean())/(np.dot(lag-lag.mean(),lag-lag.mean())+1e-12)
        m.update(median=float(np.median(target)),slope=float(slope),intercept=float(target.mean()-slope*lag.mean()))
    return m


def calibrate(f,y,ids,m):
    return m | dict(atoms=residuals(y[ids],*location_scale(f,ids,m)))


def predict(f,ids,kind,models):
    out = {}
    seen = np.zeros(len(ids),bool)
    for group,m in zip(groups(f,kind),models,strict=True):
        take = np.flatnonzero(np.isin(ids,group))
        j = ids[take]
        if m["kind"]!=kind or not len(j):
            raise ValueError("MODEL_GROUP")
        law = forecast(*location_scale(f,j,m),m["atoms"],f.price[j],f.tick[j])
        for k,v in law.items():
            if k not in out:
                out[k] = np.empty((len(ids),)+v.shape[1:],dtype=v.dtype)
            out[k][take] = v
        seen[take] = True
    if not seen.all():
        raise ValueError("UNSERVED_GROUP")
    return out


def losses(f,y,c,ids,law):
    return score(y[ids],c[ids],f.price[ids],law["median"],law["probabilities"],law["quantiles"],len(ids))[1]


def train(f,truth,h):
    y,c,roles = f.labels(h,truth)
    train_ids, validation, cal = [roles[k] for k in FREEZES]
    # Reserve the last four training sessions as a provisional residual library.
    cutoff = np.unique(f.session[train_ids])[-4]
    early, late = train_ids[f.session[train_ids]<cutoff],train_ids[f.session[train_ids]>=cutoff]
    variants, risk, ablation = {}, {}, {}
    for kind,omit in [(k,None) for k in VARIANTS]+[("pooled",k) for k in GROUPS]:
        group_ids = groups(f,kind)
        def part(index,group):
            return np.intersect1d(index,group,assume_unique=True)
        provisional = [calibrate(f,y,part(late,g),fit(f,y,part(early,g),kind,omit)) for g in group_ids]
        l = losses(f,y,c,validation,predict(f,validation,kind,provisional))
        if omit:
            ablation[omit] = (l-risk["pooled"]).mean(0).tolist()
        else:
            risk[kind] = l
            variants[kind] = [calibrate(f,y,part(cal,g),fit(f,y,part(train_ids,g),kind)) for g in group_ids]
    return dict(horizon=h, variants=variants, counts={k:len(v) for k,v in roles.items()},
                validation={k:v.mean(0).tolist() for k,v in risk.items()}, ablation=ablation,
                **winners(risk,REFS,ADV))
