"""Build a pinned validation projection from qualified inputs before inference exists."""
from constituent.panel import COLUMNS
from indexlab.data import MARKET, ORIGINAL, Q
from indexlab.models import Batch
from indexrepair.data import CFG, NOW, RIGHTS, Context, event_anchor, evidence, require, roster
from research.clock import D, S, digest


def proof(cut):
    members=roster(cut["session"])
    batch=Batch([cut])
    index=cut["index"]
    t=cut["decision"]
    context=Context(RIGHTS,NOW)
    quote=None
    if index["price"] is not None:
        quote=evidence(context,members[-1],"OFFICIAL_INDEX",t-2*S,t-S,
                       dict(price=D(int(D(str(index["price"]))*100))/100))
        require(quote.revision==index["revision"],"INDEX_PROOF")
    index_observation=None if quote is None else dict(source=quote.source,exchange=quote.exchange,
                   received=quote.received,known=quote.durable,published=quote.published,expires=quote.expires)
    companies=[]
    for i,(row,member) in enumerate(zip(cut["rows"],members[:-1],strict=True)):
        cash=event_anchor(context,member,row,t).quote if row["price"] is not None else None
        book=row["book"]
        packet=book["event"] if book else None
        if packet is not None and not isinstance(packet,dict):
            from dataclasses import asdict
            packet=asdict(packet)
        modeled=bool(batch.available[0,i]) and not cut["boundary"]
        companies.append(dict(listing=member.listing,issuer=member.issuer,security=member.security,
              company=member.company,isin=member.isin,sector=member.sector,basis=member.basis,
              anchor=row["price"],revision=row["revision"],originalWeight=float(ORIGINAL[i]),shares=float(Q[i]),
              featureRevision=row["measurement"],featureWindow=row["window"],featurePublished=row["published"],
              bookRevision=packet["revision"] if packet else None,bookStatus=book["status"] if book else "NO_ANCHOR",
              bookPublished=packet["published"] if packet else None,bookExpiry=packet["expires"] if packet else None,
              source=cash.source if cash else None,exchange=cash.exchange if cash else None,
              received=cash.received if cash else None,published=row["known"],
              sourceExpiry=cash.expires if cash else None,durableKnowledge=cash.durable if cash else None,
              observed5m=cut["observedPoints"][i] if cut["observedPoints"] else None,
              missing=[key for key in COLUMNS if key not in row["x"]],
              reason=None if modeled else (cut["boundary"] or row["missing"] or "INSUFFICIENT_HISTORY")))
    direct=bool(batch.direct[0])
    full=bool(batch.full[0])
    return dict(version="SNT10A-R-PROOF-1",inputs=digest(cut),referenceDigest=digest(members),
                instrument=members[-1].listing,basis=members[-1].basis,anchor=index["price"],
                indexRevision=index["revision"],indexObservation=index_observation,syntheticReplayClock=NOW,
                featureSchema=digest([list(COLUMNS),list(MARKET)]),divisor=CFG["divisor"],companies=companies,
                status=cut["boundary"] or ("COMPLETE" if full else "INCOMPLETE_BASKET" if direct else "INDEX_UNAVAILABLE"),
                estimates=list(CFG["direct"]) + (["bottom","product","hybrid"] if full else []) if direct else [])
