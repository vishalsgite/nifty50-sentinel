import json
import copy
from dataclasses import replace
import unittest
from fractions import Fraction
import numpy as np

from research.clock import M,S,Event,digest,encode
from research.labels import freeze, settle
from .law import Law,Coupling,covariance,validate_covariance,mix
from .data import HOME,FIRST,RIGHTS,NOW,Q,CFG,roster,event,features,block
from .models import Batch
from .profiles import probe


class Mathematics(unittest.TestCase):
    def test_inclusive(self):
        for price,b in [(8123.,1.),(20000.,2.)]:
            law = Law.uniform([-3,-b,0,b,7])
            r = law.describe(price)
            self.assertEqual(r["probabilities"],[.2,.6,.2])
            self.assertEqual(r["medianLevel"],price)
            self.assertAlmostEqual(r["meanLevel"],price+.8)
            self.assertAlmostEqual(r["expectedAbsolutePoints"],(10+2*b)/5)
            with self.assertRaises(ValueError):
                law.verify(price,r|dict(probabilities=[.05,.05,.90],quantiles=[-.01]*5))
        for bad in ([-1],[np.inf],[]):
            with self.assertRaises(ValueError):
                Law.uniform(bad).describe(1)

    def test_mixture(self):
        r = mix(Law.uniform([-5,5]),Law.uniform([-1,0,1]),.25).describe(100)
        self.assertEqual(r["probabilities"],[.125,.75,.125])
        self.assertEqual(r["levels"],[95,95,100,105,105])

    def test_correlated_offset_singular(self):
        for other,expected in (([-1,1],4),([1,-1],0),([0,0],1)):
            x = np.array([[-1,1],other]).T
            c = covariance(x,np.ones(2))
            self.assertAlmostEqual(c.sum(),expected)
            self.assertAlmostEqual(np.var(x.sum(1)),expected)
        cov = covariance(np.array([[-1,-1],[-1,1],[1,-1],[1,1]]),np.ones(4))
        np.testing.assert_allclose(cov,np.eye(2))
        for c in ([[1,2],[2,1]],[[1,0],[1,1]],[[1,np.nan],[np.nan,1]]):
            with self.assertRaises(ValueError):
                validate_covariance(np.asarray(c))
        with self.assertRaises(ValueError):
            Coupling([[1,2],[0,np.nan]],3)

    def test_heavyweight_residual_covariance_and_marginals(self):
        a = np.array([[-1,1,2],[1,-1,-2],[0,0,0.]])
        joint = Coupling(a,7)
        for j in range(3):
            np.testing.assert_equal(np.sort(joint.product[:,j]),np.repeat(np.sort(a[:,j]),16))
        law,ind,diag = joint.project(np.array([.02,-.02]),np.array([.1,.1]),np.array([80.,20.]))
        self.assertAlmostEqual(law.describe(100)["meanPoints"],1.2)
        self.assertAlmostEqual(diag["independentVariance"],(64+4+4)*2/3)
        self.assertAlmostEqual(law.describe(100)["variancePoints"],diag["variance"])
        self.assertNotEqual(diag["crossTerm"],0)
        self.assertAlmostEqual(ind.describe(100)["meanPoints"],1.2)

    def test_exact_weight_identity(self):
        for moves in ([2,-1],[-2,1],[3,-2],[0,0]):
            q = [4,6]
            price = [200,50]
            base = sum(x*y for x,y in zip(q,price))
            weight = [Fraction(x*y,base) for x,y in zip(q,price)]
            weighted = sum(w*Fraction(m,p) for w,m,p in zip(weight,moves,price))
            change = sum(a*b for a,b in zip(q,moves))
            self.assertEqual(weighted*base/10,Fraction(change,10))
        self.assertEqual(len(Q),50)


