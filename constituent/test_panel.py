import copy
from dataclasses import replace
import json
import unittest
import numpy as np

from research.clock import M, S, digest
from research.labels import freeze
from research.store import read
from .panel import (FIRST, HOME, RIGHTS, NOW, COLUMNS, db, load, roster, packet, build,
                    contextual)
from .models import Panel, train, groups, fit, predict, calibrate


class Temporal(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.record = json.loads((HOME/"datasets.json").read_bytes())[0]
        cls.key = cls.record["dataset"]
        _,cls.rows,cls.truth = load("null",cls.key,False,RIGHTS,NOW)

    def test_strict_groups(self):
        f = Panel(self.rows)
        _,_,roles = f.labels("REMAINING_SESSION",self.truth)
        seen = set()
        for k,n in (("TRAIN",22),("VALIDATE",7),("CALIBRATE",8)):
            sessions = set(f.session[roles[k]])
            self.assertEqual(n,len(sessions))
            self.assertFalse(sessions & seen)
            seen |= sessions
        for kind in ("local","pooled","sector"):
            for g in groups(f,kind):
                self.assertEqual(len(set(f.entity[g]))==1,kind=="local")
                self.assertEqual(len(set(f.sector[g]))==1,kind!="pooled")

    def test_injection(self):
        r = self.rows[0]
        for patch in [dict(x=r["x"] | {"target":.5}),dict(published=r["decision"]),
                      dict(known=r["decision"]),dict(edition="future"),dict(basis="adjusted"),
                      dict(price=0),dict(measurement=None)]:
            with self.assertRaises(ValueError):
                Panel([r|patch])
        wrong = copy.deepcopy(self.truth[0])
        wrong["targets"]["M1"] = wrong["targets"]["M5"]
        with self.assertRaises(ValueError):
            Panel([r]).labels("M1",[wrong])

    def test_peer_exclusion_and_late(self):
        members = roster(FIRST)[:-1]
        packet = dict(technical=[{}]*50,points=[0]*50,weights=[.02]*50,returns=[.03]*50)
        lag = [dict(lag1=.01) for _ in members]
        packet["returns"][0] = 1
        lag[0] = dict(lag1=.9)
        def context(t):
            return contextual(0,members,lag,packet,100,t,None)
        self.assertAlmostEqual(context(99)["peerReturn"],.03)
        self.assertAlmostEqual(context(99)["peerLag"],.01)
        self.assertEqual(context(100),{})
        packet["withdrawn"] = True
        self.assertEqual(context(99),{})

    def test_membership_and_revisions(self):
        t = FIRST+32*M
        m = roster(FIRST)[0]
        q = packet(m,10000,t)
        for bad in [replace(m,until=t),replace(m,basis="ADJUSTED"),replace(m,known=t)]:
            self.assertEqual("STRUCTURAL",freeze(bad,t,"M1",[q],NOW).status)
        late = replace(q,revision="withdrawal",predecessor=q.revision,published=t,withdrawn=True)
        self.assertEqual(q,freeze(m,t,"M5",[q,late],NOW).quote)
        self.assertIsNone(freeze(m,t,"M5",[q,replace(late,published=t-1)],NOW).quote)
        self.assertIsNone(freeze(m,t,"M5",[packet(m,10000,t-5*S)],NOW).quote)

    def test_mutated_future_price(self):
        with (HOME/"null.jsonl").open() as stream:
            raw = json.loads(next(stream))
        raw["prices"][33][0] *= 2
        changed = build("null",0,raw)
        self.assertEqual(digest(self.rows[:50]),digest(changed["rows"][:50]))
        self.assertNotEqual(digest(self.truth[0]),digest(changed["labels"][0]))

    def test_heldout_mutations_and_masks(self):
        # Separate copies only. The fixture's actual evaluation labels remain unopened.
        f = Panel(self.rows)
        before = train(f,self.truth,"M1")
        r, b = copy.deepcopy(self.rows[0]),copy.deepcopy(self.truth[0])
        t = FIRST+40*1440*M
        b["decision"] = r["decision"] = t+32*M
        r.update(session=t,window=t+31*M,published=t+31*M+5*S,known=t+32*M-S)
        r["x"]["lag1"] = 999
        b["targets"]["M1"].update(value=-.9,end=t+33*M,maturity=t+35*M,direction="DOWN")
        after = train(Panel(self.rows+[r]),self.truth+[b],"M1")
        for m in (before,after):
            m["counts"].pop("FINAL")
        self.assertEqual(digest(before),digest(after))
        self.assertFalse(set(COLUMNS)&{"targets","session","revision","price","company","scenario","seed"})

    def test_missing_class_and_constant(self):
        f = Panel(self.rows)
        f.x[:] = 0
        y = np.zeros(len(f.rows))
        ids = np.arange(4000)
        m = fit(f,y,ids,"pooled")
        a = predict(f,ids[:50],"pooled",[calibrate(f,y,ids[2000:],m)])
        np.testing.assert_equal(a["probabilities"][:,1],np.ones(50))
        with self.assertRaises(ValueError):
            fit(f,y,ids[:5],"pooled")

    def test_revoke_and_expire(self):
        for rights,now in ((replace(RIGHTS,revoked=True),NOW),(RIGHTS,RIGHTS.expires)):
            with self.assertRaises(PermissionError):
                load("null",self.key,False,rights,now)
        with self.assertRaises(ValueError):
            read(db("null"),"0"*64,"final",RIGHTS,NOW)

    def test_control_sign_development_only(self):
        for record in json.loads((HOME/"datasets.json").read_bytes()):
            _,r,b = load(record["name"],record["dataset"],False,RIGHTS,NOW)
            f = Panel(r)
            y,_,roles = f.labels("M1",b)
            j = roles["TRAIN"]
            corr = np.corrcoef(f.x[j,0],y[j])[0,1]
            if record["name"]=="null":
                self.assertLess(abs(corr),.1)
            else:
                self.assertGreater(corr*(1 if record["name"]=="momentum" else -1),.4)
