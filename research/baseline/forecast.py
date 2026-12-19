"""Materialize final forecasts from a trusted frozen pairing. This module reads no outcomes."""
from hashlib import sha256
import json
import re
import sys

import numpy as np
from ..clock import digest, HORIZONS
from ..store import seal, read
from .artifacts import restore, save
from .corpus import HOME, load, RIGHTS, ASOF, SCHEMA
from .frames import arrays, SESSIONS
from .metrics import CLASSES, LEVELS
from .models import predict


def pinned(key):
    if not re.fullmatch("[0-9a-f]{64}", key):
        raise ValueError("UNTRUSTED_PIN")
    data = (HOME/(key+".json")).read_bytes()
    if sha256(data).hexdigest() != key:
        raise ValueError("UNTRUSTED_PIN")
    return json.loads(data)


def output(model, frame):
    if np.isinf(frame.price).any() or np.any(frame.price <= 0):
        raise ValueError("INVALID_PRICE")
    anchored = np.isfinite(frame.price)
    lagged = np.isfinite(frame.x[:, :8]).all(axis=1)
    ids = np.flatnonzero(anchored & lagged)
    status = np.where(~anchored, "NO_ANCHOR", np.where(~lagged, "INSUFFICIENT_HISTORY", "ELIGIBLE")).astype(object)
    if not len(ids):
        return dict(status=status.tolist(), ids=[])
    subset = frame.subset(ids)
    point, p, q, fallback = predict(model, subset)
    price = subset.price
    movement = point*price
    price_q = price[:, None]*(1+q)
    status[ids[fallback]] = "FREQUENCY_FALLBACK"
    sorted_p = np.sort(p, axis=1)
    signal = np.where((sorted_p[:, -1] >= .45) & (sorted_p[:, -1]-sorted_p[:, -2] >= .05),
                      np.array(CLASSES)[np.argmax(p, axis=1)], "ABSTAIN")
    return dict(status=status.tolist(), ids=ids.tolist(), unit=subset.unit, price=price.tolist(),
                pointReturn=point.tolist(), movement=movement.tolist(), pointPrice=(price+movement).tolist(),
                estimator=model["kind"], expectedReturn=point.tolist() if model["kind"] not in ("median", "conditional") else None,
                expectedMovement=movement.tolist() if model["kind"] not in ("median", "conditional") else None,
                expectedPrice=(price+movement).tolist() if model["kind"] not in ("median", "conditional") else None,
                probabilities=p.tolist(), signal=signal.tolist(), quantiles=q.tolist(), priceQuantiles=price_q.tolist(),
                width80=(price_q[:, 3]-price_q[:, 1]).tolist(), width90=(price_q[:, 4]-price_q[:, 0]).tolist())


def generate(pin, rights=RIGHTS, now=ASOF):
    name, dataset = pin["scenario"], pin["dataset"]
    doc = restore(pin["model"], name, dataset, rights, now)
    final, rows = load(name, dataset, "final", rights, now)
    if sorted({r["session"] for r in rows}) != list(SESSIONS[-8:]) or any("outcomes" in r for r in rows):
        raise ValueError("NOT_BLIND_FINAL")
    results = {}
    for entity, targets in doc["models"].items():
        results[entity] = {}
        for h, record in targets.items():
            variants = {}
            cache = {}
            for k, model in record["variants"].items():
                group = model["group"]
                if group not in cache:
                    cache[group] = arrays(rows, entity, h, group)[0]
                variants[k] = output(model, cache[group])
            results[entity][h] = variants
    header = dict(expires=rights.expires, grant=digest(rights), schema=SCHEMA, binding=pin,
                  final=final, classOrder=list(CLASSES), quantiles=LEVELS.tolist(),
                  targets=HORIZONS, qualification="INVENTED_ONLY")
    body = dict(binding=pin, final=final, decisions=[r["decision"] for r in rows], forecasts=results)
    identity = seal(HOME/"predictions.sqlite", header, {"blind": body}, rights, now)
    verified = read(HOME/"predictions.sqlite", identity, "blind", rights, now)
    if digest(verified) != digest(body):
        raise ValueError("REPLAY_CONFLICT")
    return pin | dict(forecast=identity)


if __name__ == "__main__":
    registration = sys.argv[1]
    print(save({"registration": registration, "outputs": [generate(p) for p in pinned(registration)]}))
