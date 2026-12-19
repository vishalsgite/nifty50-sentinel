"""Separate predictor and evaluation objects. No routing or source keys in the model matrix."""
from dataclasses import dataclass
import numpy as np
from ..clock import INDEX, M, HORIZONS
from ..folds import Plan, assign, schedule
from .corpus import MARKET, members, utc
from .metrics import CLASSES

FIRST = utc("2026-12-01T03:45:00Z")
SESSIONS = tuple(FIRST+i*1440*M for i in range(36))
ROSTER = members(FIRST, FIRST+160*M)
LISTINGS = tuple(x.listing for x in ROSTER)
SECTORS = sorted(set(x.sector for x in ROSTER[:-1]))
GROUPS = {
    "G1": (),
    "G2": tuple("company/"+k for k in LISTINGS[:-1]),
    "G3": ("breadth",)+tuple("points/"+k for k in LISTINGS[:-1]),
    "G4": tuple("sector/"+s+"/"+k for s in SECTORS for k in ("return", "breadth", "dispersion")),
    "G5": ("hhi", "correlation", "variance"),
    "G6": tuple("rsi/"+k for k in LISTINGS[:-1])
}
# Rights and exact lineage are unavailable for these two hypothetical extensions in PATH-1.
OPTIONAL = {"G7": ("financial.basic_eps", "financial.current_ratio", "financial.net_margin",
                   "financial.earnings_surprise", "financial.earnings_yield"),
            "G8": ("gmie.company", "gmie.sector")}


def columns(entity, group):
    if group in OPTIONAL:
        raise PermissionError("NO_MATCHED_ENRICHMENT_EDITION")
    if entity not in LISTINGS:
        raise ValueError("UNKNOWN_ENTITY")
    if entity == INDEX:
        return MARKET+GROUPS[group]
    if group != "own":
        raise ValueError("SELF_REFERENCE")
    return MARKET+("ownRsi", "indexLag")


@dataclass(frozen=True)
class Frame:
    x: np.ndarray
    columns: tuple
    price: np.ndarray
    t: np.ndarray
    session: np.ndarray
    unit: str

    def subset(self, ids):
        return Frame(self.x[ids], self.columns, self.price[ids], self.t[ids], self.session[ids], self.unit)


@dataclass(frozen=True)
class Truth:
    y: np.ndarray
    actual: np.ndarray


def fold(rolling):
    return list(schedule(SESSIONS, Plan(10, 5, 4, 8, 1, rolling)))[-1]


def arrays(rows, entity, horizon, group):
    names = columns(entity, group)
    records, x, y, actual, price = [], [], [], [], []
    for row in rows:
        key, t = row["session"], row["decision"]
        if (key not in SESSIONS or t-key not in range(32*M, 89*M, 8*M) or
                row["windowEnd"] != t-M or row["published"] < row["windowEnd"]):
            raise ValueError("SESSION_OR_WINDOW")
        past = row["features"][entity]
        if past.keys()-set(MARKET):
            raise ValueError("UNEXPECTED_PREDICTOR")
        context = row["context"] if row["published"] < t else {}
        values = dict(past)
        if entity == INDEX:
            values.update({k: context[k] for k in GROUPS[group] if k in context})
        else:
            values.update(ownRsi=context.get("rsi/"+entity), indexLag=row["features"][INDEX].get("lag1"))
        x.append([values.get(k) for k in names])
        anchor = row["anchors"][entity]
        price.append(float(anchor) if anchor is not None else np.nan)
        if "outcomes" not in row:
            records.append(dict(decision=t, session=key))
            continue
        label = row["outcomes"][entity][horizon]
        n = HORIZONS[horizon]
        u = t+n*M if n else key+160*M
        if label["end"] != u or label["maturity"] < u+2*M:
            raise ValueError("ENDPOINT_MISMATCH")
        valid = label["status"] == "MATURE"
        if valid and (anchor is None or float(label["price"]) != float(anchor)):
            raise ValueError("ANCHOR_CHANGED")
        y.append(float(label["value"]) if valid else np.nan)
        actual.append(CLASSES.index(label["direction"]) if valid else -1)
        disposition = label["status"] if "lag1" in past or not valid else "INSUFFICIENT_HISTORY"
        records.append(dict(key=t, session=key, decision=t, end=u, maturity=label["maturity"],
                            status=disposition, known=max(t-1000000, row["published"] if context else 0)))
    frame = Frame(np.array(x, dtype=float), names, np.array(price), np.array([r["decision"] for r in records]),
                  np.array([r["session"] for r in records]), "points" if entity == INDEX else "INR/share")
    return frame, Truth(np.array(y), np.array(actual)), records


def roles(records, rolling):
    mapping, freezes = fold(rolling)
    assignments = assign(records, mapping, freezes)
    return {k: np.array([i for i, r in enumerate(records) if assignments[r["key"]] == (k, "MATURE")], dtype=int)
            for k in ("TRAIN", "VALIDATE", "CALIBRATE", "FINAL")}
