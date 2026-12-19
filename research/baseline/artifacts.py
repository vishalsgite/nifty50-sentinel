"""Local, content-addressed synthetic registrations. Require an independently trusted digest on read."""
from hashlib import sha256
from pathlib import Path
import json
import platform
import re
import numpy as np
from ..clock import digest, encode, INDEX, HORIZONS
from ..store import database as connect, read
from .corpus import SCHEMA, SEEDS, HOME, REFERENCE_ID, database
from .frames import LISTINGS, GROUPS, columns
from .models import RIDGE, LOGIT, TEMPERATURES, REFERENCES


def code():
    paths = sorted(Path("research").rglob("*.py"))+sorted(Path("src").rglob("*.java"))
    return digest({p.as_posix(): sha256(p.read_bytes().replace(b"\r\n", b"\n")).hexdigest() for p in paths})


def validate_source(name, dataset, rights, now):
    rights.require(now)
    path = database(name)
    if not path.is_file():
        raise ValueError("NO_SOURCE")
    with connect(path) as db:
        record = db.execute("SELECT header FROM artifact WHERE id=?", (dataset,)).fetchone()
    if record is None or sha256(record[0]).hexdigest() != dataset:
        raise ValueError("UNTRUSTED_DATASET")
    header = json.loads(record[0])
    if header["schema"] != SCHEMA or header["cohort"] != name or header["seed"] != SEEDS[name]:
        raise ValueError("INCOMPATIBLE_DATASET")
    return digest(read(path, dataset, "development", rights, now))


def environment():
    return dict(application="4b33fa3e9596c0e630ca4aa881c35cbb4368a353", python=platform.python_version(), numpy=np.__version__, code=code(), reference=REFERENCE_ID,
                schema=SCHEMA, syntheticOnly=True, profile="MARKET_ONLY", version="SNT08B-1",
                parameters=dict(ridge=RIDGE, logistic=LOGIT, temperatures=list(TEMPERATURES), iterations=100,
                                smoothing=1, minimumBucket=4, lagCount=5, alpha=.4, bootstrapSeed=808),
                rules="development Brier, calibration temperature and location-residual quantiles, 0.45/0.05")


def save(document):
    data = encode(document)
    key = sha256(data).hexdigest()
    path = HOME/(key+".json")
    if path.exists():
        if path.read_bytes() != data:
            raise ValueError("CORRUPT_ARTIFACT")
    else:
        tmp = HOME/(key+".part")
        tmp.write_bytes(data)
        tmp.replace(path)
    return key


def restore(key, name, dataset, rights, now):
    source = validate_source(name, dataset, rights, now)
    if not re.fullmatch("[0-9a-f]{64}", key):
        raise ValueError("BAD_PIN")
    path = HOME/(key+".json")
    if path.stat().st_size > 100_000_000:
        raise ValueError("ARTIFACT_LIMIT")
    raw = path.read_bytes()
    if sha256(raw).hexdigest() != key:
        raise ValueError("DIGEST")
    doc = json.loads(raw)
    if (doc["environment"] != environment() or doc["rights"] != digest(rights) or doc["expires"] <= now
            or doc["seed"] != SEEDS[name] or doc["development"] != source or doc["scenario"] != name):
        raise ValueError("INCOMPATIBLE_ARTIFACT")
    if set(doc["models"]) != set(LISTINGS):
        raise ValueError("ENTITY_SET")
    for entity, horizons in doc["models"].items():
        if set(horizons) != set(HORIZONS):
            raise ValueError("HORIZON_SET")
        for h, record in horizons.items():
            if record["entity"] != entity or record["horizon"] != h:
                raise ValueError("WRONG_TARGET")
            expected = set(REFERENCES) | (set(GROUPS) if entity == INDEX else {"own"})
            if set(record["variants"]) != expected or {record["candidate"], record["benchmark"]}-expected:
                raise ValueError("WRONG_VARIANT")
            for key, model in record["variants"].items():
                expected_group = ("G1" if entity == INDEX else "own") if key in REFERENCES else key
                if (model["group"] != expected_group or model["kind"] != (key if key in REFERENCES else "ridge_logit")
                        or model["temperature"] not in TEMPERATURES or len(model["offsets"]) != 5
                        or not np.isfinite(model["offsets"]).all() or np.any(np.diff(model["offsets"]) < 0)):
                    raise ValueError("INVALID_MODEL")
                if (model["unit"] != ("points" if entity == INDEX else "INR/share")
                        or model["columns"] != list(columns(entity, model["group"]))):
                    raise ValueError("WRONG_SCHEMA")
    return doc
