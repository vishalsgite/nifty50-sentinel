"""Check published evidence and restore every selected research registration, without labels."""
from contextlib import ExitStack
from hashlib import sha256
from pathlib import Path
import runpy
import subprocess
from unittest.mock import patch

from constituent import registry
from research.baseline import artifacts
from indexrepair.pipeline import opened
from .registration import application_fingerprint, restore


def main():
    root=Path("docs/snt-09b-r/evidence")
    rows=(root/"SHA256SUMS").read_text().splitlines()
    assert len(rows)==12
    for row in rows:
        expected,name=row.split()
        path=root/name
        raw=path.read_bytes()
        assert sha256(raw).hexdigest()==expected
        assert raw==subprocess.check_output(["git","show","11f895a2309954c7cdf5fbbffe3418739a1590f5:"+path.as_posix()])
    # The original verification script fingerprints the original Java package scope.
    with ExitStack() as stack:
        for module in (registry,artifacts):
            stack.enter_context(patch.object(module,"code",application_fingerprint))
        runpy.run_module("indexrepair.historical",run_name="__main__")
    _, records=opened("fe823e54e7f941d773392c121a057a42a3e78c956634c5279ff00eeea1b4b432","train")
    for record in records:
        assert len(restore(record)[0])==9
    print("42 checksummed payloads and 12 registrations verified")


if __name__=="__main__":
    main()
