"""Synthetic evidence contract. UTC timestamps are conservative integer microsecond bounds."""
from dataclasses import dataclass, asdict
from datetime import datetime, timezone, timedelta
from decimal import Decimal as D
import hashlib
import json
import re

S = 1_000_000
M = 60*S
INDEX = "NIFTY_50"
HORIZONS = {f"M{x}": x for x in (1, 3, 5, 10, 15, 25, 30, 60)} | {"REMAINING_SESSION": 0}
POPULATIONS = ("SYNTHETIC", "HISTORICAL_BAR_PROXY_V1", "PROSPECTIVE", "FINANCIAL_PIT", "GMIE_PIT")
PROFILES = ("MARKET_ONLY", "FINANCIAL", "GMIE_SYNTHETIC")


def utc(iso):
    if not re.fullmatch(r"\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d(?:\.\d{1,6})?Z", iso):
        raise ValueError("Unqualified precision")
    return (datetime.fromisoformat(iso)-datetime(1970, 1, 1, tzinfo=timezone.utc)) // timedelta(microseconds=1)


def encode(obj):
    def convert(x):
        if isinstance(x, D) and x.is_finite():
            return str(x)
        return asdict(x)
    return json.dumps(obj, default=convert, sort_keys=True, separators=(",", ":"), allow_nan=False).encode()


def digest(obj):
    return hashlib.sha256(encode(obj)).hexdigest()


@dataclass(frozen=True)
class Contract:
    grant: str
    expires: int
    revoked: bool = False
    population: str = "SYNTHETIC"

    def require(self, now):
        if self.population != POPULATIONS[0] or self.grant != "INVENTED_RESEARCH_V1" or self.revoked or now >= self.expires:
            raise PermissionError("SOURCE_OR_DERIVATION_DENIED")


@dataclass(frozen=True)
class Member:
    company: str
    issuer: str
    security: str
    isin: str
    listing: str
    token: str
    sector: str
    tick: D
    basis: str
    edition: str
    calendar: str
    start: int
    end: int
    known: int
    effective: int
    until: int

    def eligible(self, t):
        return (self.known < t and self.effective <= t < self.until and self.start + M <= t < self.end
                and t % M == 0 and self.tick > 0 and self.basis ==
                ("PRICE_INDEX" if self.listing == INDEX else "CASH_RAW"))


@dataclass(frozen=True)
class Event:
    key: str
    revision: str
    identity: str  # digest of the complete Member, including basis, calendar and token
    kind: str
    source: int
    exchange: int
    received: int
    durable: int
    published: int
    expires: int
    value: dict
    predecessor: str = ""
    withdrawn: bool = False
    sequence: int = 0


def heads(events, before, now):
    """Filter by visibility before resolving replacements. No fallback behind a withdrawn head."""
    rows, previous = {}, set()
    for e in events:
        if e.published >= before:
            continue
        if not (e.source <= e.exchange <= e.received <= e.durable <= e.published):
            raise ValueError("CLOCK_ORDER")
        if now >= e.expires:
            raise PermissionError("SOURCE_EXPIRED")
        if rows.setdefault(e.revision, e) != e:
            raise ValueError("REVISION_CONFLICT")
    for e in rows.values():
        if e.predecessor:
            old = rows.get(e.predecessor)
            if (not old or old.key != e.key or old.identity != e.identity or old.kind != e.kind
                    or (old.kind in ("CASH_LTP", "OFFICIAL_INDEX") and old.source != e.source)
                    or old.published >= e.published or old.revision in previous):
                raise ValueError("BROKEN_LINEAGE")
            previous.add(old.revision)
    result = {}
    for rid in rows.keys() - previous:
        e = rows[rid]
        if e.key in result:
            raise ValueError("AMBIGUOUS_HEAD")
        result[e.key] = e
    return sorted(result.values(), key=lambda e: (e.source, e.exchange, e.sequence, e.revision))


def select(events, member, kind, cut, before, now):
    identity = digest(member)
    relevant = (e for e in events if e.kind == kind and e.identity == identity)
    return [e for e in heads(relevant, before, now) if not e.withdrawn and e.exchange < cut]
