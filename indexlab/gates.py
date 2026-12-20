"""Read-only promotion diagnostics. No synthetic result can authorize release."""
import json
from .data import HOME, CFG, encode


def assess(path,h,r):
    m = r["models"][r["selected"]]
    ref = r["models"][r["reference"]["brier"]]
    block = m["paired"]["byBlock"]["5"]
    ece = {k:v["ece"] for k,v in m["calibration"].items()}
    width_ok = all(abs(m["intervals"][key]["coverage"]-p)<=.05 and
                   block["coverage80and90"][0][j]<=p<=block["coverage80and90"][1][j]
                   for j,(key,p) in enumerate((("80",.8),("90",.9))))
    primary = h in CFG["primary"]
    return dict(path=path,horizon=h,primary=primary,selected=r["selected"],reference=r["reference"],
                scheduled=r["scheduled"],available=m["available"],paired=r["paired"],
                classSupport=[sum(x) for x in m["confusion"]],brierSkill=m["skill"],
                brierFloor=m["skill"] is not None and m["skill"]>=.02,
                lowerFirstHolm=block["brierLowerHolmFirst"] if primary else None,
                lowerOneSided=block["oneSidedBrierLower"],relativeMaeUpper=block["relativeMaeUpper"],
                magnitude=m["gain"][1]>=0 and block["relativeMaeUpper"] is not None and block["relativeMaeUpper"]<=.02,
                wis=m["gain"][2]>=0,intervalContainment=width_ok,maxECE=max(ece.values()),
                adequateBins=all(v["adequate"] for v in m["calibration"].values()),
                calibration=all(v<=min(.05,ref["calibration"][k]["ece"]) for k,v in ece.items()),
                realSessions=0,onTime=None,promotion=False)


if __name__=="__main__":
    output = []
    for path in CFG["seeds"]:
        results = json.loads((HOME/"aggregate"/(path+".json")).read_bytes())["results"]
        output.extend(assess(path,h,r) for h,r in results.items())
    (HOME/"aggregate"/"gates.json").write_bytes(encode(output))
    print(len(output),sum(item["available"] for item in output))
