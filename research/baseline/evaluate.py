"""Open evaluation labels only after the immutable forecast manifest has been supplied."""
from collections import Counter
import json
import sys

import numpy as np
from ..clock import digest, INDEX, HORIZONS
from ..store import read
from .artifacts import restore
from .corpus import ASOF, RIGHTS, HOME, load
from .forecast import pinned
from .frames import LISTINGS, GROUPS, ROSTER
from .metrics import CLASSES, score, paired, skill
from .models import REFERENCES


def compare(cells, variant):
    # Compound keys preserve the exact company, decision and horizon for every matched pair.
    keys, matrix, statuses = [], [], Counter()
    for entity, h, record, forecasts, rows in cells:
        name = record.get(variant, variant)
        f = forecasts[name]
        if len(f["status"]) != len(rows):
            raise ValueError("MISSING_DISPOSITION")
        statuses.update(f["status"])
        eligible = [i for i, v in enumerate(f["status"]) if v in ("ELIGIBLE", "FREQUENCY_FALLBACK")]
        if f["ids"] != eligible:
            raise ValueError("FORECAST_COVERAGE")
        for j, i in enumerate(eligible):
            row = rows[i]
            y = row["outcomes"][entity][h]
            if y["status"] != "MATURE" or y["maturity"] >= ASOF or f["price"][j] != float(y["price"]):
                raise ValueError("UNPAIRED_OUTCOME")
            keys.append((entity, row["decision"], h, row["session"]))
            matrix.append([float(y["value"]), CLASSES.index(y["direction"]), f["price"][j],
                           f["pointReturn"][j], *f["probabilities"][j], *f["quantiles"][j]])
    if len(set(keys)) != len(keys) or not keys:
        raise ValueError("UNRECONCILED")
    data = np.array(matrix)
    report, losses = score(data[:, 0], data[:, 1].astype(int), data[:, 2], data[:, 3],
                           data[:, 4:7], data[:, 7:], sum(statuses.values()))
    report["dispositions"] = dict(statuses)
    containment = np.column_stack([(data[:, 7+j] <= data[:, 0]) & (data[:, 0] <= data[:, 11-j])
                                   for j in (1, 0)])
    return report, keys, losses, containment


def summary(cells, index):
    primary, keys, losses, containment = compare(cells, "candidate")
    reference, paired_keys, control, _ = compare(cells, "benchmark")
    if keys != paired_keys:
        raise ValueError("BENCHMARK_KEY_MISMATCH")
    sessions = [k[-1] for k in keys]
    stats = dict(candidate=primary, reference=reference, keys=digest(keys),
                 brierSkill=skill(primary["brier"], reference["brier"]),
                 uncertainty=paired(sessions, losses, control, coverage=containment), variants={},
                 selected=dict(Counter(r["candidate"] for _, _, r, _, _ in cells)),
                 benchmark=dict(Counter(r["benchmark"] for _, _, r, _, _ in cells)))
    for variant in list(REFERENCES)+(list(GROUPS) if index else ["own"]):
        result, candidate_keys, _, _ = compare(cells, variant)
        if keys != candidate_keys:
            raise ValueError("ABLATION_KEY_MISMATCH")
        stats["variants"][variant] = {k: result[k] for k in ("mae", "rmse", "brier", "accuracy", "wis", "scored")}
    if index:
        variants = stats["variants"]
        # Report the complete, punctual context slice separately on exactly matched keys.
        rows = cells[0][-1]
        complete = {row["decision"] for row in rows if row["status"] == "AVAILABLE"}
        indices = [i for i, key in enumerate(keys) if key[1] in complete]
        stats["completePaired"] = len(indices)
        for group in GROUPS:
            _, check, observed, _ = compare(cells, group)
            if check != keys:
                raise ValueError("NOT_PAIRED")
            variants[group]["completeBrier"] = float(observed[indices, 0].mean()) if indices else None
            variants[group]["skillVsIndexOnly"] = skill(variants[group]["brier"], variants["G1"]["brier"])
    return stats


def evaluate(pin):
    name, dataset = pin["scenario"], pin["dataset"]
    frozen = restore(pin["model"], name, dataset, RIGHTS, ASOF)
    artifact = read(HOME/"predictions.sqlite", pin["forecast"], "blind", RIGHTS, ASOF)
    if artifact["binding"] != {k: v for k, v in pin.items() if k != "forecast"}:
        raise ValueError("FORECAST_BINDING")
    final, rows = load(name, dataset, "final", labels=True)
    if final != artifact["final"] or artifact["decisions"] != [r["decision"] for r in rows]:
        raise ValueError("EVALUATION_SERIES")
    results = {}
    for h in HORIZONS:
        cells = [(e, h, frozen["models"][e][h], artifact["forecasts"][e][h], rows) for e in LISTINGS]
        results[h] = dict(index=summary(cells[-1:], True), company=summary(cells[:-1], False))
        results[h]["sector"] = {}
        for sector in sorted({r.sector for r in ROSTER[:-1]}):
            population = [cell for cell, member in zip(cells, ROSTER) if member.sector == sector]
            candidate, keys, _, _ = compare(population, "candidate")
            reference, other, _, _ = compare(population, "benchmark")
            if keys != other:
                raise ValueError("SECTOR_KEY_MISMATCH")
            results[h]["sector"][sector] = dict(scored=len(keys), expected=candidate["expected"],
                 mae=candidate["mae"], brier=candidate["brier"], skill=skill(candidate["brier"], reference["brier"]))
        # Retain detailed scores privately. Publish aggregate company populations only.
        for entity, single in [(c[0], c) for c in cells[:-1]]:
            individual, _, _, _ = compare([single], "candidate")
            control, _, _, _ = compare([single], "benchmark")
            results[h].setdefault("private", {})[entity] = dict(candidate=individual, reference=control)
    (HOME/(pin["forecast"]+"-detail.json")).write_text(json.dumps(results, allow_nan=False), encoding="utf8")
    for record in results.values():
        record.pop("private")
    return results


if __name__ == "__main__":
    doc = pinned(sys.argv[1])
    if pinned(doc["registration"]) != [{k: v for k, v in item.items() if k != "forecast"} for item in doc["outputs"]]:
        raise ValueError("NOT_REGISTERED")
    for item in doc["outputs"]:
        report = evaluate(item)
        (HOME/(item["scenario"]+"-metrics.json")).write_bytes(
            (json.dumps(report, sort_keys=True, allow_nan=False, indent=2)+"\n").encode())
        print(item["scenario"], {k: v["index"]["brierSkill"] for k, v in report.items()})
