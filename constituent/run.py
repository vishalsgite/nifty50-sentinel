"""Explicit training, blind issuance, then scoring. Pass trusted digests out of band."""
import argparse
from concurrent.futures import ProcessPoolExecutor
from hashlib import sha256
import json
from .panel import HOME, RIGHTS, NOW
from .registry import register, blind, opened, publish


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("stage", choices=("train","blind","score"))
    parser.add_argument("pin")
    args = parser.parse_args()
    if args.stage=="train":
        raw = (HOME/"datasets.json").read_bytes()
        if sha256(raw).hexdigest()!=args.pin:
            raise ValueError("UNTRUSTED_DATASETS")
        records = json.loads(raw)
    else:
        w,records = opened("train" if args.stage=="blind" else "blind",args.pin,RIGHTS,NOW)
        if args.stage=="score":
            from .evaluate import evaluate
            evaluate(records,w)
            return
    with ProcessPoolExecutor(max_workers=3) as pool:
        jobs = [pool.submit(register if args.stage=="train" else blind,r,RIGHTS,NOW) for r in records]
        result = [j.result() for j in jobs]
    print("bundle, post-commit witness",publish(args.stage,result,RIGHTS,NOW,args.pin))


if __name__=="__main__":
    main()
