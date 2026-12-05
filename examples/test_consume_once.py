"""上海如静知华信息科技有限公司 · 验证目标库断点、重放和事务回滚。"""
import sqlite3
import unittest
from consume_once import apply_batch,setup_target
from initial_target import accept_initial,check_delta


class TargetTest(unittest.TestCase):
    def test_snapshot_stages_then_switches_atomically_and_resumes(self):
        db=sqlite3.connect(":memory:")
        self.addCleanup(db.close);setup_target(db)
        def envelope(receipt,applied,last,items,complete=False):
            return {"progress":{"runId":"r","cutoff":9,"applied":applied,"complete":complete},
                    "receipt":receipt,"lastPage":last,"items":[{"domain":"SUP","code":c,"eventId":n} for c,n in items]}
        def take(page):
            accept_initial(db,"upstream","SUP","sub",page)
        one=envelope("page1",0,False,[("A",7)])
        take(one);take(one)
        self.assertEqual(0,db.execute("SELECT COUNT(*) FROM golden").fetchone()[0])
        with self.assertRaises(ValueError):
            check_delta(db,"upstream","SUP","sub",0)
        with self.assertRaises(ValueError):
            take(envelope("bad",1,True,[("B",8),("C",10)]))
        self.assertEqual(1,db.execute("SELECT COUNT(*) FROM initial_stage").fetchone()[0])
        last=envelope("page2",1,True,[("B",6)])
        take(last);take(last);take(envelope(None,2,True,[],True))
        self.assertEqual(0,db.execute("SELECT COUNT(*) FROM initial_stage").fetchone()[0])
        self.assertEqual(2,db.execute("SELECT COUNT(*) FROM golden").fetchone()[0])
        check_delta(db,"upstream","SUP","sub",9)
        with self.assertRaises(ValueError):
            check_delta(db,"upstream","SUP","sub",10)
        with self.assertRaises(ValueError):
            check_delta(db,"upstream","SUP","someone.else",9)
        apply_batch(db,"upstream","SUP",[{"domain":"SUP","code":"B","eventId":10}])
        check_delta(db,"upstream","SUP","sub",10)

    def test_new_target_cannot_skip_initial_pages_or_replace_existing_domain(self):
        db=sqlite3.connect(":memory:");self.addCleanup(db.close);setup_target(db)
        args=(db,"hub","ORG","recv")
        with self.assertRaises(ValueError):
            accept_initial(*args,{"progress":{"runId":"id","cutoff":47,"applied":1,"complete":True}})
        with self.assertRaises(ValueError):
            accept_initial(*args,{"progress":{"runId":"id","cutoff":47,"applied":1,"complete":False},"items":[],"receipt":"p"})
        apply_batch(db,"hub","ORG",[{"domain":"ORG","code":"A","eventId":1}])
        with self.assertRaises(ValueError):
            accept_initial(*args,{"progress":{"runId":"id","cutoff":47,"applied":0,"complete":False},"items":[],"receipt":"first"})
        self.assertEqual(1,db.execute("SELECT COUNT(*) FROM golden").fetchone()[0])

    def test_replay_does_not_duplicate_or_overwrite_newer_state(self):
        db = sqlite3.connect(":memory:")
        self.addCleanup(db.close)
        def apply(seq):
            apply_batch(db, "upstream", "SUP", [{"code": "S1", "domain": "SUP", "eventId": n} for n in seq])
        apply([2, 4])
        apply([2, 4])
        self.assertEqual(2, db.execute("SELECT COUNT(*) FROM processed").fetchone()[0])
        apply([1])
        self.assertEqual(4, db.execute("SELECT event_id FROM golden").fetchone()[0])

    def test_bad_second_record_rolls_back_first(self):
        db = sqlite3.connect(":memory:")
        self.addCleanup(db.close)
        with self.assertRaises(ValueError):
            apply_batch(db, "upstream", "SUP", [{"code": "S1", "domain": s, "eventId": i} for i,s in enumerate(["SUP","ORG"],1)])
        for table in ("processed","golden"):
            self.assertEqual(0, db.execute("SELECT COUNT(*) FROM "+table).fetchone()[0])
