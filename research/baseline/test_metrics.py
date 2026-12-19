import unittest
import math
import numpy as np
from .metrics import score, skill, paired


class Metrics(unittest.TestCase):
    def test_hand(self):
        y = np.array([-1., 0., 1.])/100
        c = np.arange(3)
        p = np.array([[.8, .1, .1], [.2, .6, .2], [.6, .2, .2]])
        q = np.tile([-.02, -.005, 0., .005, .02], (3, 1))
        out, _ = score(y, c, np.full(3, 100.), np.zeros(3), p, q, 4)
        for key, expected in dict(mae=2/3, rmse=math.sqrt(2/3), brier=(.06+.24+1.04)/3,
                                  logLoss=-math.log(.8*.6*.2)/3, accuracy=2/3, balanced=2/3,
                                  coverage=.75, medianAbsoluteReturn=.01, meanAbsoluteReturn=.02/3,
                                  wis=(.013+.003+.013)/7.5).items():
            self.assertAlmostEqual(out[key], expected, msg=key)
        self.assertEqual(out["confusion"], [[1,0,0,0],[0,1,0,0],[1,0,0,0]])
        self.assertEqual(out["intervals"]["80"]["coverage"], 1/3)
        self.assertEqual(out["intervals"]["90"]["coverage"], 1.)
        self.assertEqual(out["precision"]["DOWN"], .5)
        self.assertAlmostEqual(out["calibration"]["DOWN"]["ece"], 1/3)
        self.assertIsNone(skill(.1, 0))
        self.assertAlmostEqual(skill(.3, .4), .25)

    def test_scalar_reference(self):
        rng = np.random.default_rng(832)
        y, f, price = rng.normal(0,.01,100), rng.normal(0,.01,100), rng.uniform(80,310,100)
        p = rng.dirichlet([.3, .7, .2], 100)
        c = rng.integers(0, 3, 100)
        q = np.sort(rng.normal(0,.012,(100,5)), axis=1)
        out, losses = score(y,c,price,f,p,q,100)
        quantile = [0.]*5
        for i in range(len(y)):
            b = sum((float(pr)-(k == c[i]))**2 for k, pr in enumerate(p[i]))
            w = .5*abs(y[i]-q[i][2])
            for j, weight in [(0, .05), (1, .10)]:
                l, r = q[i][j], q[i][4-j]
                w += weight*(r-l)+abs(y[i]-min(max(y[i],l),r))
            for j, level in enumerate((.05,.10,.50,.90,.95)):
                quantile[j] += (level-float(y[i] < q[i][j]))*(y[i]-q[i][j])/len(y)
            np.testing.assert_allclose(losses[i], [b, abs(price[i]*y[i]-price[i]*f[i]), w/2.5],
                                       rtol=0, atol=1e-12)
        np.testing.assert_allclose(out["pinball"], quantile, rtol=0, atol=1e-12)

    def test_fail_closed(self):
        y = np.array([0.])
        q = np.zeros((1,5))
        p = np.array([[0., 1., 0.]])
        def run(price=1., prob=p, quantiles=q):
            return score(y, np.array([1]), np.array([price]), y, prob, quantiles, 1)[0]
        self.assertIsNone(run()["balanced"])
        for invalid in ([1,1,1], [-.1,.7,.4], [np.nan,.5,.5]):
            with self.assertRaises(ValueError):
                run(prob=np.array([invalid]))
        with self.assertRaises(ValueError):
            run(quantiles=np.array([[0,1,0,1,2]]))
        with self.assertRaises(ValueError):
            run(price=0)
        block = paired([1,1,2,2], np.zeros((4,3)), np.ones((4,3)), 100)
        self.assertEqual(block["sessions"], 2)
        self.assertEqual(block["byBlock"]["5"]["oneSidedBrierLower"], 1.)
