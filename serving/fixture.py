"""Owner-local installation builder. Exports frozen research fits and label-free invented cuts."""
import argparse
from datetime import datetime, timedelta, timezone
from hashlib import sha256
import json
import os
import subprocess
import xml.etree.ElementTree as ET
from pathlib import Path

from unittest.mock import patch

from indexrepair import data as source_data
from indexrepair.admission import validate_lineage
from indexrepair.data import CFG, NOW, RIGHTS, Context, features, roster, evidence, block
from research.clock import S
from indexrepair.pipeline import opened
from .registration import environment, restore
from .input_proof import proof
from research.clock import digest, encode


def generate(root, seed):
    # Preserve the original Java indicator and basket implementations. Compile one fixture session.
    source = Path("indexlab/IndexPanel.java").read_text()
    old = json.loads(Path("indexlab/protocol.json").read_bytes())
    source = source.replace(old["schema"], CFG["schema"])
    source = source.replace('new Scenario("null",932213,0),new Scenario("exact",932201,.48),\n                new Scenario("tracking",932209,-.48)', f'new Scenario("exact",{seed},.48)')
    source = source.replace('Path.of("var/09b/"+scenario.name()+(args.length==1?"-mutated":"")+".jsonl")',
                            'Path.of(args[0])')
    source = source.replace("int day=0;day<(args.length==1?1:SESSIONS)", "int day=92;day<93")
    source = source.replace("LENGTH+1", "41").replace("t<=LENGTH", "t<=40").replace("minute<=88", "minute<=40")
    # Give the corrected feature builder its expected decision grid. Later measurements are never read.
    source = source.replace('if(args.length==1 && args[0].equals("mutate") && day==0)\n                        pennies[33][0]+=7900;', '')
    java = root / "IndexPanel.java"
    java.write_text(source, encoding="utf-8")
    test = next(Path("target/surefire-reports").glob("TEST-*.xml"))
    cp = ET.parse(test).find(".//property[@name='java.class.path']").get("value")
    args = root / "classpath.args"
    args.write_text('-classpath "'+root.resolve().as_posix()+os.pathsep+cp.replace(chr(92), "/")+'"')
    raw = (root / "source.jsonl").resolve()
    subprocess.run(["javac", "@"+str(args), "-proc:none", "-d", root, java], check=True)
    subprocess.run(["java", "@"+str(args), "com.zerored.sentinel.basket.IndexPanel", str(raw)], check=True)
    return json.loads(raw.read_bytes())


def export(root, pin, seed):
    root.mkdir(parents=True)
    _, records = opened(pin, "train")
    record = next(r for r in records if r["name"] == "exact")
    fits, choices = restore(record)
    raw = generate(root, seed)
    # The runner is single-use. Adapt the protocol for just these two cuts and its new fixture seed.
    original = CFG["decisions"], CFG["seeds"]["exact"]
    try:
        CFG["decisions"], CFG["seeds"]["exact"] = [32,40], seed
        packet = source_data.packet
        def packet_for_cut(*args):
            i,n = args[-2:]
            return packet(*args) if n<=40 and (i,n)!=(49,32) else None

        original_book = source_data.book
        def book_for_cut(ctx, anchor, rng, stale):
            cells, trail = original_book(ctx, anchor, rng, stale)
            if anchor.decision == anchor.member.start+32*60*S:
                event = trail["event"]
                expired = evidence(ctx,anchor.member,"BOOK",event.source,event.published,event.value,
                                   expires=event.source+2*S)
                return {}, trail | dict(event=expired,status="INVALID_AUTHORITY")
            return cells,trail

        with patch.object(source_data,"packet",packet_for_cut), patch.object(source_data,"book",book_for_cut):
            cuts = features("exact", 92, raw, Context(RIGHTS, NOW))
        def missing_heavy_anchor(*args):
            return None if args[-2:]==(49,40) else packet_for_cut(*args)
        with patch.object(source_data,"packet",missing_heavy_anchor), patch.object(source_data,"book",book_for_cut):
            cuts.append(features("exact", 92, raw, Context(RIGHTS, NOW))[-1])
    finally:
        CFG["decisions"], CFG["seeds"]["exact"] = original
    previous, labels = block(record,"final")
    assert labels is None
    replay=next(cut for cut in previous if not cut["boundary"] and "lag5" in cut["index"]["x"]
                and all(row["price"] is not None and "lag5" in row["x"] for row in cut["rows"]))
    cuts.append(replay)
    for cut in cuts:
        validate_lineage(cut)
    horizon = list(CFG["horizons"])
    env = environment()
    contents = dict(model=dict(version="SNT10A-MODEL-1", registration=record["model"], environment=env, validation="SNT10A-R-PROOF-1",
                               fits=fits, choices=choices))
    expires = (datetime.now(timezone.utc)+timedelta(days=2)).isoformat()
    approved = datetime.now(timezone.utc).isoformat()
    def publish(name, payload):
        data = encode(payload)
        (root/(name+".json")).write_bytes(data)
        return sha256(data).hexdigest()
    model_id = publish("model", contents["model"])
    cards = []
    for name, cut in zip(("partial","complete","partial-direct","replay"), cuts, strict=True):
        payload = dict(version="SNT10A-SOURCE-2", proof=proof(cut), cut=cut, roster=roster(cut["session"]),
                       grant=digest(RIGHTS), researchExpiry=RIGHTS.expires)
        cards.append(dict(id=publish(name, payload), slot=name, decision=cut["decision"], session=cut["session"], sessionEnd=cut["session"]+160*60*S,
                          expires=expires, edition=cut["edition"], published=approved, kind="SYNTHETIC_FIXTURE",
                          sourceSchema=CFG["schema"], grant=digest(RIGHTS), populationSeed=seed if name!="replay" else CFG["seeds"]["exact"]))
    model = dict(id=model_id, slot="model", version="SNT10A-MODEL-1", schema=CFG["schema"], artifact=record["model"],
                 train=record["dataset"], calibration={h:digest(fits[h]["admission"]["calibration"]) for h in horizon},
                 training={h:digest(fits[h]["admission"]["train"]) for h in horizon},
                 family=CFG["cashModel"],
                 blend={h:dict(reference=choices[h]["references"]["brier"],mass=choices[h]["bottomMass"],
                               trackingMean=sum(vector[-1] for vector in fits[h]["vectors"])/len(fits[h]["vectors"])) for h in horizon},
                 selected={h:choices[h]["selected"] for h in horizon},
                 reference=cuts[-1]["edition"], horizons=horizon, profile="MARKET_ONLY", approval="PRIVATE_SYNTHETIC",
                 published=approved, expires=expires, environment=env, predecessor=None)
    print(publish("catalog", dict(version="SNT10A-1", model=model, cuts=cards)))


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("directory", type=Path)
    parser.add_argument("train_receipt")
    parser.add_argument("seed", type=int)
    args = parser.parse_args()
    export(args.directory, args.train_receipt, args.seed)
