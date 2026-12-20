"""Historical diagnostic only. Run on the protected original paths."""
from unittest.mock import patch
import json
import random
import numpy as np
import constituent.panel as prior
from indexlab import data as old, models
from research.labels import freeze
from research.features import join


def reproduce():
    with (old.HOME/"exact.jsonl").open() as f:
        raw = json.loads(next(f))
    t = old.FIRST+32*old.M
    m = old.roster(old.FIRST)[0]
    a = freeze(m,t,"M1",old.stream(raw,0,m,0,32),old.NOW)
    cells,e = prior.book(a,random.Random(1),False)
    assert len(cells)==2 and e.expires<e.source
    try:
        join(a,[e],old.NOW,"MARKET_ONLY",(),{}, {})
    except PermissionError as err:
        assert str(err)=="SOURCE_EXPIRED"
    else:
        raise AssertionError("expired book unexpectedly authorized")
    original = old.issue
    def faults(d,n,i):
        return "MISSING_HEAVY" if n==31 and i in (0,50) else original(d,n,i)
    values = []
    raw["measurements"][0]["returns"][0] = 0
    for j in (26,32):
        raw["prices"][j][-1] = 2500000
    with patch.object(old,"issue",faults):
        for p in (2500000,2750000):
            raw["prices"][31][-1] = p
            cut = old.features("exact",0,raw)[0]
            assert cut["index"]["price"]==25000 and "lag1" not in cut["index"]["x"]
            values.append(cut["rows"][0]["x"]["vsIndex"])
    assert np.allclose(values,[0,-.1])
    batch = models.Batch([cut])
    labels = old.targets(raw,cut,old.NOW)
    cash,_ = batch.aligned("M1",[labels],old.NOW)
    admitted = 0 in np.flatnonzero(np.isfinite(cash.ravel()))
    assert admitted and batch.panel.status[0]=="INSUFFICIENT_HISTORY"
    with patch.object(old,"issue",lambda d,n,i:"MISSING_HEAVY" if n==33 and i==0 else original(d,n,i)):
        try:
            old.targets(raw,cut,old.NOW)
        except ValueError as err:
            assert str(err)=="UNEXPECTED_ENDPOINT_FAULT"
        else:
            raise AssertionError("no endpoint failure")
    return dict(F01=dict(join=prior.NOW,expiry=e.expires,source=e.source,decision=t,
                         admitted=sorted(cells),recheck="SOURCE_EXPIRED"),
                F02=dict(unchangedAnchor=25000,vsIndex=values),
                F03=dict(status=batch.panel.status[0],finiteLabelSelected=bool(admitted)),
                F04="UNEXPECTED_ENDPOINT_FAULT")


if __name__=="__main__":
    print(json.dumps(reproduce()))
