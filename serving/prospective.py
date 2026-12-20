"""Private broker-free inference over a sealed Sentinel-owned operational input."""
from datetime import datetime, timezone
from hashlib import sha256
import json
import math
from types import SimpleNamespace

import numpy as np

from constituent.law import forecast
from indexlab.data import COLUMNS, MARKET, ORIGINAL, Q
from indexlab.models import Engine
from indexlab.pipeline import explain
from indexrepair.data import CFG, TARGETS, require, roster
from research.clock import M, S, digest

VERSION = "SNT11AR-SYNTHETIC-1"
LIMIT = 4 << 20


def inference(worker, message, started):
    from serving.worker import live
    request = {k: v for k, v in message.items() if k != "cutBody"}
    require(set(request) == {"protocol", "model", "cut", "horizon"} and request["protocol"] == VERSION
            and request["model"] == worker.model["id"] and request["horizon"] in TARGETS and live(worker.model),
            "PRIVATE_OPERATIONAL_BINDING")
    raw = message["cutBody"].encode("utf-8")
    require(len(raw) <= LIMIT and sha256(raw).hexdigest() == request["cut"], "OPERATIONAL_CHECKSUM")
    cut = json.loads(raw)
    expiry = datetime.fromisoformat(cut["expires"])
    require(cut["version"] == VERSION and cut["model"] == request["model"]
            and cut["trainingEdition"] == worker.model["reference"]
            and cut["featureSchema"] == digest([list(COLUMNS), list(MARKET)])
            and cut["divisor"] == CFG["divisor"]
            and datetime.now(timezone.utc) < expiry, "OPERATIONAL_REGISTRATION")
    t, sid = cut["decision"], cut["session"]
    elapsed, leftover = divmod(t-sid, M)
    require(leftover == 0 and 32 <= elapsed <= 88 and cut["sessionEnd"] == sid+160*M
            and cut["assembled"] >= t and cut["index"]["listing"] == "NIFTY_50", "OPERATIONAL_SESSION")
    h = request["horizon"]
    end = t+TARGETS[h]*M if TARGETS[h] else cut["sessionEnd"]
    now = math.floor(datetime.now(timezone.utc).timestamp()*S)
    require(t <= cut["assembled"] <= now < end <= cut["sessionEnd"], "TARGET_BOUNDARY")
    members = roster(sid)
    rows = []
    for i, (record, member) in enumerate(zip(cut["rows"], members[:-1], strict=True)):
        p, features = record["proof"], record["x"]
        require((p["listing"],p["issuer"],p["security"],p["company"],p["isin"],p["sector"],p["basis"])
                == (member.listing,member.issuer,member.security,member.company,member.isin,member.sector,member.basis)
                and float(p["originalWeight"]) == ORIGINAL[i] and float(p["shares"]) == Q[i],
                "OPERATIONAL_ROSTER")
        checked_features(features, COLUMNS, elapsed)
        checked_anchor(p["anchor"], p["revision"], p, t)
        require(p["featureWindow"] == t-M and p["featurePublished"] == cut["assembled"]
                and p["missing"] == [k for k in COLUMNS if k not in features], "OPERATIONAL_FEATURE_PROOF")
        rows.append(dict(listing=member.listing, price=p["anchor"], revision=p["revision"],
                         missing=p["reason"], x=features))
    matrix = np.array([[r["x"].get(k) for k in COLUMNS] for r in rows],float)
    price_cash = np.array([r["price"] for r in rows],float)
    available = (np.isfinite(price_cash) & np.isfinite(matrix[:, :len(MARKET)]).all(1))[None,:]
    # Engine uses the frozen pooled estimator's entity indices, feature matrix and admitted rows.
    panel = SimpleNamespace(rows=rows, x=matrix, price=price_cash, entity=np.arange(50),
                            eligible=np.flatnonzero(available[0]))
    require(all(bool(ok) == (record["proof"]["reason"] is None)
                for ok,record in zip(available[0], cut["rows"], strict=True)), "OPERATIONAL_MISSINGNESS")
    ix = cut["index"]
    checked_features(ix["x"], MARKET, elapsed)
    checked_anchor(ix["anchor"], ix["revision"], ix["observation"], t)
    x = np.array([[ix["x"].get(k) for k in MARKET]], float)
    price = np.array([ix["anchor"]], float)
    direct = np.isfinite(price) & np.isfinite(x).all(1)
    # Index observations remain independent of the constituent basket reconstruction.
    batch = SimpleNamespace(panel=panel, available=available, price=price, x=x, direct=direct,
                            full=direct & available.all(1), exposure=panel.price[None,:]*Q/cut["divisor"],
                            cuts=[dict(session=sid, decision=t, rows=rows, boundary=None,
                                       index=dict(price=ix["anchor"], revision=ix["revision"]),
                                       observedPoints=[r["proof"]["observed5m"] for r in cut["rows"]])])
    engine = Engine(h, worker.fits[h], batch)
    result = explain(engine, 0, *engine.laws(0), worker.choices[h])
    issued = result["selected"] in result["estimates"]
    result.update(profile="MARKET_ONLY", qualification="PRIVATE_SYNTHETIC", instrument=ix["listing"],
                  edition=cut["edition"], weightEdition=cut["edition"], unit="INDEX_POINTS", settlement=end+120*S,
                  indexStatus="ISSUED" if issued else "WITHHELD", indexReason=None if issued else result["status"],
                  sourceDisposition="SYNTHETIC_PROSPECTIVE", inputs=request["cut"], sourceCut=request["cut"],
                  sourceSchema=VERSION, sourceGrant=cut["grant"], referenceDigest=cut["referenceDigest"],
                  featureSchema=cut["featureSchema"], syntheticReplayClock=None, indexObservation=ix["observation"])
    for i, (company, record, member) in enumerate(zip(result["companies"], cut["rows"], members[:-1], strict=True)):
        distribution = None
        p = record["proof"]
        if p["reason"] is None:
            values = forecast([engine.loc[i]], [engine.scale[i]], engine.atoms[:,i], [company["anchor"]], [member.tick])
            distribution = {k: v[0].tolist() for k,v in values.items()}
        company.update({k:v for k,v in p.items() if k != "shares"}, unit="INR_PER_SHARE", distribution=distribution)
    require(datetime.now(timezone.utc) < expiry and live(worker.model), "OPERATIONAL_EXPIRY")
    import time
    return dict(binding=request, result=result, inferenceNanos=time.perf_counter_ns()-started)


def checked_features(features, columns, elapsed):
    require(set(features) <= set(columns) and features["elapsed"] == elapsed and features["remaining"] == 160-elapsed
            and all(type(value) in (int,float) and math.isfinite(value) for value in features.values()),
            "OPERATIONAL_FEATURE_SCHEMA")


def checked_anchor(price, revision, event, deadline):
    if price is None:
        require(revision is None, "ABSENT_ANCHOR_REVISION")
        return
    require(type(price) in (int,float) and math.isfinite(price) and price > 0 and revision
            and event["source"] == deadline-2*S and event["exchange"] == event["source"]
            and event["source"] <= event["received"] <= event.get("durableKnowledge", event.get("known"))
            <= event["published"] < deadline < event.get("sourceExpiry", event.get("expires")), "OPERATIONAL_ANCHOR_CLOCK")