class Temporal(unittest.TestCase):
    def test_source_mutation(self):
        for name in CFG["seeds"]:
            def first(suffix):
                with (HOME/(name+suffix+".jsonl")).open() as f:
                    return json.loads(next(f))
            original,changed = first(""),first("-mutated")
            self.assertNotEqual(original["prices"][33][0],changed["prices"][33][0])
            a,b = features(name,0,original),features(name,0,changed)
            self.assertEqual(encode(a[0]),encode(b[0]))
            self.assertNotEqual(encode(a[1]),encode(b[1]))

    def test_temporal(self):
        record = json.loads((HOME/"datasets.json").read_bytes())[0]
        cuts,y = block(record,"calibration")
        batch = Batch(cuts)
        self.assertLess(batch.full.sum(),batch.direct.sum())
        self.assertTrue(any(c["boundary"] for c in cuts))
        self.assertTrue(any(c["rows"][49]["missing"] for c in cuts))
        bad = copy.deepcopy(y)
        bad[0]["M5"] = bad[0]["M15"]
        with self.assertRaises(ValueError):
            batch.aligned("M5",bad,NOW)
        with self.assertRaises(ValueError):
            batch.aligned("M5",y,cuts[0]["decision"]+7*M)
        for key,value in (("edition","wrong"),("identity","former"),("known",cuts[0]["decision"])):
            altered = copy.deepcopy(cuts[0])
            altered["rows"][0][key] = value
            with self.assertRaises(ValueError):
                Batch([altered])
        with self.assertRaises(PermissionError):
            block(record,"calibration",now=RIGHTS.expires)

    def test_actions_and_divisor_boundary(self):
        t = FIRST+32*M
        m = roster(FIRST)[0]
        anchor = freeze(m,t,"M5",[event(m,t,10000)],NOW)
        end = event(m,t+5*M,5000)
        split = Event("action","split",digest(m),"BOUNDARY",t-12*S,t-11*S,t-10*S,t-9*S,t-8*S,
                      RIGHTS.expires,dict(type="SPLIT",effective=t+M,newPerOld=2))
        self.assertEqual(settle(anchor,[end,split],NOW)["absolute_change"],0)
        for crossing in ("REBALANCE","DIVISOR","SPECIAL_DIVIDEND","UNRESOLVED"):
            unknown = replace(split,value=split.value|dict(type=crossing))
            self.assertEqual(settle(anchor,[end,unknown],NOW)["status"],"STRUCTURAL")
        late = replace(split,published=t)
        self.assertEqual(settle(anchor,[end,late],NOW)["status"],"STRUCTURAL")

    def test_enrichment(self):
        m = roster(FIRST)[0]
        t = FIRST+32*M
        a = freeze(m,t,"M5",[event(m,t,10000)],NOW)
        def make(k,kind,value):
            return Event(k,k,digest(m),kind,t-12*S,t-11*S,t-10*S,t-9*S,t-8*S,RIGHTS.expires,value)
        filing = make("f","FILING",dict(period=t-100*S,release=t-15*S,basis="CONSOLIDATED_INR",
                      version="SNT05-1",expectationKnown=t-20*S,original=True,metrics={"earnings_surprise":2}))
        gm = make("g","GMIE",dict(scope="company",target=m.company,status="QUALIFIED",root="event",
                                  decision=t,horizon="M5"))
        sector = make("s","GMIE",gm.value|dict(scope="sector",target=m.sector))
        def get(events):
            return probe(a,events,"COMBINED",RIGHTS,NOW)["inputs"]
        probe1 = get([filing,gm,sector])
        self.assertEqual(probe1["GMIE_SYNTHETIC"]["values"],{"gmie.company":1,"gmie.sector":0})
        self.assertEqual(probe1["FINANCIAL"]["values"],{"financial.earnings_surprise":2})
        for change in (dict(release=t+1),dict(expectationKnown=t-15*S)):
            self.assertFalse(get([replace(filing,value=filing.value|change)])["FINANCIAL"]["values"])
        for change in (dict(target="wrong"),dict(horizon="M1")):
            self.assertFalse(get([replace(gm,value=gm.value|change)])["GMIE_SYNTHETIC"]["values"])
        for events in ([],[replace(gm,published=t)],[gm,replace(gm,withdrawn=True,predecessor="g",
                       revision="g2",published=t-1)]):
            self.assertFalse(get(events)["GMIE_SYNTHETIC"]["values"])
        self.assertEqual(probe(a,[filing,gm],"MARKET_ONLY",RIGHTS,NOW)["inputs"],{})
        self.assertFalse(probe(a,[filing,gm],"COMBINED",RIGHTS,NOW)["eligibleForTraining"])
        with self.assertRaises(PermissionError):
            probe(a,[gm],"GMIE_SYNTHETIC",replace(RIGHTS,revoked=True),NOW)
        self.assertEqual(get([gm,replace(gm,revision="duplicate")])["GMIE_SYNTHETIC"]["status"],"WITHHELD")
