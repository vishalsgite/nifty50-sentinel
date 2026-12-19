"""Offline positive and negative controls over the same unmodified Java revision."""
import json
from pathlib import Path
from tempfile import TemporaryDirectory

from .basket import IDENTITY, check, project
from .catalogue import allow
from .clock import Contract, D, Event, INDEX, M, S, digest, utc
from .features import join
from .fixture import universe
from .labels import freeze, settle
from .store import read, seal


def exercise(revision, t):
    state = revision["state"]
    expiry = utc(state["retainUntil"])
    rights = Contract("INVENTED_RESEARCH_V1", expiry)
    u = t+M
    now = u+120*S+1
    rights.require(now)
    if check(revision, utc(state["cut"]["market"]), now) != "UNPUBLISHED":
        raise AssertionError("backdating")
    status, panel = project(revision, t, now)
    if status != "AVAILABLE":
        raise AssertionError(status)
    lineage = dict(edition=state["edition"], calendar=state["calendarHash"], start=utc(state["start"]),
                   revision=revision["id"], members={x["listing"]: tuple(x[k] for k in IDENTITY) for x in state["inputs"]})
    columns = allow(json.loads(Path("docs/snt-08a/evidence/catalogue.json").read_bytes()), "MARKET_ONLY")
    features, labels, audit = {}, {}, {}
    for i, m in enumerate(universe(state)):
        index = m.listing == INDEX
        kind = "OFFICIAL_INDEX" if index else "CASH_LTP"
        p = D(3200 if index else 130+i)
        change = D(4) if index else D("0.25")
        stream = []
        for at, value in ((t-2*S, p), (u-S, p+change)):
            key = digest([kind, m, at, value])
            stream.append(Event(key, key, digest(m), kind, at, at, at+100000, at+200000,
                                at+300000, expiry, {"price": value}))
        if freeze(m, t, "M1", stream[1:], now).status != "NO_ANCHOR":
            raise AssertionError("missing negative control")
        a = freeze(m, t, "M1", stream, now)
        x, _, refs = join(a, stream, now, "MARKET_ONLY", columns, panel, lineage)
        if refs.get("basket") != revision["id"] or x.get("quote.anchor") != p:
            raise AssertionError("unaligned decision")
        if settle(a, stream, u+120*S)["status"] != "PENDING":
            raise AssertionError("premature label")
        y = settle(a, stream, now)
        if y["status"] != "MATURE" or y["absolute_change"] != change or y["simple_return"] != change/p:
            raise AssertionError("bad endpoint")
        features[a.key], labels[a.key], audit[a.key] = x, y, dict(anchor=a, refs=refs)
    if len(labels) != 51:
        raise AssertionError("incomplete")
    sections = dict(inference=features, evaluation=labels, audit=audit)
    header = dict(schema="SNT08B-PIPE-1", grant=digest(rights), expires=expiry, decision=t,
                  publication=revision["available"], basket=digest(revision), columns=columns)
    Path("var").mkdir(exist_ok=True)
    with TemporaryDirectory(dir="var") as root:
        path = Path(root)/"pipe.sqlite"
        identity = seal(path, header, sections, rights, now)
        for section, values in sections.items():
            if digest(read(path, identity, section, rights, now)) != digest(values):
                raise AssertionError("readback")
    return dict(dataset=identity, syntheticDecision=t, endpoint=u, maturity=now-1,
                negative=51, matured=51, index=1, matchedSections=3)
