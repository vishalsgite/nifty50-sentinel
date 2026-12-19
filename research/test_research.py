import unittest
import tempfile
from dataclasses import replace
from fractions import Fraction
from pathlib import Path
from copy import deepcopy

from .clock import D, M, S, digest, heads, utc, INDEX
from .basket import check, project
from .features import join
from .fixture import fixture, DAYS, load, tape, universe
from .catalogue import catalogue, allow, export
from .labels import freeze, settle
from .build import NOW, RIGHTS
from .folds import Plan, schedule, assign, fit, transform
from .store import seal, read, invalidate


class Traps(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.data = fixture(DAYS[0])
        cls.r = cls.data["revision"]
        cls.state = cls.r["state"]
        cls.members = universe(cls.state)
        cls.member = cls.members[0]
        cls.t = utc("2026-12-15T04:46:00Z")
        cls.schema = catalogue(cls.data, load("target/snt05-definitions.json"))

    def setUp(self):
        self.events = self.make()
        self.a = freeze(self.member, self.t, "M5", self.events, NOW)
        self.q = self.events[0]
        self.end = self.events[5]

    def make(self, profile="MARKET_ONLY", m=None):
        return tape(m or self.member, self.t, 0, 0, RIGHTS.expires, profile, {"basic_eps": D(6)})

    def feature(self, stream, profile="MARKET_ONLY", h="M5"):
        a = freeze(self.member, self.t, h, stream, NOW)
        return join(a, stream, NOW, profile, allow(self.schema, profile), {}, {})[0]

    def test_01_cutoff(self):
        for e in [replace(self.q, published=self.t),
                  replace(self.q, source=self.t, exchange=self.t, received=self.t, durable=self.t, published=self.t)]:
            self.assertEqual(freeze(self.member, self.t, "M1", [e], NOW).status, "NO_ANCHOR")

    def test_02_publication(self):
        self.assertEqual(check(self.r, self.t-M, NOW), "UNPUBLISHED")
        self.assertEqual(check(self.r, self.t, NOW), "AVAILABLE")
        self.assertEqual(check(self.r, self.t+M, NOW), "STALE_OR_MISALIGNED")
        self.assertEqual(self.a.quote.value["price"], 110)
        self.assertEqual(self.state["inputs"][0]["end"]["paise"], 10060)

    def test_03_calculation(self):
        r = deepcopy(self.r)
        r["state"]["inputs"][0]["technical"]["MINUTE"]["knownAt"] = "2026-12-15T04:46:01Z"
        self.assertEqual(check(r, self.t, NOW), "CALCULATION_CLOCK")

    def test_04_volume(self):
        r = deepcopy(self.r)
        r["state"]["volumeWindow"] = None
        self.assertEqual(check(r, self.t, NOW), "UNVERSIONED_WINDOW")
        status, panel = project(self.r, self.t, NOW, self.data["calculations"])
        self.assertEqual(status, "AVAILABLE")
        self.assertEqual(panel[INDEX]["basket.closingMinuteVolume"], 50*200)
        self.assertEqual(panel[self.member.listing]["5m.interval_volume"], 1000)

    def test_05_horizon(self):
        events = self.make("GMIE_SYNTHETIC")
        self.assertNotIn("gmie.company", self.feature(events, "GMIE_SYNTHETIC", "M15"))
        self.assertEqual(self.feature(events, "GMIE_SYNTHETIC")["gmie.sector"], 0)
        self.assertEqual(self.feature(events, "GMIE_SYNTHETIC")["gmie.company"], 1)

    def test_06_future_column(self):
        for col in ("direction", "simple_return", "endpoint", "firstMaturity", "gmie.company"):
            with self.assertRaises(ValueError):
                export({col: 1}, allow(self.schema, "MARKET_ONLY"))

    def test_07_restatement(self):
        events = self.make("FINANCIAL")
        f = events[3]
        restatement = replace(f, revision="restated", predecessor=f.revision, published=self.t+S,
                              value=f.value | {"metrics": {"basic_eps": D(8)}})
        self.assertEqual(self.feature(events+[restatement], "FINANCIAL")["financial.basic_eps"], 6)
        early = replace(restatement, published=self.t-1)
        self.assertEqual(self.feature(events+[early], "FINANCIAL")["financial.basic_eps"], 8)
        self.assertNotIn("financial.basic_eps", self.feature(events+[replace(early, withdrawn=True)], "FINANCIAL"))

    def test_08_reference(self):
        for m in (replace(self.member, known=self.t), replace(self.member, effective=self.t+M),
                  replace(self.member, token="future"), replace(self.member, security="successor"),
                  replace(self.member, basis="ADJUSTED"), replace(self.member, calendar="exception")):
            self.assertIsNone(freeze(m, self.t, "M1", self.events, NOW).quote)

    def boundary(self, kind, published=None):
        return replace(self.q, kind="BOUNDARY", revision="action", key="action", published=published or self.t-1,
                       value=dict(type=kind, newPerOld=D(2), effective=self.t+M))

    def test_09_action_known_later(self):
        events = self.events+[self.boundary("SPLIT", self.t+1)]
        self.assertEqual(self.a, freeze(self.member, self.t, "M5", events, NOW))
        self.assertEqual(settle(self.a, events, NOW)["status"], "STRUCTURAL")

    def test_10_late_receipt(self):
        events = self.make("GMIE_SYNTHETIC")
        events[3] = replace(events[3], published=self.t)
        self.assertNotIn("gmie.company", self.feature(events, "GMIE_SYNTHETIC"))

    def test_11_isolation(self):
        for p in ("FINANCIAL", "GMIE_SYNTHETIC"):
            self.assertEqual(self.feature(self.events), self.feature(self.make(p)))
        invalid = self.make("FINANCIAL")
        invalid[3] = replace(invalid[3], expires=NOW)
        self.assertEqual(self.feature(invalid), self.feature(self.events))
        r = deepcopy(self.r)
        r["state"]["coverage"]["direct"] = dict(count=10, originalWeight=D(".27"))
        self.assertEqual(project(self.r, self.t, NOW), project(r, self.t, NOW))

    def test_12_precision(self):
        with self.assertRaises(ValueError):
            utc("2026-12-15T04:46:00.0000001Z")
        self.assertIsNotNone(freeze(self.member, self.t, "M1", [replace(self.q, published=self.t-1)], NOW).quote)
        self.assertEqual(utc("2026-12-15T04:45:59.999999Z"), self.t-1)

    def test_13_heavyweight(self):
        r = deepcopy(self.r)
        rows = r["state"]["attribution"]["companies"]
        rows.remove(max(rows, key=lambda n: n["weight"]))
        self.assertEqual(project(r, self.t, NOW), ("PARTIAL_BASKET", {}))

    def test_14_benchmark(self):
        index = self.members[-1]
        events = self.make(m=index)
        a = freeze(index, self.t, "M5", events, NOW)
        self.assertEqual(settle(a, [replace(events[3], kind="BASKET")], NOW)["status"], "NO_ENDPOINT")
        self.assertEqual(settle(a, events+[replace(events[3], withdrawn=True, predecessor=events[3].revision,
                                                   revision="removed", published=a.end+2*S)], NOW)["status"], "NO_ENDPOINT")

    def test_15_actions(self):
        for kind in ("REBALANCE", "UNRESOLVED", "SPECIAL_DIVIDEND", "MERGER"):
            self.assertEqual(settle(self.a, self.events+[self.boundary(kind)], NOW)["status"], "STRUCTURAL")
        split = replace(self.end, value=dict(price=D(55)))
        self.assertEqual(settle(self.a, [split, self.boundary("SPLIT")], NOW)["absolute_change"], 0)
        self.assertEqual(settle(self.a, [self.end, self.boundary("ORDINARY_DIVIDEND")], NOW)["absolute_change"], D(".25"))

    def test_16_missing_and_expired(self):
        self.assertEqual(settle(self.a, [], NOW)["status"], "NO_ENDPOINT")
        with self.assertRaises(PermissionError):
            settle(self.a, [replace(self.end, expires=NOW)], NOW)
        self.assertEqual(settle(self.a, self.events, self.a.end+120*S)["status"], "PENDING")

    def test_17_endpoint(self):
        u = self.a.end
        for e in [replace(self.end, exchange=u, received=u, durable=u), replace(self.end, source=u-5*S-1),
                  replace(self.end, published=u+120*S)]:
            self.assertEqual(settle(self.a, [e], NOW)["status"], "NO_ENDPOINT")

    def test_18_segment(self):
        self.assertEqual(freeze(self.member, self.t, "REMAINING_SESSION", self.events, NOW).end,
                         utc("2026-12-15T06:45:00Z"))
        self.assertEqual(settle(self.a, self.events+[self.boundary("HALT")], NOW)["status"], "STRUCTURAL")
        self.assertEqual(freeze(self.member, self.member.end-M, "M5", self.events, NOW).status, "STRUCTURAL")


    def assignment(self, end=20, maturity=22):
        mapping, freezes = next(schedule(range(0, 140, 10), Plan()))
        records = [dict(session=0, key=i, decision=1, end=end, known=0, maturity=maturity, status="MATURE")
                   for i in range(51)]
        return assign(records, mapping, freezes)

    def test_19_overlap(self):
        self.assertEqual(self.assignment(50, 55)[0], ("TRAIN", "PURGED_OVERLAP"))

    def test_20_freeze(self):
        self.assertEqual(self.assignment(40, 50)[0], ("TRAIN", "UNMATURED_AT_FREEZE"))

    def test_21_group(self):
        self.assertEqual(set(self.assignment().values()), {("TRAIN", "MATURE")})
        for rolling in [False, True]:
            plans = list(schedule(range(14), Plan(rolling=rolling)))
            self.assertEqual(len(plans), 3)
            final = plans[-1][0]
            self.assertEqual([i for i in final if final[i] == "TRAIN"], list(range(2 if rolling else 0, 6)))
            self.assertEqual([final[i] for i in range(6, 14)], ["EMBARGO", "VALIDATE", "VALIDATE", "EMBARGO",
                                                               "CALIBRATE", "EMBARGO", "FINAL", "FINAL"])
            self.assertEqual(plans[0][0][12], "LOCKED")

    def test_22_holdout(self):
        values = {1: {"x": 1}, 2: {"x": 3}, 3: {"x": 888}}
        roles = {i: ("TRAIN" if i < 3 else "FINAL", "MATURE") for i in values}
        model = fit(values, roles, ["x"])
        self.assertEqual(model["stats"]["x"]["mean"], 2)
        self.assertEqual(transform({}, model), {"x": 0, "x.missing": True})
        values[3]["x"] = -100
        self.assertEqual(fit(values, roles, ["x"]), model)

    def test_23_holdout_label(self):
        roles = self.assignment()
        values = {i: {"x": i} for i in roles}
        roles[50] = ("FINAL", "MATURE")
        model = fit(values, roles, ["x"])
        roles[50] = ("FINAL", "NO_ENDPOINT")
        self.assertEqual(fit(values, roles, ["x"]), model)

    def test_24_revision(self):
        original = settle(self.a, self.events+[self.end], NOW)
        other = replace(self.end, predecessor=self.end.revision, revision="late",
                        value={"price": D(109)}, published=self.a.end+121*S)
        self.assertEqual(settle(self.a, self.events+[other], NOW), original)
        updated = settle(self.a, self.events+[other], NOW, original)
        self.assertEqual(updated["predecessor"], digest(original))
        self.assertEqual(updated["direction"], "DOWN")
        self.assertEqual(original["direction"], "UP")
        with self.assertRaises(ValueError):
            heads([self.end, replace(self.end, value={"price": 0})], NOW, NOW)

    def store(self, interrupt=False):
        return seal(self.path, {"grant": digest(RIGHTS), "expires": RIGHTS.expires}, {"inference": {"x": 3}},
                    RIGHTS, NOW, interrupt)

    def set_store(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.path = Path(temp.name)/"isolated.db"

    def test_25_replay(self):
        self.set_store()
        self.assertEqual(self.store(), self.store())

    def test_26_interruption(self):
        self.set_store()
        with self.assertRaises(InterruptedError):
            self.store(True)
        import sqlite3
        with sqlite3.connect(self.path) as db:
            self.assertEqual(db.execute("select count(*) from payload").fetchone(), (0,))
        db.close()
        self.assertEqual(read(self.path, self.store(), "inference", RIGHTS, NOW), {"x": 3})

    def test_27_revocation(self):
        self.set_store()
        identity = self.store()
        revoked = replace(RIGHTS, revoked=True)
        for grant in (revoked, replace(RIGHTS, population="PROSPECTIVE"), replace(RIGHTS, expires=NOW)):
            with self.assertRaises(PermissionError):
                read(self.path, identity, "inference", grant, NOW)
        self.assertEqual(invalidate(self.path, revoked, NOW), 1)
        with self.assertRaises(ValueError):
            read(self.path, identity, "inference", RIGHTS, NOW)

    def test_return_oracle(self):
        for member in (self.member, self.members[-1]):
            events = self.make(m=member)
            for h, n in zip(("M1", "M3", "M5", "M10", "M15", "M25", "M30", "M60", "REMAINING_SESSION"),
                            (1, 3, 5, 10, 15, 25, 30, 60, 119)):
                a = freeze(member, self.t, h, events, NOW)
                row = settle(a, events, NOW)
                self.assertEqual(row["end"], self.t+60_000_000*n)
                self.assertEqual(row["maturity"], row["end"]+120_000_000)
                expected = Fraction(row["endPrice"])/Fraction(row["startPrice"])-1
                self.assertLess(abs(Fraction(row["simple_return"])-expected), Fraction(1, 10**25))
                self.assertLess(abs(Fraction(row["percentage_change"])-100*expected), Fraction(1, 10**23))
                self.assertEqual(row["absolute_change"], row["endPrice"]-row["startPrice"])
        for price in ("109.989", "110.011"):
            self.assertEqual(settle(self.a, [replace(self.end, value=dict(price=D(price)))], NOW)["direction"], "NEUTRAL")


    def test_visible_basket_and_withdrawal(self):
        from .basket import visible
        successor = self.r | {"id": "replacement", "predecessor": self.r["id"], "available": "2026-12-15T04:46:00Z"}
        removal = successor | {"id": "withdrawal", "predecessor": "replacement", "state": None,
                               "available": "2026-12-15T04:46:00.000001Z"}
        chain = [removal, self.r, successor, self.r]
        self.assertEqual(visible(chain, self.t), self.r)
        self.assertEqual(visible(chain, self.t+1), successor)
        self.assertIsNone(visible(chain, self.t+2))
        with self.assertRaises(ValueError):
            visible([successor], self.t+1)

    def test_eligibility_for_surprise_and_price_sensitive_fields(self):
        events = self.make("FINANCIAL")
        f = events[3]
        metrics = dict(earnings_surprise=D(".05"), earnings_yield=D(".02"))
        v = f.value | dict(expectationKnown=f.value["release"], metrics=metrics)
        events[3] = replace(f, value=v)
        fields = self.feature(events, "FINANCIAL")
        self.assertFalse(any(k.startswith("financial.") for k in fields))
        v = v | dict(priceRevision=events[0].revision, expectationKnown=v["release"]-1)
        events[3] = replace(f, value=v, published=self.t-1)
        fields = self.feature(events, "FINANCIAL")
        self.assertEqual(fields["financial.earnings_surprise"], D(".05"))
        self.assertEqual(fields["financial.earnings_yield"], D(".02"))

    def test_freshness_and_historical_member(self):
        old = replace(self.q, source=self.t-5*S-1)
        self.assertEqual(freeze(self.member, self.t, "M5", [old], NOW).status, "NO_ANCHOR")
        self.assertEqual(freeze(self.member, self.t, "M10", [old], NOW).status, "READY")
        self.assertEqual(freeze(self.member, self.t, "M10", [replace(old, source=self.t-15*S-1)], NOW).status, "NO_ANCHOR")
        former = replace(self.member, until=self.t+2*M)
        tape = self.make(m=former)
        self.assertEqual(freeze(former, self.t, "M1", tape, NOW).status, "READY")
        self.assertEqual(freeze(former, self.t, "M3", tape, NOW).status, "STRUCTURAL")
        self.assertEqual(freeze(former, self.t+2*M, "M1", tape, NOW).status, "STRUCTURAL")


    def test_exposure_units(self):
        self.assertEqual(self.schema["panel.basketVariance"]["unit"], "points^2")
        self.assertEqual(self.schema["panel.indexCovariance"]["unit"], "fraction^2")
        self.assertEqual(self.schema["panel.meanCorrelation"]["unit"], "fraction")

    def test_metric_edition(self):
        with self.assertRaisesRegex(ValueError, "CALCULATION_EDITION"):
            project(self.r, self.t, NOW, self.data["calculations"], {})

    def test_immutable_label_revisions(self):
        self.set_store()
        original = settle(self.a, self.events, NOW)
        late = replace(self.end, predecessor=self.end.revision, revision="late",
                       value={"price": D(109)}, published=self.a.end+121*S)
        revised = settle(self.a, self.events+[late], NOW, original)
        header = {"grant": digest(RIGHTS), "expires": RIGHTS.expires}
        old = seal(self.path, header, {"evaluation": original}, RIGHTS, NOW)
        new = seal(self.path, header, {"evaluation": revised}, RIGHTS, NOW)
        self.assertNotEqual(old, new)
        self.assertEqual(read(self.path, old, "evaluation", RIGHTS, NOW)["direction"], "UP")
        self.assertEqual(read(self.path, new, "evaluation", RIGHTS, NOW)["direction"], "DOWN")
