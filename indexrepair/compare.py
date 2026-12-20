"""Post-evaluation clock-only diagnostic. Never admit shadow evidence or fit on it."""
from collections import Counter
import json
import random

from constituent.panel import book as historical_helper
from .data import HOME, CFG, RIGHTS, NOW, Context, block, event_anchor, roster, encode, require


def compare():
    ctx = Context(RIGHTS,NOW)
    result = {}
    for record in json.loads((HOME/"datasets.json").read_bytes()):
        name = record["name"]
        counts = Counter()
        for role in CFG["blocks"]:
            rows,_ = block(record,role)
            for c in rows:
                day = c["day"]
                if c["rows"][0]["x"]["elapsed"]==CFG["decisions"][0]:
                    rng = random.Random(CFG["seeds"][name]*100+day)
                for i,(m,r) in enumerate(zip(roster(c["session"])[:-1],c["rows"],strict=True)):
                    if not r["book"]:
                        counts["noAnchor"] += 1
                        continue
                    a = event_anchor(ctx,m,r,c["decision"])
                    old,invalid = historical_helper(a,rng,(day+i+r["x"]["elapsed"])%23==0)
                    cells = {k:r["x"][k] for k in ("quote.spread","quote.imbalance") if k in r["x"]}
                    require(invalid.expires<invalid.source and invalid.revision!=r["book"]["event"]["revision"],
                            "SHADOW_AUTHORITY")
                    require(cells==old,"NUMERIC_DELTA")
                    counts["identicalValues" if cells else "identicalMissing"] += 1
                    counts["differentAuthority"] += 1
        result[name] = counts
    return result


if __name__=="__main__":
    results = compare()
    (HOME/"aggregate"/"clock-diagnostic.json").write_bytes(encode(results))
    print(results)
