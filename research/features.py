"""Point-in-time joins, no evaluation object in this API."""
from decimal import Decimal as D
from .basket import IDENTITY
from .clock import INDEX, M, S, select
from .catalogue import FIN, export


def join(a, events, now, profile, columns, panel, lineage):
    m, t = a.member, a.decision
    fields, reasons, audit = {}, {}, {}
    if a.status != "READY":
        return {}, {"quote": a.status}, {}
    q = a.quote
    if now >= q.expires:
        raise PermissionError("QUOTE_EXPIRED")
    fields.update({"quote.anchor": q.value["price"], "quote.age": t-q.source})
    audit["quote"] = q.revision
    if (m.listing in panel and m.edition == lineage["edition"] and m.calendar == lineage["calendar"]
            and (m.listing == INDEX or tuple(getattr(m, k) for k in IDENTITY) == lineage["members"].get(m.listing))
            and m.start <= lineage["start"] and m.effective <= lineage["start"]):
        fields.update({k: v for k, v in panel[m.listing].items() if k in columns and not k.startswith(("gmie.", "financial."))})
        audit["basket"] = lineage["revision"]
    else:
        reasons["basket"] = "MISSING_OR_INCOMPATIBLE"

    def eligible(kind):
        return select(events, m, kind, t, t, now)

    books = [e for e in eligible("BOOK") if t-e.source <= 5*S and m.start <= e.source]
    if books and m.listing != INDEX:
        book = books[-1].value
        prices = (book.get("bid"), book.get("ask"))
        sizes = (book.get("bids"), book.get("asks"))
        if (all(type(v) in (int, D) and D(v).is_finite() and 0 < v <= D("21474836.47")
                and (D(v)*100) == (D(v)*100).to_integral_value() for v in prices)
                and prices[0] < prices[1] and all(type(v) is int and 0 < v < 2**63 for v in sizes)):
            fields["quote.spread"] = book["ask"]-book["bid"]
            total = book["bids"]+book["asks"]
            if total:
                fields["quote.imbalance"] = D(book["bids"]-book["asks"])/total
            audit["book"] = books[-1].revision
    bars = [e for e in eligible("BAR") if e.value["complete"] and e.value["end"] == t-M
            and e.source == t-2*M >= m.start and e.value["end"] <= e.durable and e.value["end"] % M == 0]
    if bars and m.listing != INDEX:
        values = bars[-1].value
        if 0 < values["low"] <= min(values["open"], values["close"]) <= max(values["open"], values["close"]) <= values["high"]:
            fields.update({"bar."+k: values[k] for k in ("open", "high", "low", "close")})
            audit["bar"] = bars[-1].revision
    if profile == "FINANCIAL":
        filings = [e for e in eligible("FILING") if e.value["period"] <= e.value["release"] <= e.received and
                   e.value["basis"] == "CONSOLIDATED_INR" and e.value["version"] == "SNT05-1"]
        if filings:
            f = max(filings, key=lambda e: (e.value["period"], e.published))
            audit["financial"] = f.revision
            for k in FIN:
                if k == "earnings_surprise" and not (f.value.get("expectationKnown", t) < f.value["release"]
                                                     and f.value.get("original", False)):
                    reasons["financial."+k] = "NO_PRE_RELEASE_EXPECTATION"
                    continue
                if k == "earnings_yield" and (f.value.get("priceRevision") != q.revision or f.published < q.published):
                    reasons["financial."+k] = "PRICE_BASIS"
                    continue
                if f.value["metrics"].get(k) is not None:
                    fields["financial."+k] = f.value["metrics"][k]
        else:
            reasons["financial"] = "NO_KNOWN_FILING"
    if profile == "GMIE_SYNTHETIC":
        used = set()
        for scope in ("company", "sector"):
            target = m.company if scope == "company" else m.sector
            admitted = [e for e in eligible("GMIE") if e.value["scope"] == scope and e.value["target"] == target
                        and e.value["decision"] == t and e.value["horizon"] == a.horizon
                        and a.horizon in ("M1", "M3", "M5", "M10", "M15", "M25")
                        and e.value["status"] == "QUALIFIED" and e.value["root"] and t-e.source <= M]
            roots = {e.value["root"] for e in admitted}
            if roots:
                fields["gmie."+scope] = len(roots-used)
                audit[scope] = [e.revision for e in admitted]
                used.update(roots)
            else:
                reasons[scope] = "NO_EXACT_QUALIFIED_RECEIPT"
    if "quote.spread" not in fields:
        reasons["book"] = "NO_QUALIFIED_BOOK"
    if "bar.close" not in fields:
        reasons["bar"] = "NO_COMPLETE_MATCHED_BAR"
    return export(fields, columns), reasons, audit
