"""Separate scalar checks over the packaged operational source and recipient evidence."""
from datetime import datetime
from decimal import Decimal as D
from hashlib import sha256
import json
from math import floor, log, sin
from pathlib import Path
from statistics import mean, stdev

from research.clock import HORIZONS, M, S


class Comparisons:
    def __init__(self):
        self.count = 0
        self.error = 0.0

    def equal(self, actual, expected):
        error = abs(float(actual) - float(expected))
        assert error <= max(1e-8, 1e-10*abs(float(expected))), (actual, expected)
        self.count += 1
        self.error = max(self.error, error)


def decimal(value):
    return D(str(value))


def changes(values):
    return [b/a-1 for a,b in zip(values, values[1:])]


def history(checks, x, prices, n):
    assert (x["elapsed"], x["remaining"]) == (n, 160-n)
    if None in prices:
        assert "lag1" not in x and "ew" not in x
        return
    chronological = changes(prices)
    for i, value in enumerate(reversed(chronological), 1):
        checks.equal(x[f"lag{i}"], value)
    checks.equal(x["ew"], sum(c*r for c,r in zip(
        map(D,("0.1296","0.0864","0.144","0.24","0.4")),chronological,strict=True)))


def feature_checks(checks, cut, n):
    t = cut["decision"]
    rows = cut["rows"]
    assert len(rows) == len({r["proof"]["listing"] for r in rows}) == 50
    reference=json.loads(Path("fixtures/reference/synthetic-50-v1.json").read_bytes(),
                         parse_float=D)["slices"][0]["members"]
    divisor=json.loads(Path("indexrepair/protocol.json").read_bytes())["divisor"]
    assert cut["divisor"]==divisor
    benchmark = cut["index"]["evidence"]
    assert cut["index"]["listing"] == "NIFTY_50" and len(benchmark) == 7
    for j,p in enumerate(benchmark,n-6):
        checks.equal(p["price"],D(2615000+19*j+floor(125*sin(j*.41)+.5))/100)
        assert p["expected"] == p["source"] <= p["received"] <= p["known"] == p["published"] < t
    idx = [decimal(p["price"]) for p in benchmark]
    history(checks, cut["index"]["x"], idx[1:], n)
    index5 = idx[5]/idx[0]-1
    prices = [[decimal(p["price"]) if "price" in p else None for p in r["priceEvidence"]] for r in rows]
    lefts = [p[n-6]*decimal(r["proof"]["shares"]) for p,r in zip(prices,rows,strict=True)]
    returns = [p[n-1]/p[n-6]-1 for p in prices]
    original = sum(decimal(r["proof"]["originalWeight"]) for r in rows)
    checks.equal(original,1)
    for i, (row, p) in enumerate(zip(rows,prices,strict=True)):
        x, proof = row["x"], row["proof"]
        original_member=reference[i]
        position=original_member["position"]
        assert [proof[k] for k in ("company","issuer","security","listing","isin","sector")] == [
            original_member["companyId"], original_member["issuerId"],original_member["securityId"],
            original_member["primaryListing"]["id"],original_member["isin"],original_member["sectorId"]]
        checks.equal(proof["shares"],position["adjustedShares"])
        checks.equal(proof["originalWeight"],position["fraction"])
        assert len(p) == n+1
        for j, quote in enumerate(row["priceEvidence"]):
            expected = cut["session"] if j==0 else cut["session"] + j*M - 2*S
            assert quote["expected"] == expected
            if p[j] is not None:
                cents=11000+317*i+(120000 if i==49 else 0)+floor(12*sin(.45*j+.32*i)+.5)+(i%7-2)*j+(i%3)*(j%5)
                checks.equal(p[j],D(cents)/100)
                assert expected == quote["source"] <= quote["received"] <= quote["known"] == quote["published"] < t
        assert proof["featurePublished"] == cut["assembled"] >= t and proof["featureWindow"] == t-M
        history(checks,x,p[-6:],n)
        closes = p[1:n]
        diff = [b-a for a,b in zip(closes,closes[1:])]
        gains = [max(d,0) for d in diff]
        losses = [max(-d,0) for d in diff]
        gain,loss = sum(gains[:14])/14,sum(losses[:14])/14
        for g,l in zip(gains[14:],losses[14:],strict=True):
            gain,loss = (13*gain+g)/14,(13*loss+l)/14
        checks.equal(x["rsi"],50 if not gain+loss else 100*gain/(gain+loss))
        checks.equal(x["momentum"],closes[-1]/closes[-21]-1)
        checks.equal(x["sma_distance"],closes[-1]/(sum(closes[-20:])/20)-1)
        checks.equal(x["realized_variance"],sum(log(float(b/a))**2 for a,b in zip(closes[-21:],closes[-20:])))
        checks.equal(x["range_position"],(closes[-1]-min(p[:n]))/(max(p[:n])-min(p[:n])))
        counters = row["priceEvidence"]
        checks.equal(x["interval_volume"],counters[n-1]["volumeCounter"]-counters[n-2]["volumeCounter"])
        if p[-1] is None:
            assert (n,i)==(34,49)
            assert proof["reason"] == "NO_ANCHOR" and "quote.spread" not in x
        else:
            assert proof["bookRevision"] == proof["revision"]
            checks.equal(x["quote.spread"],D(".20"))
            checks.equal(x["quote.imbalance"],D(560+(i+n)%7)/D(1120+(i+n)%7))
        checks.equal(x["indexLag"],idx[-1]/idx[-2]-1)
        checks.equal(x["indexEw"],cut["index"]["x"]["ew"])
        peers = [j for j,r in enumerate(rows) if j!=i and r["proof"]["sector"]==proof["sector"]]
        values = [returns[j] for j in peers]
        checks.equal(x["peerReturn"],mean(values))
        checks.equal(x["peerBreadth"],sum((r>0)-(r<0) for r in values)/len(peers))
        checks.equal(x["peerDispersion"],stdev(values))
        checks.equal(x["relative"],returns[i]-mean(values))
        if all(prices[j][-1] is not None for j in peers):
            checks.equal(x["peerLag"],mean(prices[j][-1]/prices[j][-2]-1 for j in peers))
        else:
            assert "peerLag" not in x
        checks.equal(x["vsIndex"],returns[i]-index5)
        checks.equal(x["weight"],lefts[i]/sum(lefts))
        checks.equal(x["points"],decimal(proof["shares"])*(p[n-1]-p[n-6])/decimal(cut["divisor"]))


