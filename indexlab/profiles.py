"""Synthetic join probes only. No training authorization for enriched models."""
from research.catalogue import FIN
from research.features import join
from .data import require

INVENTORY = {"FINANCIAL":tuple("financial."+k for k in FIN),
             "GMIE_SYNTHETIC":("gmie.company","gmie.sector")}
PROFILES = {"MARKET_ONLY":(), "FINANCIAL":("FINANCIAL",), "GMIE_SYNTHETIC":("GMIE_SYNTHETIC",),
            "COMBINED":("FINANCIAL","GMIE_SYNTHETIC")}


def probe(anchor,events,profile,rights,now):
    rights.require(now)
    require(profile in PROFILES,"UNKNOWN_PROFILE")
    out = {}
    for family in PROFILES[profile]:
        keys = INVENTORY[family]
        try:
            data,reasons,refs = join(anchor,events,now,family,("quote.anchor","quote.age")+keys,{}, {})
            cells = {k:data[k] for k in keys if k in data}
            status = "PARTIAL" if cells else "MISSING"
            if len(cells)==len(keys):
                status = "PRESENT"
            out[family] = dict(status=status,values=cells,missing=[k for k in keys if k not in cells],
                        reasons=reasons,revisions=refs)
        except (ValueError,PermissionError) as e:
            out[family] = dict(status="WITHHELD",reason=str(e))
    return dict(inputs=out,eligibleForTraining=profile=="MARKET_ONLY",synthetic=True)
