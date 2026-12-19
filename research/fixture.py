"""Invented snapshots only. Never reads credentials, broker APIs or real histories."""
from datetime import date, timedelta
import json
from pathlib import Path
from .clock import INDEX, D, M, S, HORIZONS, Member, Event, digest, utc

DAYS = [date(2026, 12, 15)+timedelta(days=i) for i in range(14)]


def load(path):
    return json.loads(Path(path).read_bytes(), parse_float=D)


def fixture(day):
    return load(f"target/snt08a-{day}.json")


def universe(state):
    window = state["inputs"][0]["end"]
    opened, closed = utc(window["from"]), utc(window["to"])
    members = []
    for row in state["inputs"]+[dict.fromkeys(("company", "issuer", "security", "isin", "listing", "sector"), INDEX)]:
        index = row["listing"] == INDEX
        members.append(Member(row["company"], row["issuer"], row["security"], row["isin"], row["listing"],
                              "invented-"+row["listing"], row["sector"], D(1) if index else D(".01"),
                              "PRICE_INDEX" if index else "CASH_RAW", state["edition"], state["calendarHash"],
                              opened, closed, opened-10*S, opened, closed+M))
    return members


def tape(member, t, i, day, expires, profile, financial):
    events = []
    index = member.listing == INDEX
    price = D(3200+day if index else 110+i+day)
    identity = digest(member)

    def emit(kind, source, data, delay=500000):
        key = f"{kind}/{identity}/{source}"
        events.append(Event(key, digest([key, data]), identity, kind, source, source, source+delay//4,
                            source+delay//2, source+delay, expires, data))

    kind = "OFFICIAL_INDEX" if index else "CASH_LTP"
    emit(kind, t-2*S, {"price": price})
    if not index:
        emit("BOOK", t-2*S, dict(bid=price-D(".01"), ask=price+D(".01"), bids=50+i, asks=45))
        close = D(10060+i)/100
        emit("BAR", t-2*M, dict(open=close-D(".01"), high=close, low=close-D(".01"),
                               close=close, end=t-M, complete=True), M+S)
        if profile == "FINANCIAL":
            emit("FILING", t-20*M, dict(period=t-86400*S, release=t-20*M, original=True, version="SNT05-1",
                                       basis="CONSOLIDATED_INR", metrics=financial))
        if profile == "GMIE_SYNTHETIC":
            for scope, target in (("company", member.company), ("sector", member.sector)):
                emit("GMIE", t-10*S-(scope == "sector"), dict(scope=scope, target=target, status="QUALIFIED",
                                                              decision=t, horizon="M5", root="shared-announcement"))
    for h, n in HORIZONS.items():
        u = t+n*M if n else member.end
        movement = ((day+i+n)%3-1)*(D(2) if index else D(".25"))
        emit(kind, u-S, {"price": price+movement}, 2*S)
    return events
