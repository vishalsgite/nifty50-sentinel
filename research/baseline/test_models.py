"""Development-only adversarial checks. Never read the final labels."""
from dataclasses import replace
import json
from copy import deepcopy
import unittest
from unittest.mock import patch
import numpy as np

from ..clock import INDEX, digest
from .artifacts import validate_source
from .corpus import ASOF, HOME, RIGHTS, load, MARKET
from .forecast import output
from .frames import Frame, Truth, arrays, roles, SESSIONS
from .models import fit, predict
from .train import register


class ModelControls(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.sources = json.loads((HOME/"corpus.json").read_bytes())
        cls.rows = load("null", cls.sources[0]["dataset"], "development", labels=True)[1]

    def test_holdout_cannot_select(self):
        base = register(self.rows, INDEX, "M5")
        # Add adversarial sentinel data on a date excluded from all development input.
        extra = deepcopy(self.rows[-1])
        extra.update(session=SESSIONS[-1], decision=SESSIONS[-1]+32*60000000)
        extra["features"][INDEX]["lag1"] = 9000
        extra["outcomes"][INDEX]["M5"].update(value=99999, direction="UP")
        self.assertEqual(digest(base), digest(register(self.rows+[extra], INDEX, "M5")))
        extra["outcomes"][INDEX]["M5"].update(value=-.99, direction="DOWN")
        extra["context"]["variance"] = float("inf")
        self.assertEqual(base, register(self.rows+[extra], INDEX, "M5"))

    def test_no_signal_and_signed_recovery(self):
        for source in self.sources:
            name = source["scenario"]
            rows = load(name, source["dataset"], "development", labels=True)[1]
            frame, y, records = arrays(rows, INDEX, "M1", "G1")
            indices = roles(records, False)["TRAIN"]
            slope = fit("ar", frame, y, indices)["slope"]
            if name == "null":
                self.assertLess(abs(slope), .30)
            elif name == "momentum":
                self.assertGreater(slope, .30)
            else:
                self.assertLess(slope, -.30)

    def test_stale_schema_units_and_lag(self):
        frame, y, records = arrays(self.rows, INDEX, "M15", "G2")
        train = roles(records, False)["TRAIN"]
        model = fit("ridge_logit", frame, y, train)
        test = frame.subset(train[:5])
        with self.assertRaises(ValueError):
            predict(model, replace(test, unit="INR/share"))
        with self.assertRaises(ValueError):
            predict(model, replace(test, columns=test.columns[::-1]))
        with self.assertRaises(ValueError):
            output(model, replace(test, price=np.zeros(5)))
        test.x[0, 0] = np.nan
        test.price[1] = np.nan
        self.assertEqual(output(model, test)["status"][:2], ["INSUFFICIENT_HISTORY", "NO_ANCHOR"])
        with self.assertRaises(ValueError):
            fit("ar", frame, y, train[:5])

    def test_singular_and_missing_class(self):
        t = np.arange(50)
        x = np.ones((50, len(MARKET)))
        frame = Frame(x, MARKET, np.ones(50), t, t, "points")
        truth = Truth(np.zeros(50), np.ones(50, dtype=int))
        for kind in ("ridge_logit", "zero", "ar", "conditional"):
            model = fit(kind, frame, truth, t)
            point, p, q, _ = predict(model, frame)
            self.assertTrue((p > 0).all())
            np.testing.assert_allclose(p.sum(axis=1), 1, rtol=0, atol=1e-12)
            self.assertTrue((np.diff(q, axis=1) >= 0).all())

    def test_development_only_group_and_maturity(self):
        _, _, records = arrays(self.rows, INDEX, "M5", "G1")
        for rolling in (True, False):
            assignment = roles(records, rolling)
            self.assertEqual(len(assignment["FINAL"]), 0)
            self.assertEqual(set(records[i]["session"] for i in assignment["CALIBRATE"]), set(SESSIONS[23:27]))
            self.assertEqual(set(records[i]["session"] for i in assignment["TRAIN"]),
                             set(SESSIONS[6 if rolling else 0:16]))
            change = deepcopy(records)
            change[100]["maturity"] = SESSIONS[17]
            change[101]["end"] = SESSIONS[17]
            self.assertFalse(set(roles(change, rolling)["TRAIN"]) & {100, 101})

    def test_grant_and_schema(self):
        dataset = self.sources[0]["dataset"]
        with self.assertRaises(PermissionError):
            validate_source("null", dataset, replace(RIGHTS, revoked=True), ASOF)
        with self.assertRaises(PermissionError):
            validate_source("null", dataset, RIGHTS, RIGHTS.expires)
        with self.assertRaises(ValueError):
            validate_source("null", "f"*64, RIGHTS, ASOF)
        with patch("research.baseline.artifacts.SCHEMA", "wrong"), self.assertRaises(ValueError):
            validate_source("null", dataset, RIGHTS, ASOF)

    def test_optional_profiles(self):
        for k in ("G7", "G8"):
            with self.assertRaises(PermissionError):
                arrays(self.rows, INDEX, "M1", k)

    def test_deterministic_registration_and_read(self):
        from .artifacts import save
        from .forecast import pinned
        key = save(register(self.rows, INDEX, "M1"))
        self.assertEqual(key, save(register(self.rows, INDEX, "M1")))
        self.assertEqual(pinned(key)["horizon"], "M1")
        with self.assertRaises(ValueError):
            pinned("../forbidden")

    def test_feature_injection(self):
        changed = deepcopy(self.rows[:1])
        changed[0]["features"][INDEX]["direction"] = 1
        with self.assertRaises(ValueError):
            arrays(changed, INDEX, "M5", "G1")
        changed = deepcopy(self.rows[:1])
        changed[0]["published"] = changed[0]["decision"]
        self.assertTrue(np.isnan(arrays(changed, INDEX, "M5", "G3")[0].x[:, len(MARKET):]).all())
