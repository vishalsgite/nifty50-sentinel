"""Private line protocol. The serving process accepts identifiers from its owner only."""
import argparse
from datetime import datetime, timezone
from hashlib import sha256
import json
from pathlib import Path
import sys
import time

from constituent.law import forecast
from indexlab.models import Batch, Engine
from indexlab.pipeline import explain
from indexrepair.admission import validate_lineage
from indexrepair.data import CFG, NOW, RIGHTS, Context, TARGETS, event_anchor, evidence, require, roster
from .registration import environment
from research.clock import digest, encode, S, D


def checked(root, slot, pin, bound):
    path = root / (slot+".json")
    with path.open("rb") as reader:
        data = reader.read(bound+1)
    require(len(data)<=bound and sha256(data).hexdigest()==pin, "ARTIFACT_CHECKSUM")
    return json.loads(data)


def live(card):
    return datetime.fromisoformat(card["published"]) <= datetime.now(timezone.utc) < datetime.fromisoformat(card["expires"])


class Worker:
    def __init__(self, root, pin):
        self.catalog = checked(root,"catalog",pin,1<<20)
        require(self.catalog["version"]=="SNT10A-1","CATALOG_SCHEMA")
        self.model = self.catalog["model"]
        require(self.model["slot"]=="model" and self.model["approval"]=="PRIVATE_SYNTHETIC"
                and self.model["profile"]=="MARKET_ONLY" and self.model["schema"]==CFG["schema"]
                and set(self.model["horizons"])==set(TARGETS) and live(self.model),"MODEL_POLICY")
        m = checked(root,"model",self.model["id"],32<<20)
        require(m["version"]==self.model["version"] and m["registration"]==self.model["artifact"] and m["validation"]=="SNT10A-R-PROOF-1"
                and m["environment"]==self.model["environment"]==environment()
                and set(m["fits"])==set(m["choices"])==set(TARGETS),"MODEL_REGISTRATION")
        for h,fit in m["fits"].items():
            require(fit["horizon"]==h and fit["edition"]==self.model["reference"]
                    and m["choices"][h]["selected"]==self.model["selected"][h]
                    and self.model["blend"][h]==dict(reference=m["choices"][h]["references"]["brier"],mass=m["choices"][h]["bottomMass"],
                          trackingMean=sum(vector[-1] for vector in fit["vectors"])/len(fit["vectors"]))
                    and digest(fit["admission"]["train"])==self.model["training"][h]
                    and digest(fit["admission"]["calibration"])==self.model["calibration"][h],"MODEL_BINDING")
        self.fits,self.choices = m["fits"],m["choices"]
        self.cuts = {}
        self.schemas = {}
        for card in self.catalog["cuts"]:
            slot = card["slot"]
            require(slot in {"complete","partial","partial-direct","replay"} and card["id"] not in self.cuts
                    and card["kind"]=="SYNTHETIC_FIXTURE" and card["sourceSchema"]==CFG["schema"],"SOURCE_CATALOG")
            source = checked(root,slot,card["id"],2<<20)
            cut = source["cut"]
            members = roster(cut["session"])
            require(source["version"]=="SNT10A-SOURCE-2" and digest(members)==digest(source["roster"])
                    and cut["phase"]==CFG["schema"] and cut["authority"]==digest(Context(RIGHTS,NOW))
                    and source["grant"]==card["grant"]==digest(RIGHTS) and source["researchExpiry"]==RIGHTS.expires
                    and cut["edition"]==card["edition"]==self.model["reference"]
                    and cut["decision"]==card["decision"] and cut["session"]==card["session"],"SOURCE_AUTHORITY")
            validate_lineage(cut)
            self.schemas[card["id"]]=source["proof"]["featureSchema"]
            self.cuts[card["id"]] = (card,Batch([cut]),members)

    def infer(self, req):
        require(set(req)=={"protocol","cut","model","horizon"} and req["protocol"]=="SNT10A-1"
                and req["model"]==self.model["id"] and req["horizon"] in self.model["horizons"]
                and req["cut"] in self.cuts,"REQUEST_BINDING")
        card,batch,members = self.cuts[req["cut"]]
        require(live(card) and live(self.model),"EXPIRED_AUTHORITY")
        started = time.perf_counter_ns()
        h = req["horizon"]
        engine = Engine(h,self.fits[h],batch)
        result = explain(engine,0,*engine.laws(0),self.choices[h])
        cut = batch.cuts[0]
        result.update(profile="MARKET_ONLY", qualification="PRIVATE_SYNTHETIC",
                      sourceDisposition="HISTORICAL_REPLAY" if card["slot"]=="replay" else "SYNTHETIC_FIXTURE",
                      indexStatus="ISSUED" if result["selected"] in result["estimates"] else "WITHHELD",
                      indexReason=None if result["selected"] in result["estimates"] else result["status"],
                      settlement=result["end"]+120*S, instrument="NIFTY_50", unit="INDEX_POINTS")
        context=Context(RIGHTS,NOW)
        ix=cut["index"]
        t=cut["decision"]
        quote=None if ix["price"] is None else evidence(context,members[-1],"OFFICIAL_INDEX",t-2*S,t-S,
                                                         dict(price=D(int(D(str(ix["price"]))*100))/100))
        require(quote is None or quote.revision==ix["revision"],"INDEX_PROOF")
        result.update(sourceGrant=card["grant"], sourceSchema=card["sourceSchema"],
                      featureSchema=self.schemas[req["cut"]], weightEdition=cut["edition"],
                      syntheticReplayClock=NOW, referenceDigest=digest(members), sourceCut=req["cut"],
                      indexObservation=dict(source=quote.source,exchange=quote.exchange,received=quote.received,
                          known=quote.durable,published=quote.published,expires=quote.expires) if quote else None)
        for i,(company,member,row) in enumerate(zip(result["companies"],members[:-1],cut["rows"],strict=True)):
            modelled = company["reason"] is None
            distribution = None
            if modelled:
                values = forecast([engine.loc[i]],[engine.scale[i]],engine.atoms[:,i],[company["anchor"]],[member.tick])
                distribution = {k:v[0].tolist() for k,v in values.items()}
            proof = event_anchor(context,member,row,cut["decision"]).quote if row["price"] is not None else None
            company.update(issuer=member.issuer,security=member.security,company=member.company,isin=member.isin,
                           unit="INR_PER_SHARE",basis=member.basis,distribution=distribution,
                           featureRevision=row["measurement"],featureWindow=row["window"],featurePublished=row["published"],
                           bookRevision=row["book"]["event"]["revision"] if row["book"] else None,
                           bookStatus=row["book"]["status"] if row["book"] else "NO_ANCHOR",
                           bookPublished=row["book"]["event"]["published"] if row["book"] else None,
                           bookExpiry=row["book"]["event"]["expires"] if row["book"] else None,
                           source=proof.source if proof else None,published=row["known"],
                           exchange=proof.exchange if proof else None, received=proof.received if proof else None,
                           sourceExpiry=proof.expires if proof else None, durableKnowledge=proof.durable if proof else None)
        require(live(card) and live(self.model),"EXPIRED_AUTHORITY")
        return dict(binding=req,result=result,inferenceNanos=time.perf_counter_ns()-started)


def serve(args):
    start = time.perf_counter_ns()
    worker = Worker(args.directory,args.pin)
    def send(value):
        sys.stdout.buffer.write(encode(value)+b"\n")
        sys.stdout.buffer.flush()
    send({"ready":args.pin,"loadingNanos":time.perf_counter_ns()-start})
    if args.prospective:
        from .prospective import inference
    bound = (9 << 20) if args.prospective else 4096
    for line in iter(lambda:sys.stdin.buffer.readline(bound+1),b""):
        try:
            if len(line)>bound or not line.endswith(b"\n"):
                break
            request = json.loads(line)
            if args.prospective and "cutBody" in request:
                send(inference(worker, request, time.perf_counter_ns()))
            else:
                send(worker.infer(request))
        except (ValueError,KeyError,PermissionError,ArithmeticError):
            send({"error":"INFERENCE_REJECTED"})


if __name__ == "__main__":
    cli = argparse.ArgumentParser()
    cli.add_argument("directory",type=Path)
    cli.add_argument("pin")
    cli.add_argument("--prospective",action="store_true")
    serve(cli.parse_args())
