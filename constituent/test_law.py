import unittest
from types import SimpleNamespace
import numpy as np
from research.baseline.models import raw
from research.baseline.metrics import valid
from .law import forecast, verify, winners


class LawTest(unittest.TestCase):
    def test_historical_heads(self):
        x = np.zeros((2, 8))
        x[:, 0] = x[:, 5] = [-.01, .01]
        frame = SimpleNamespace(x=x, columns=[], unit="INR/share")
        for kind in ("ew", "ar", "persistence"):
            point, p, _ = raw({"kind": kind, "global": {"median": 0, "p": [.3, .3, .4]},
                               "unit": frame.unit, "columns": [], "slope": 1, "intercept": 0}, frame)
            np.testing.assert_equal(p[0], p[1])
            self.assertLess(point[0], point[1])
            law = forecast(point, [1, 1], [-.001, 0, .001], [100, 100], [.01, .01])
            np.testing.assert_equal(law["probabilities"], [[1., 0., 0.], [0., 0., 1.]])

    def test_counterexample(self):
        p = np.array([[.05, .05, .90]])
        q = np.array([[-.03, -.02, -.01, -.006, -.005]])
        valid(p, q)
        args = ([0], [1], q[0], [100], [.01])
        bad = forecast(*args) | dict(probabilities=p, quantiles=q)
        with self.assertRaisesRegex(ValueError, "INCONSISTENT"):
            verify(bad, *args)

    def test_tick_floor_inverse_and_asymmetry(self):
        law = forecast([0]*2, [1]*2, [-.002, -.001, 0, .001, .01], [10, 1000], [.01]*2)
        np.testing.assert_equal(law["probabilities"], [[.2, .6, .2], [.4, .2, .4]])
        np.testing.assert_equal(law["quantiles"][0], [-.002, -.002, 0, .01, .01])
        self.assertAlmostEqual(law["meanPrice"][0], 10.016)
        self.assertAlmostEqual(law["expectedAbsoluteMove"][0], .028)
        self.assertEqual(law["medianPrice"][0], 10)
        for a in ([-1, 0], [1, 0], [np.nan], []):
            with self.assertRaises(ValueError):
                forecast([0], [1], a, [10], [.01])

    def test_separate_references(self):
        loss = {k: np.array([v]) for k, v in zip("abcd", ([1,2,2], [2,1,2], [2,2,1], [1,4,4]))}
        pick = winners(loss, list("abc"), ["d"])
        self.assertEqual(pick["reference"], dict(brier="a", mae="b", wis="c"))
        self.assertEqual(pick["selected"], "a")
