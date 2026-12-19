"""Local SQLite logical artifacts. Commit a sealed dataset and all its exports atomically."""
from contextlib import contextmanager, closing
from hashlib import sha256
import json
import sqlite3
from .clock import encode, digest


@contextmanager
def database(path):
    with closing(sqlite3.connect(path)) as db:
        db.execute("PRAGMA secure_delete=ON")
        db.execute("PRAGMA synchronous=FULL")
        db.execute("CREATE TABLE IF NOT EXISTS artifact(id TEXT PRIMARY KEY, grant_id TEXT, expiry INTEGER, header BLOB)")
        db.execute("CREATE TABLE IF NOT EXISTS payload(id TEXT, section TEXT, body BLOB, PRIMARY KEY(id,section))")
        with db:
            yield db


def seal(path, header, sections, rights, now, interrupt=False):
    rights.require(now)
    if header["expires"] > rights.expires or now >= header["expires"] or header["grant"] != digest(rights):
        raise PermissionError("RETENTION")
    blobs = {k: encode(v) for k, v in sections.items()}
    manifest = header | {"checksums": {k: sha256(v).hexdigest() for k, v in blobs.items()}}
    identity = digest(manifest)
    with database(path) as db:
        prior = db.execute("SELECT header FROM artifact WHERE id=?", (identity,)).fetchone()
        if prior:
            if prior[0] != encode(manifest) or dict(db.execute("SELECT section,body FROM payload WHERE id=?", (identity,))) != blobs:
                raise ValueError("ARTIFACT_CONFLICT")
        else:
            for k, v in blobs.items():
                db.execute("INSERT INTO payload VALUES(?,?,?)", (identity, k, v))
                if interrupt:
                    raise InterruptedError("before publication")
            db.execute("INSERT INTO artifact VALUES(?,?,?,?)", (identity, rights.grant, header["expires"], encode(manifest)))
    return identity


def read(path, identity, section, rights, now):
    rights.require(now)
    with database(path) as db:
        raw, blob = db.execute("SELECT header,body FROM artifact JOIN payload USING(id) WHERE id=? AND section=?",
                               (identity, section)).fetchone() or (None, None)
        if not raw or sha256(raw).hexdigest() != identity:
            raise ValueError("MISSING_OR_INVALID_MANIFEST")
        manifest = json.loads(raw)
        if now >= manifest["expires"] or manifest["grant"] != digest(rights):
            raise PermissionError("NO_CURRENT_RIGHTS")
        if sha256(blob).hexdigest() != manifest["checksums"][section]:
            raise ValueError("INVALID_SECTION")
        return json.loads(blob)


def invalidate(path, rights, now):
    """Remove only this store's affected derived artifacts when a grant expires or is revoked."""
    with database(path) as db:
        ids = list(db.execute("SELECT id FROM artifact WHERE grant_id=? AND (expiry<=? OR ?)",
                              (rights.grant, now, rights.revoked or now >= rights.expires)))
        for table in ("payload", "artifact"):
            db.executemany("DELETE FROM "+table+" WHERE id=?", ids)
        return len(ids)
