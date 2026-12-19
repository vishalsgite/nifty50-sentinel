"""Small transparent estimators. All parameters are numeric JSON values, never executable objects."""
import numpy as np
from .metrics import LEVELS, valid

REFERENCES = ("zero", "median", "conditional", "persistence", "ew", "ar")
RIDGE = .35
LOGIT = .15
MIN_TRAIN = 24
TEMPERATURES = (.75, 1., 1.5, 2.)


def learn_scale(x):
    if np.isinf(x).any():
        raise ValueError("INFINITE_INPUT")
    # Drop training-empty columns. Add a missing flag even for a constant observed value.
    keep = np.flatnonzero(np.isfinite(x).any(axis=0))
    z = x[:, keep]
    limits = np.nanquantile(z, [.01, .99], axis=0)
    z = np.clip(z, *limits)
    sd = np.nanstd(z, axis=0)
    return dict(keep=keep.tolist(), limits=limits.tolist(), mu=np.nanmean(z, axis=0).tolist(),
                scale=np.where(sd > 1e-12, sd, 1).tolist())


def transform(x, spec):
    if np.isinf(x).any():
        raise ValueError("INFINITE_INPUT")
    z = x[:, spec["keep"]]
    normalized = (np.clip(z, *spec["limits"])-spec["mu"])/spec["scale"]
    return np.column_stack((np.ones(len(x)), np.nan_to_num(normalized), np.isnan(z)))


def softmax(logits):
    z = np.exp(logits-logits.max(axis=1, keepdims=True))
    return z/z.sum(axis=1, keepdims=True)


def estimate(x, y, classes):
    # Penalties on mean loss, no intercept penalty. Fixed step from a curvature upper bound.
    gram = x.T@x/len(x)
    reg = np.eye(x.shape[1])
    reg[0, 0] = 0
    beta = np.linalg.solve(gram+RIDGE*reg, x.T@y/len(x))
    weights = np.zeros((x.shape[1], 3))
    weights[0] = np.log(np.bincount(classes, minlength=3)+1)
    target = np.eye(3)[classes]
    step = 1/(.5*np.linalg.norm(gram, ord=np.inf)+LOGIT)
    for _ in range(100):
        grad = x.T@(softmax(x@weights)-target)/len(x)
        grad[1:] += LOGIT*weights[1:]
        weights -= step*grad
    return beta.tolist(), weights.tolist()


def bucket(x):
    return np.sign(x[:, 0]).astype(int)+3*(x[:, 6] >= 60)


def population(y, classes):
    return dict(n=len(y), median=float(np.median(y)),
                p=((np.bincount(classes, minlength=3)+1)/(len(y)+3)).tolist())


def fit(kind, frame, truth, train):
    x, y, c = frame.x[train], truth.y[train], truth.actual[train]
    if len(y) < MIN_TRAIN or not np.isfinite(y).all() or not np.isfinite(x[:, :8]).all():
        raise ValueError("INSUFFICIENT_HISTORY")
    model = dict(kind=kind, columns=list(frame.columns), unit=frame.unit, temperature=1.)
    if kind == "ridge_logit":
        model["pre"] = learn_scale(x)
        model["beta"], model["weights"] = estimate(transform(x, model["pre"]), y, c)
    elif kind in REFERENCES:
        model["global"] = population(y, c)
        if kind == "conditional":
            b = bucket(x)
            model["buckets"] = {str(k): population(y[b == k], c[b == k]) for k in np.unique(b)
                                if (b == k).sum() >= 4}
        if kind == "ar":
            z = x[:, 0]
            slope = np.dot(z-z.mean(), y-y.mean())/(np.dot(z-z.mean(), z-z.mean())+1e-12)
            model.update(slope=float(slope), intercept=float(y.mean()-slope*z.mean()))
    else:
        raise ValueError("UNKNOWN_MODEL")
    point, _, _ = raw(model, frame.subset(train))
    model["offsets"] = np.quantile(y-point, LEVELS).tolist()
    return model


def raw(model, frame):
    x, k = frame.x, model["kind"]
    if list(frame.columns) != model["columns"] or model["unit"] != frame.unit:
        raise ValueError("SCHEMA_OR_UNIT")
    if not np.isfinite(x[:, :8]).all():
        raise ValueError("MISSING_LAG")
    fallback = np.zeros(len(x), dtype=bool)
    if k == "ridge_logit":
        z = transform(x, model["pre"])
        return z@model["beta"], softmax((z@model["weights"])/model["temperature"]), fallback
    g = model["global"]
    p = np.tile(g["p"], (len(x), 1))
    if k == "conditional":
        keys = [str(i) for i in bucket(x)]
        pops = [model["buckets"].get(key, g) for key in keys]
        return (np.array([v["median"] for v in pops]), np.array([v["p"] for v in pops]),
                np.array([key not in model["buckets"] for key in keys]))
    if k == "ar":
        point = model["intercept"]+x[:, 0]*model["slope"]
    else:
        point = dict(zero=np.zeros(len(x)), median=np.full(len(x), g["median"]),
                     persistence=x[:, 0], ew=x[:, 5])[k]
    return point, p, fallback


def calibrate(model, frame, truth, ids):
    if len(ids) < 12:
        raise ValueError("INSUFFICIENT_CALIBRATION")
    subset = frame.subset(ids)
    if model["kind"] == "ridge_logit":
        target = np.eye(3)[truth.actual[ids]]
        def loss(temp):
            return float(np.mean((raw(model | {"temperature": temp}, subset)[1]-target)**2))
        model["temperature"] = min(TEMPERATURES, key=loss)
    point, _, _ = raw(model, subset)
    model["offsets"] = np.quantile(truth.y[ids]-point, LEVELS).tolist()
    return model


def predict(model, frame):
    price = frame.price
    if not np.isfinite(price).all() or np.any(price <= 0):
        raise ValueError("INVALID_PRICE")
    point, p, fallback = raw(model, frame)
    q = point[:, None]+model["offsets"]
    valid(p, q)
    if np.any(q <= -1) or not np.isfinite(point).all() or np.any(point <= -1):
        raise ValueError("UNSUPPORTED_PRICE_SUPPORT")
    return point, p, q, fallback