def distribution(checks, law, anchor, index):
    probabilities=law["probabilities"]
    assert all(0 <= p <= 1 for p in probabilities)
    checks.equal(sum(probabilities),1)
    quantiles=law["quantiles"]
    assert quantiles == sorted(quantiles) and min(quantiles)>-1
    prices=law["levels"] if index else law["priceQuantiles"]
    band=law["bandPoints"]/anchor if index else law["band"]
    low,high=probabilities[0],1-probabilities[2]
    for q,p,rank in zip(quantiles,prices,(.05,.10,.50,.90,.95),strict=True):
        checks.equal(p,anchor*(1+q))
        assert q >= -band-1e-12 or rank <= low+1e-12
        assert q <= -band+1e-12 or rank >= low-1e-12
        assert q <= band+1e-12 or rank >= high-1e-12
        assert q >= band-1e-12 or rank <= high+1e-12
    if index:
        assert law["central80"] == prices[1:4:2]
        assert law["central90"] == prices[::4]


def qualified_result(checks, body, cut, cut_id, n):
    assert body["sourceDisposition"] == "SYNTHETIC_PROSPECTIVE" and body["inputs"] == body["sourceCut"] == cut_id
    assert body["referenceDigest"] == cut["referenceDigest"] and body["sourceGrant"] == cut["grant"]
    modeled = [c for c in body["companies"] if c["distribution"] is not None]
    assert len(modeled) == (49 if n==34 else 50)
    proofs = {r["proof"]["listing"]:r["proof"] for r in cut["rows"]}
    points = []
    for c in modeled:
        proof = proofs[c["listing"]]
        anchor = decimal(c["anchor"])
        assert c["revision"] == proof["revision"]
        law = c["distribution"]
        distribution(checks,law,float(anchor),False)
        checks.equal(law["meanPrice"],anchor*(1+decimal(law["mean"])))
        point=anchor*decimal(proof["shares"])/decimal(cut["divisor"])*decimal(law["mean"])
        points.append(point)
        checks.equal(c["expectedPoints"],point)
    checks.equal(body["expectedCompanyPoints"],sum(points))
    if n < 34:
        assert body["indexStatus"] == "ISSUED"
        checks.equal(body["estimates"]["bottom"]["meanPoints"],sum(points)+decimal(body["trackingMean"]))
    else:
        assert "bottom" not in body["estimates"]
        assert all(c["effectiveWeight"] is None for c in body["companies"])
        checks.equal(body["missingPredicted"],next(decimal(r["proof"]["originalWeight"]) for r in cut["rows"] if r["proof"]["anchor"] is None))
    for law in body["estimates"].values():
        distribution(checks,law,body["anchor"],True)
        checks.equal(law["meanLevel"],decimal(body["anchor"])+decimal(law["meanPoints"]))


