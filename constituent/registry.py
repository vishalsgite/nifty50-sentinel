"""An external trusted pin is required at each transition. SQLite stores inert JSON."""
import platform
from datetime import datetime, timezone
from hashlib import sha256
from pathlib import Path
import numpy as np
from research.baseline.artifacts import code
from research.clock import HORIZONS, M, digest
from research.store import read, seal
from .panel import (CONFIG, HOME, SCHEMA, SEEDS, ROLES, FREEZES, COLUMNS,
                    REFERENCE_ID, CALENDAR, db, load, header, roster)
from .models import Panel, VARIANTS, train, predict


def environment():
    sources = [Path("constituent",p) for p in ("CompanyPanel.java","generate.py","panel.py",
                                               "models.py","law.py","registry.py","run.py","evaluate.py")]
    return dict(version=CONFIG["version"], protocol=CONFIG, application=code(),
                python=platform.python_version(), numpy=np.__version__, schema=SCHEMA,
                edition=REFERENCE_ID, calendar=CALENDAR, columns=list(COLUMNS),
                package=digest({p.name:sha256(p.read_bytes().replace(b"\r\n",b"\n")).hexdigest() for p in sources}))


def register(record,rights,now):
    name,dataset = record["name"],record["dataset"]
    dev,rows,truth = load(name,dataset,False,rights,now)
    if dev!=record["development"]:
        raise ValueError("DEVELOPMENT_DIGEST")
    f = Panel(rows)
    fits = {h:train(f,truth,h) for h in HORIZONS}
    # The model bytes contain only development provenance. A separate envelope binds the sealed final inputs.
    model = seal(db(name),header(name) | dict(development=dev),
                 dict(fits=fits,environment=environment(),development=dev,roles=ROLES,freezes=FREEZES),rights,now)
    return dict(name=name,dataset=dataset,model=model,development=dev)


def restore(record,rights,now):
    name,key = record["name"],record["model"]
    path = db(name)
    ids = read(path,record["dataset"],"development",rights,now)
    if (read(path,key,"environment",rights,now)!=environment()
            or read(path,key,"development",rights,now)!=digest(ids) or digest(ids)!=record["development"]):
        raise ValueError("INCOMPATIBLE_REGISTRATION")
    fits = read(path,key,"fits",rights,now)
    if set(fits)!=set(HORIZONS):
        raise ValueError("MISSING_HORIZON")
    for h,m in fits.items():
        if (m["horizon"]!=h or set(m["variants"])!=set(VARIANTS) or m["selected"] not in VARIANTS
                or set(m["reference"])!={"brier","mae","wis"}):
            raise ValueError("INCOMPATIBLE_MODEL")
    return fits


def blind(record,rights,now):
    name = record["name"]
    fits = restore(record,rights,now)
    block,rows,truth = load(name,record["dataset"],True,rights,now)
    if truth or any("targets" in r for r in rows):
        raise ValueError("OUTCOME_EXPOSURE")
    f = Panel(rows)
    ids = f.eligible
    common = header(name) | record | dict(final=block,profile="MARKET_ONLY",unit="INR/share")
    # Matrix row index resolves every source key and exact company/issuer/security via the session roster.
    inputs = seal(db(name),common,dict(rows=rows, status=f.status, eligible=ids.tolist(),
                  members=[roster(int(s))[:-1] for s in np.unique(f.session)],
                  missing=np.isnan(f.x).tolist(), columns=COLUMNS),rights,now)
    forecasts = {}
    for h,n in HORIZONS.items():
        outputs = {k:{field:v.tolist() for field,v in predict(f,ids,k,m).items()}
                   for k,m in fits[h]["variants"].items()}
        ends = [r["decision"]+n*M if n else r["session"]+160*M for r in rows]
        forecasts[h] = seal(db(name),common | dict(inputs=inputs,horizon=h),
                             dict(outputs=outputs,ends=ends,selected=fits[h]["selected"]),rights,now)
    return record | dict(inputs=inputs,forecasts=forecasts)


def publish(stage,records,rights,now,parent):
    if [r["name"] for r in records]!=list(SEEDS):
        raise ValueError("SCENARIO_POPULATION")
    store = HOME/"registry.sqlite"
    pin = seal(store,header("registry") | dict(parent=parent),{stage:records},rights,now)
    # Only the post-commit wall witness can expose this bundle. No synthetic live forecast time.
    witness = seal(store,header("registry"),dict(witness=dict(stage=stage,pin=pin,parent=parent,
                   usableUTC=datetime.now(timezone.utc).isoformat())),rights,now)
    return pin,witness


def opened(stage,witness,rights,now):
    store = HOME/"registry.sqlite"
    w = read(store,witness,"witness",rights,now)
    if w["stage"]!=stage:
        raise ValueError("WRONG_STAGE")
    return w,read(store,w["pin"],stage,rights,now)
