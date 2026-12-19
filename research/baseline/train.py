"""Development only. The final set is outside this module's read boundary."""
import json
from concurrent.futures import ProcessPoolExecutor
import numpy as np
from ..clock import INDEX, HORIZONS, digest
from .corpus import load, RIGHTS, ASOF, HOME, SEEDS
from .frames import arrays, roles, fold, GROUPS, LISTINGS, SESSIONS, OPTIONAL
from .models import fit, calibrate, raw, REFERENCES
from .artifacts import environment, save, restore, validate_source


def register(rows, entity, h):
    development = [r for r in rows if r["session"] in SESSIONS[:-8]]
    if len(development) != 224 or len({r["decision"] for r in development}) != 224:
        raise ValueError("DEVELOPMENT_GROUP")
    groups = list(GROUPS) if entity == INDEX else ["own"]
    variants = {}
    for group in groups:
        frame, truth, records = arrays(development, entity, h, group)
        indices = [roles(records, strategy) for strategy in (False, True)]
        for family in (REFERENCES+("ridge_logit",) if group == groups[0] else ("ridge_logit",)):
            options = []
            for rolling, ids in enumerate(indices):
                model = fit(family, frame, truth, ids["TRAIN"])
                valid = ids["VALIDATE"]
                p = raw(model, frame.subset(valid))[1]
                brier = np.mean(np.sum((p-np.eye(3)[truth.actual[valid]])**2, axis=1))
                model.update(validationBrier=float(brier), group=group, rolling=bool(rolling),
                             trainingKeys=digest(frame.t[ids["TRAIN"]].tolist()),
                             groups={k: len(v) for k, v in ids.items()}, freeze=fold(bool(rolling))[1]["TRAIN"])
                options.append(model)
            chosen = min(options, key=lambda v: v["validationBrier"])
            chosen["strategyBrier"] = [v["validationBrier"] for v in options]
            variants[group if family == "ridge_logit" else family] = calibrate(
                chosen, frame, truth, indices[int(chosen["rolling"])]["CALIBRATE"])
    def best(options):
        return min(options, key=lambda k: (variants[k]["validationBrier"], k))
    return dict(entity=entity, horizon=h, variants=variants,
                benchmark=best(list(REFERENCES)+(["G1"] if entity == INDEX else [])),
                candidate=best(groups[1:] if entity == INDEX else groups))


def train(spec):
    name, dataset = spec["scenario"], spec["dataset"]
    expected = validate_source(name, dataset, RIGHTS, ASOF)
    development, rows = load(name, dataset, "development", labels=True)
    if development != expected or development != spec["development"]:
        raise ValueError("DATASET_BINDING")
    models = {entity: {h: register(rows, entity, h) for h in HORIZONS} for entity in LISTINGS}
    doc = dict(environment=environment(), scenario=name, seed=SEEDS[name], development=development,
               rights=digest(RIGHTS), expires=RIGHTS.expires, models=models,
               optional={k: dict(columns=v, status="NO_MATCHED_ENRICHMENT_EDITION") for k, v in OPTIONAL.items()},
               partitions=[fold(rolling) for rolling in (False, True)])
    key = save(doc)
    restore(key, name, dataset, RIGHTS, ASOF)
    # Freeze a separate pairing receipt. Final bytes cannot enter the learned registration.
    return dict(scenario=name, model=key, dataset=dataset, development=development)


if __name__ == "__main__":
    with ProcessPoolExecutor(max_workers=3) as pool:
        pins = list(pool.map(train, json.loads((HOME/"corpus.json").read_bytes())))
    key = save(pins)
    print(key)
