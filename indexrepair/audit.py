"""Independently enumerate the registered synthetic fault schedule and exact populations."""
from collections import Counter
from fractions import Fraction
from .data import CFG, TARGETS, require, block, M


def masks(day,n):
    # Minute -> unavailable decision history for the registered eight-minute decision grid.
    missing = set()
    history = set()
    if n==32:
        if day%3==0:
            history.add(0)
        if day%4==0:
            history.add(50)
    if n==48:
        if day%6==0:
            missing.add(49)
        if day%5==0:
            history.add(50)
    if n==56:
        if day%7==0:
            missing.add(1)
        if day%6==1:
            history.add(13)
    if n==64 and day%8==0:
        missing.add(30)
    if n==72:
        if day%9==0:
            missing.add(50)
        if day%7==2:
            history.add(3)
    return missing,history


def faults(day):
    rules = [(4,0,33,5,"NO_ENDPOINT"),(5,0,45,50,"NO_ENDPOINT"),(6,1,55,13,"LATE"),
             (6,2,108,50,"STALE"),(7,3,148,7,"WITHDRAWN"),(8,2,160,50,"LATE"),
             (7,2,70,3,"INVALID_AUTHORITY")]
    return {(j,i):code for period,offset,j,i,code in rules if day%period==offset}


def reconcile(record,raw,final,report,models):
    checked = Counter()
    for role,(lo,hi) in CFG["blocks"].items():
        cuts,truth = block(record,role)
        if role=="final":
            truth = final
        for h,minutes in TARGETS.items():
            cells = [Counter(),Counter()]
            vectors,paired = [],0
            for c,label in zip(cuts,truth,strict=True):
                day = c["day"]
                n = (c["decision"]-c["session"])//M
                j = n+minutes if minutes else 160
                unavailable,short = masks(day,n)
                invalid = faults(day)
                crossing = "REBALANCE" if day%11==0 and n==88 else (
                    "UNRESOLVED_ACTION" if day%13==1 and n==80 else "")
                a,b = raw[day]["prices"][n],raw[day]["prices"][j]
                y = label[h]
                for i,r in enumerate(c["rows"]+[c["index"]]):
                    feature = ("NO_ANCHOR" if i in unavailable else "INSUFFICIENT_HISTORY" if i in short
                               else "ELIGIBLE")
                    if crossing and i==50:
                        feature = crossing
                    status = ("STRUCTURAL" if crossing else "NO_ANCHOR" if i in unavailable
                              else invalid.get((j,i),"MATURE"))
                    require(y["codes"][i]==status,"OUTCOME_STATUS")
                    value = y["index"] if i==50 else y["cash"][i]
                    if status=="MATURE":
                        require(abs(value-float(Fraction(b[i]-a[i],a[i])))<=1e-15,"RAW_RETURN")
                    else:
                        require(value is None,"FABRICATED_OUTCOME")
                    cells[int(i==50)][feature+"|"+status] += 1
                    checked[role] += 1
                if not (unavailable or short or crossing or (j,50) in invalid):
                    paired += 1
                    if not any(end==j for end,_ in invalid):
                        vectors.append(c["decision"])
            entry = report["results"][h]
            counts = entry["admission"][role]
            for kind,expected in zip(("cash","index"),cells):
                observed = counts[kind]
                require(observed["status"]==expected and observed["eligible"]==expected["ELIGIBLE|MATURE"]
                        and observed["scheduled"]==sum(expected.values()),"ADMISSION")
            require(counts["joint"]==len(vectors) and counts["paired"]==paired,"DEPENDENCE")
            if role=="calibration":
                require(vectors==models[h]["cuts"],"RESIDUAL_IDENTITY")
            if role=="final":
                require(entry["paired"]==paired and entry["attributionCount"]==len(vectors),"SCORING")
    return checked
