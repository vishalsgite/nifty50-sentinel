"""Outcome construction consumes frozen anchors. It never prepares model inputs."""
from dataclasses import dataclass
from decimal import Decimal as D
from .clock import HORIZONS, INDEX, M, S, Member, Event, digest, select, heads


@dataclass(frozen=True)
class Protocol:
    version: str = "SNAPSHOT_08A_1"
    settlement: int = 120*S
    short: int = 5*S
    long: int = 15*S
    floor: D = D(".0001")
    point: D = D(1)

    def __post_init__(self):
        if (not self.version or self.settlement != 120*S or not 0 < self.short <= 5*S
                or not self.short <= self.long <= 15*S or min(self.floor, self.point) <= 0):
            raise ValueError("UNQUALIFIED_PROTOCOL")

    def age(self, h):
        return self.short if h in ("M1", "M3", "M5") else self.long


@dataclass(frozen=True)
class Anchor:
    member: Member
    decision: int
    horizon: str
    end: int
    policy: Protocol
    status: str
    quote: Event | None = None

    @property
    def key(self):
        return digest([self.member, self.decision, self.horizon, self.end, self.policy])


def quote(events, member, cut, before, now, limit):
    family = "OFFICIAL_INDEX" if member.listing == INDEX else "CASH_LTP"
    candidates = [e for e in select(events, member, family, cut, before, now)
                  if member.start <= e.source and cut-e.source <= limit and e.value["price"] > 0]
    if len(candidates) > 1:
        def order(e):
            return e.source, e.exchange, e.sequence
        if order(candidates[-1]) == order(candidates[-2]):
            raise ValueError("AMBIGUOUS_PRICE")
    return candidates[-1] if candidates else None


def freeze(member, t, h, events, now, policy=Protocol()):
    n = HORIZONS[h]
    u = t+n*M if n else member.end
    if now < t:
        raise ValueError("FUTURE_DECISION")
    if not member.eligible(t) or u > member.end or u > member.until or u-t < M:
        return Anchor(member, t, h, u, policy, "STRUCTURAL")
    q = quote(events, member, t, t, now, policy.age(h))
    return Anchor(member, t, h, u, policy, "READY" if q else "NO_ANCHOR", q)


def settle(a, events, now, previous=None):
    t, u, m = a.decision, a.end, a.member
    watermark = u+a.policy.settlement
    row = dict(key=a.key, anchor=digest(a), end=u, settlement=watermark, maturity=watermark,
               predecessor=None, basis=m.basis, horizon=a.horizon)
    if a.status != "READY":
        return row | dict(status=a.status)
    if now <= watermark:
        return row | dict(status="PENDING")
    if now >= a.quote.expires:
        raise PermissionError("ANCHOR_EXPIRED")
    # Sensitivity revisions admit authoritative successors of settled events only.
    before = watermark
    family = "OFFICIAL_INDEX" if m.listing == INDEX else "CASH_LTP"
    identity = digest(m)
    stream = [e for e in events if e.identity == identity and e.kind in (family, "BOUNDARY")]
    if previous is not None:
        if previous.get("anchor") != digest(a) or previous["maturity"] >= now or previous["status"] == "PENDING":
            raise ValueError("ANCHOR_OR_TIME_CHANGED")
        original = {e.key for e in stream if e.published < watermark}
        stream = [e for e in stream if e.key in original or e.kind == "BOUNDARY"]
        updates = [e for e in stream if (e.published > previous["maturity"] or (not previous["predecessor"] and e.published == watermark)) and e.published < now
                   and e.identity == digest(m) and ((e.kind == "BOUNDARY" and t <= e.value["effective"] < u)
                   or (e.predecessor and e.kind in ("OFFICIAL_INDEX", "CASH_LTP") and t <= e.source < u))]
        if not updates:
            raise ValueError("NO_OUTCOME_REVISION")
        before = now
        row.update(predecessor=digest(previous), maturity=max(e.published for e in updates))
    p = a.quote.value["price"]
    row.update(startPrice=p, startAge=t-a.quote.source, startRevision=a.quote.revision)
    factor = D(1)
    actions = [e for e in heads(stream, before, now) if e.identity == digest(m)
               and e.kind == "BOUNDARY" and not e.withdrawn and t <= e.value["effective"] < u]
    row["actions"] = [e.revision for e in actions]
    for e in actions:
        kind = e.value["type"]
        if kind == "ORDINARY_DIVIDEND":
            continue
        if (kind in ("SPLIT", "BONUS") and m.listing != INDEX and e.value.get("newPerOld", 0) > 0
                and e.published < t):
            factor *= e.value["newPerOld"]
        else:
            return row | dict(status="STRUCTURAL", reason=kind)
    q = quote(stream, m, u, before, now, a.policy.age(a.horizon))
    if not q or any(q.source < e.value["effective"] for e in actions):
        return row | dict(status="NO_ENDPOINT")
    raw = q.value["price"]
    move = raw*factor-p
    ret = move/p
    band = max(a.policy.point if m.listing == INDEX else m.tick, p*a.policy.floor)
    return row | dict(status="MATURE", endpoint=q, endAge=u-q.source, endPrice=raw, factor=factor,
                      absolute_change=move, simple_return=ret, percentage_change=100*ret,
                      neutral=band/p, direction="UP" if move > band else "DOWN" if move < -band else "NEUTRAL")
