"""Chronological assignment. Training-only transforms cannot see audit or label columns."""
from dataclasses import dataclass
from decimal import Decimal as D
from .clock import digest


@dataclass(frozen=True)
class Plan:
    train: int = 4
    validation: int = 2
    calibration: int = 1
    evaluation: int = 2
    embargo: int = 1
    rolling: bool = False


def schedule(sessions, plan):
    sessions = sorted(sessions)
    n, v, c, e, gap = plan.train, plan.validation, plan.calibration, plan.evaluation, plan.embargo
    if min(n, v, c, e, gap) < 1 or len(set(sessions)) != len(sessions):
        raise ValueError("INVALID_SPLIT")
    final = len(sessions)-e
    last = final-3*gap-c-v
    if last < n:
        raise ValueError("INSUFFICIENT_SESSIONS")
    for freeze in range(n, last+1):
        start = freeze+gap
        cal = start+v+gap
        mapping = dict.fromkeys(sessions, "EXCLUDED")
        for role, lo, hi in (("TRAIN", freeze-n if plan.rolling else 0, freeze),
                             ("VALIDATE", start, start+v), ("CALIBRATE", cal, cal+c),
                             ("FINAL" if freeze == last else "LOCKED", final, len(sessions))):
            mapping.update(dict.fromkeys(sessions[lo:hi], role))
            if role in ("TRAIN", "VALIDATE", "CALIBRATE"):
                mapping.update(dict.fromkeys(sessions[hi:hi+gap], "EMBARGO"))
        yield mapping, {"TRAIN": sessions[start], "VALIDATE": sessions[cal], "CALIBRATE": sessions[final]}


def assign(records, mapping, freezes):
    output, decisions = {}, {}
    for row in records:
        sid, key, t = row["session"], row["key"], row["decision"]
        if t < sid or decisions.setdefault(t, sid) != sid or key in output:
            raise ValueError("CONFLICTING_DECISION_GROUP")
        role = mapping[sid]
        reason = row["status"]
        if role in freezes:
            if row["end"] >= freezes[role]:
                reason = "PURGED_OVERLAP"
            elif row["maturity"] >= freezes[role]:
                reason = "UNMATURED_AT_FREEZE"
        if row["known"] >= t:
            reason = "LOOKAHEAD"
        output[key] = (role, reason)
    return output


def fit(features, assignments, columns):
    keys = sorted(k for k in features if assignments[k] == ("TRAIN", "MATURE"))
    if not keys or any(features[k].keys()-set(columns) for k in keys):
        raise ValueError("INVALID_TRAINING_POPULATION")
    stats = {}
    for col in columns:
        values = sorted(D(features[k][col]) for k in keys if col in features[k])
        if not values:
            continue
        lo, high = values[len(values)//100], values[-1-len(values)//100]
        clipped = [min(high, max(lo, v)) for v in values]
        mean = sum(clipped)/len(clipped)
        sd = (sum((v-mean)**2 for v in clipped)/len(clipped)).sqrt()
        if sd:
            stats[col] = dict(n=len(values), low=lo, high=high, mean=mean, sd=sd)
    return dict(training=digest(keys), inputs=digest([features[k] for k in keys]), count=len(keys), stats=stats)


def transform(values, artifact):
    result = {}
    for k, spec in artifact["stats"].items():
        value = D(values.get(k, spec["mean"]))
        result[k] = (min(spec["high"], max(spec["low"], value))-spec["mean"])/spec["sd"]
        result[k+".missing"] = k not in values
    return result
