"""Opt-in integration assertion, pipe only. The three-print package supplies no later target quotes."""
import json
import sys
from .basket import project, check
from .clock import D, M, digest, utc


def run(revision, independent):
    a = revision["state"]
    end = utc(a["cut"]["market"])
    t = end+M
    published = utc(revision["available"])
    if check(revision, end, max(t, published)) != "UNPUBLISHED":
        raise AssertionError("backdated")
    status, fields = project(revision, t, t)
    if status != "AVAILABLE" or len(fields) != 51:
        raise AssertionError(status)
    features = [{"entity": k, "decision": t, "features": v} for k, v in sorted(fields.items())]
    if any(r["features"]["basket.residual"] != 2 for r in features):
        raise AssertionError("residual")
    from .bridge import exercise
    if utc(a["retainUntil"]) <= t+3*M+1:
        try:
            exercise(revision, t)
        except PermissionError:
            print("SNT07 ALIGNED expiredEnriched=DENIED")
        else:
            raise AssertionError("retention extended")
    if independent["state"]["profile"] != "MARKET_ONLY":
        raise AssertionError("wrong profile")
    print("SNT07 ALIGNED sealed="+json.dumps(exercise(independent, t)))
    print("SNT07 ALIGNED research="+json.dumps(dict(
        rows=len(features), labelEligible=0, reason="NO_NEW_ANCHOR", decisionSimulationUs=t,
        lagUs=published-end, inputHash=digest(revision), featureHash=digest(features),
        calculationWitness=max(f["knownAt"] for x in a["inputs"] for f in x["technical"].values()),
        lastDurable=max(x["end"]["durableAt"] for x in a["inputs"]), companyPublished=a["companyKnownAt"],
        market=a["cut"]["market"], knowledge=a["cut"]["knowledge"], basketPublished=revision["available"])))


if __name__ == "__main__":
    pipe = json.load(sys.stdin, parse_float=D)
    run(pipe["original"], pipe["independent"])