def utc_micros(iso):
    return round(datetime.fromisoformat(iso).timestamp()*S)


def verify_package(raw, received, jar, states):
    assert raw["accepted"] == raw["independentMarket"] == 1751 and raw["futureMutationImmutable"] and raw["withdrawal"]
    checks = Comparisons()
    custody = {(row["kind"], row["payload"]["forecastId"]):row for row in received}
    assert len(custody) == len(received) == 54, (len(custody), len(received))
    latencies = {key:[] for key in ("cashSourceToWitnessMs","cashReceiptToWitnessMs","indexSourceToWitnessMs",
                                   "assemblyMs","inferenceStartMs","sqlVisibleMs","recipientMs")}
    issued = withheld = index_count = 0
    for n in (32,33,34):
        sample = raw[f"step{n}"]
        cut = json.loads(sample["body"])
        cut_id = sha256(sample["body"].encode()).hexdigest()
        assert cut_id == sample["cut"]
        feature_checks(checks,cut,n)
        assert {j["horizon"] for j in sample["jobs"]} == set(HORIZONS)
        t=cut["decision"]
        for row in cut["rows"]:
            p=row["priceEvidence"][-1]
            if "revision" not in p:
                continue
            latencies["cashSourceToWitnessMs"].append((p["known"]-p["source"])/1000)
            latencies["cashReceiptToWitnessMs"].append((p["known"]-p["received"])/1000)
        ix=cut["index"]["observation"]
        latencies["indexSourceToWitnessMs"].append((ix["known"]-ix["source"])/1000)
        latencies["assemblyMs"].append((cut["assembled"]-t)/1000)
        for j in sample["jobs"]:
            body = j["result"]
            assert sha256(j["canonical"].encode()).hexdigest()==j["digest"]
            qualified_result(checks,body,cut,cut_id,n)
            m=HORIZONS[j["horizon"]]
            assert body["end"]==(t+m*M if m else cut["sessionEnd"])
            event = custody[("FORECAST",j["id"])]
            invalidation = custody[("INVALIDATION",j["id"])]
            payload = event["payload"]
            assert payload["digest"]==j["digest"] and json.loads(payload["forecastJson"])==body
            assert custody[("INVALIDATION",j["id"])]["payload"]["disposition"] == "SOURCE_REVOKED"
            seen = utc_micros(event["known"])
            assert seen < utc_micros(invalidation["known"])
            visible, started = utc_micros(j["visible"]), utc_micros(j["started"])
            assert t <= cut["assembled"] <= started <= visible <= seen < body["end"]
            latencies["inferenceStartMs"].append((started-t)/1000)
            latencies["sqlVisibleMs"].append((visible-t)/1000)
            latencies["recipientMs"].append((seen-t)/1000)
            issued += body["modeledCount"]
            withheld += 50-body["modeledCount"]
            index_count += int(body["indexStatus"]=="ISSUED")
    attempts = [j["attempt"] for j in raw["step33"]["jobs"]]
    assert raw["interruptedWorkerProcesses"] > 0 and max(attempts)>1, attempts
    return dict(packageSha256=jar, interruptedWorkerProcesses=raw["interruptedWorkerProcesses"],
                recoveredJobs=sum(a>1 for a in attempts), resources=raw["resources"], marketObservations=raw["accepted"], completeCuts=2, partialCuts=1,
                obligations=1377, completeCutObligations=918, issuedCompany=issued, withheldCompany=withheld,
                issuedIndex=index_count, withheldIndex=27-index_count, custody=len(custody),
                numericalComparisons=checks.count, maxAbsoluteDiscrepancy=checks.error,
                tolerance=dict(absolute=1e-8,relative=1e-10), outbox=states.splitlines(),
                latency={k:dict(count=len(v),minimum=min(v),maximum=max(v)) for k,v in latencies.items()},
                noFutureMutation=True, withdrawals=27)
