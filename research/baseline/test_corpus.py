import json
import unittest
from .corpus import make_session, history, members, quote, VERSION, utc, M
from pathlib import Path


class Corpus(unittest.TestCase):
    def test_truncate_after_decision(self):
        with Path("target/08b-momentum.jsonl").open() as f:
            raw = json.loads(f.readline())
        self.assertEqual(raw["version"], VERSION)
        a = make_session("momentum", 0, raw)
        for row in raw["prices"][33:]:
            for i, price in enumerate(row):
                row[i] = price+10000
        b = make_session("momentum", 0, raw)
        first, changed = a["rows"][0], b["rows"][0]
        self.assertNotEqual(first["outcomes"], changed["outcomes"])
        self.assertEqual(first["features"], changed["features"])
        self.assertEqual(first["context"], changed["context"])
        self.assertEqual(len(first["features"]), 51)
        self.assertEqual(a["rows"][2]["status"], "PARTIAL")
        self.assertGreater(a["rows"][2]["lostWeight"], 0)
        self.assertEqual(a["rows"][4]["context"], {})
        self.assertEqual(a["rows"][7]["context"], {})

    def test_no_fake_lag(self):
        start = utc("2026-12-01T03:45:00Z")
        m = members(start, start+160*M)[0]
        qs = [quote(m, 10000+i, start+(1+i)*M, False) for i in range(6)]
        self.assertIn("lag1", history(qs, start+6*M))
        self.assertFalse(history(qs[1:], start+6*M))
        self.assertFalse(history(qs, start+7*M))
        self.assertFalse(history(qs, start+5*M))
