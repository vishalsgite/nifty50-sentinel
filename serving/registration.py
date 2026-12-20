"""Restore the historical fingerprint over its original sources alongside additive serving code."""
from hashlib import sha256
from pathlib import Path

from constituent.registry import environment as cash_environment
from indexlab.pipeline import environment as index_environment
from indexrepair.pipeline import environment as repair_environment
from indexrepair.data import RIGHTS, NOW, TARGETS, database, require
from research.clock import digest
from research.store import read


def application_fingerprint():
    python = sorted(Path("research").rglob("*.py"))
    java = sorted(source for source in Path("src").rglob("*.java") if source.parent.name!="forecast")
    return digest({source.as_posix():sha256(source.read_bytes().replace(b"\r\n",b"\n")).hexdigest()
                          for source in python+java})


def environment():
    cash = cash_environment() | dict(application=application_fingerprint())
    index = index_environment() | dict(parent=digest(cash))
    return repair_environment() | dict(parent=digest(index))


def restore(record):
    def section(key):
        return read(database(record["name"]),record["model"],key,RIGHTS,NOW)
    require(section("binding")=={k:record[k] for k in ("dataset","name")}
            and section("environment")==environment(),"REGISTRATION_MISMATCH")
    fits, choices=section("fits"),section("selection")
    require(set(fits)==set(choices)==set(TARGETS),"MODEL_TARGETS")
    return fits, choices
