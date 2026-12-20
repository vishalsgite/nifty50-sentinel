import copy
from dataclasses import replace
import json
import random
import unittest
from unittest.mock import patch

from constituent import panel as previous
from . import data as d
from .admission import Population


class Temporal(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.ctx = d.Context(d.RIGHTS,d.NOW)
        cls.m = d.roster(d.FIRST)[0]
        cls.t = d.FIRST+32*d.M
        with (d.HOME/"exact.jsonl").open() as f:
            cls.raw = json.loads(next(f))
        cls.rows = d.features("exact",0,cls.raw,cls.ctx)
        cls.cut = cls.rows[0]
        cls.a = d.event_anchor(cls.ctx,cls.m,cls.cut["rows"][0],cls.t)

    def test_book(self):
        fields,trail = d.book(self.ctx,self.a,random.Random(1),False)
        e = trail["event"]
        self.assertEqual(len(fields),2)
        for expiry in (e.source-1,self.t-1,d.NOW):
            bad = d.evidence(self.ctx,self.m,"BOOK",e.source,e.published,e.value,expires=expiry)
            self.assertFalse(d.book_features(self.ctx,self.a,bad)[0])
        late = d.evidence(self.ctx,self.m,"BOOK",e.source,self.t,e.value)
        for bad in (late,replace(e,identity="other"),replace(e,withdrawn=True),
                    previous.book(self.a,random.Random(1),False)[1]):
            self.assertFalse(d.book_features(self.ctx,self.a,bad)[0])
        for ctx in (d.Context(previous.RIGHTS,d.NOW),d.Context(d.RIGHTS,self.t-1),
                    d.Context(replace(d.RIGHTS,revoked=True),d.NOW),d.Context(d.RIGHTS,e.source-1)):
            with self.assertRaises(PermissionError):
                d.book_features(ctx,self.a,e)

    def test_hidden_and_future_regenerated(self):
        for path in d.CFG["seeds"]:
            def read(suffix):
                with (d.HOME/(path+suffix+".jsonl")).open() as f:
                    return d.features(path,0,json.loads(next(f)),self.ctx)
            a,b,c = read(""),read("-hidden"),read("-mutate")
            self.assertEqual(d.encode(a),d.encode(b))
            self.assertEqual(d.encode(a[0]),d.encode(c[0]))
            self.assertNotEqual(d.digest(a[1]),d.digest(c[1]))
            self.assertTrue(all("vsIndex" not in r["x"] for r in a[0]["rows"]))

    def test_endpoint_packets(self):
        m = d.roster(d.FIRST)[50]
        for n in (26,31):
            at = d.FIRST+n*d.M-2*d.S
            good = d.evidence(self.ctx,m,"OFFICIAL_INDEX",at,at+1_000_000,dict(price=10))
            self.assertIsNotNone(d.qualified(self.ctx,m,good,n,self.t)[0])
            for e in (None,replace(good,identity="other"),
                      d.evidence(self.ctx,m,good.kind,at,self.t,good.value),
                      d.evidence(self.ctx,m,good.kind,at,at+3,good.value,True),
                      d.evidence(self.ctx,m,good.kind,at-1,at+3,good.value)):
                self.assertIsNone(d.qualified(self.ctx,m,e,n,self.t)[0])

    def test_admission(self):
        batch = Population([self.cut],"train")
        y = d.targets(self.raw,self.cut,d.NOW,self.ctx)
        result = batch.admit("M1",[y],"train")
        self.assertEqual(y["M1"]["codes"][0],"MATURE")
        self.assertNotIn(0,result.ids)
        self.assertEqual(y["M1"]["codes"][5],"NO_ENDPOINT")
        self.assertEqual(y["M3"]["codes"][5],"MATURE")
        self.assertIn(4,result.ids)
        self.assertIsNotNone(y["M1"]["index"])
        self.assertFalse(batch.direct[0])
        for role in ("calibration","validation","final"):
            with self.assertRaises(ValueError):
                batch.admit("M1",[y],role)
        for bad in [dict(binding="other"),dict(h="M15"),dict(edition="future")]:
            with self.assertRaises(ValueError):
                batch.admit("M1",[{"M1":y["M1"]|bad}],"train")

    def test_pending_and_independent_availability(self):
        c = self.rows[1]
        pin = d.digest(c)
        y = d.targets(self.raw,c,c["decision"]+7*d.M,self.ctx)
        self.assertEqual(set(y["M5"]["codes"]),{"PENDING"})
        y = d.targets(self.raw,c,d.NOW,self.ctx)
        self.assertTrue(Population([c],"train").full[0])
        self.assertEqual(y["M5"]["codes"][-1],"NO_ENDPOINT")
        self.assertIsNone(y["M5"]["index"])
        self.assertEqual(y["M5"]["codes"][4],"MATURE")
        self.assertEqual(d.digest(c),pin)
        for flag,expected in (("LATE_OUTCOME","LATE"),("INVALID_AUTHORITY","INVALID_AUTHORITY"),
                              ("WITHDRAWN","WITHDRAWN"),("STALE","STALE")):
            with patch.object(d,"issue",return_value=flag):
                self.assertEqual(d.targets(self.raw,c,d.NOW,self.ctx)["M5"]["codes"][-1],expected)

    def test_replay_authority(self):
        altered = copy.deepcopy(self.cut)
        altered["rows"][0]["x"]["quote.spread"] = -4
        with self.assertRaises(ValueError):
            Population([altered],"train")
        with self.assertRaises(ValueError):
            Population([self.cut|dict(authority="foreign")],"train")
