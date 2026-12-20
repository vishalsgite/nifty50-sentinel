"""Focused checks against a locally installed, verified synthetic catalog."""
from hashlib import sha256
import json
import os
from pathlib import Path
import shutil
import tempfile
import unittest

from .worker import Worker
from research.clock import encode


@unittest.skipUnless(os.environ.get("SENTINEL_TEST_FORECAST_INSTALLATION"),"requires sealed synthetic fixture")
class TestWorker(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.root=Path(os.environ["SENTINEL_TEST_FORECAST_INSTALLATION"])
        cls.pin=sha256((cls.root/"catalog.json").read_bytes()).hexdigest()
        cls.worker=Worker(cls.root,cls.pin)
        cls.request=dict(protocol="SNT10A-1",cut=next(iter(cls.worker.cuts)),model=cls.worker.model["id"],horizon="M1")

    def test_request_is_bound(self):
        for change in (dict(horizon="M2"),dict(model="a"*64),dict(cut="b"*64),dict(protocol="v0"),
                       dict(features={"lag1":0})):
            with self.assertRaises(ValueError):
                self.worker.infer(self.request|change)

    def test_corrupted_model_is_refused(self):
        with tempfile.TemporaryDirectory() as folder:
            root=Path(folder)
            shutil.copy(self.root/"catalog.json",root)
            (root/"model.json").write_bytes(b"{}")
            with self.assertRaisesRegex(ValueError,"ARTIFACT_CHECKSUM"):
                Worker(root,self.pin)

    def test_unapproved_schema_and_expiry_are_refused(self):
        for patch in (dict(schema="UNAPPROVED"),dict(expires="2000-01-01T00:00:00+00:00")):
            with tempfile.TemporaryDirectory() as folder:
                root=Path(folder)
                data=json.loads((self.root/"catalog.json").read_bytes())
                data["model"].update(patch)
                blob=encode(data)
                (root/"catalog.json").write_bytes(blob)
                with self.assertRaisesRegex(ValueError,"MODEL_POLICY"):
                    Worker(root,sha256(blob).hexdigest())

    def test_partial_sources_keep_typed_missingness(self):
        partial=next(card["id"] for card,_,_ in self.worker.cuts.values() if card["slot"]=="partial")
        output=self.worker.infer(self.request|dict(cut=partial))["result"]
        self.assertEqual(output["indexReason"],"INDEX_UNAVAILABLE")
        self.assertEqual(output["modeledCount"],49)
        self.assertEqual(sum(row["bookStatus"]=="INVALID_AUTHORITY" for row in output["companies"]),49)
        self.assertEqual(sum(row["reason"]=="MISSING" for row in output["companies"]),1)
