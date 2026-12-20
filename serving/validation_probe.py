"""Produce a private response for the Java regression using the actual frozen worker."""
from hashlib import sha256
from pathlib import Path
import sys

from research.clock import encode
from .worker import Worker


def main(root, output):
    pin=sha256((root/"catalog.json").read_bytes()).hexdigest()
    worker=Worker(root,pin)
    cut=next(card for card in worker.catalog["cuts"] if card["slot"]=="complete")
    model=worker.catalog["model"]
    request=dict(protocol="SNT10A-1",cut=cut["id"],model=model["id"],horizon="M1")
    output.write_bytes(encode(dict(response=worker.infer(request),request=request,card=cut,model=model,pin=pin,directory=str(root.resolve()))))


if __name__=="__main__":
    main(*(Path(arg) for arg in sys.argv[1:]))
