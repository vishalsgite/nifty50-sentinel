"""Regression controls for the SNT-08A handoff. Never use this panel for model fitting."""
import unittest
from dataclasses import replace
from . import test_research as oracle
from .bridge import exercise
from .clock import D, S, HORIZONS
from .fixture import DAYS, tape
from .labels import freeze, settle
from .build import NOW, RIGHTS


class Boundary(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        oracle.Traps.setUpClass()
        cls.case = oracle.Traps()
        cls.case.setUp()

    def test_book(self):
        c = self.case
        events = c.make()
        e = events[1]
        x = c.feature(events)
        self.assertEqual(x["quote.spread"], D(".02"))
        self.assertEqual(x["quote.imbalance"], D(5)/95)
        for patch in (dict(bid=110, ask=110), dict(bid=112), dict(bid=0), dict(bid=-1),
                      dict(ask=None), dict(ask=D("NaN")), dict(bids=-1), dict(asks=0),
                      dict(asks=0, bids=0), dict(bids=True), dict(asks=1.5), dict(asks=None)):
            with self.subTest(patch=patch):
                events[1] = replace(e, value=e.value | patch)
                self.assertEqual(c.feature(events), {k: v for k, v in x.items() if k not in
                                                      ("quote.spread", "quote.imbalance")})
        for late in (replace(e, source=c.t-5*S-1), replace(e, published=c.t)):
            events[1] = late
            self.assertNotIn("quote.spread", c.feature(events))
            self.assertNotIn("quote.imbalance", c.feature(events))

    def test_old_shortcut(self):
        recovered = dict.fromkeys(HORIZONS, 0)
        for d, _ in enumerate(DAYS):
            for i, m in enumerate(self.case.members):
                stream = tape(m, self.case.t, i, d, RIGHTS.expires, "MARKET_ONLY", {})
                for h, n in HORIZONS.items():
                    a = freeze(m, self.case.t, h, stream, NOW)
                    actual = settle(a, stream, NOW)["direction"]
                    position = int(a.quote.value["price"])-(3150 if i == 50 else 110)
                    recovered[h] += actual == ("DOWN", "NEUTRAL", "UP")[(position+n) % 3]
        self.assertEqual(recovered, dict.fromkeys(HORIZONS, 714))

    def test_missing_index_volume(self):
        from copy import deepcopy
        from .basket import project
        revision = deepcopy(self.case.r)
        revision["state"]["attribution"]["basket"]["volume"] = None
        _, fields = project(revision, self.case.t, NOW)
        self.assertNotIn("basket.closingMinuteVolume", fields["NIFTY_50"])
        self.assertEqual(exercise(revision, self.case.t)["matured"], 51)

    def test_pipe(self):
        result = exercise(self.case.r, self.case.t)
        self.assertEqual((result["matured"], result["negative"]), (51, 51))
