"""Execute the shipping keyset statement and index on synthetic Linux SQLite, not an Android result."""
from pathlib import Path
import re
import sqlite3
import unittest

ROOT = Path(__file__).resolve().parents[2]
SOURCE = (ROOT / "app/src/main/java/com/umv/app/tracking/TrackingStore.kt").read_text()
READ = re.search(r'db.rawQuery\("(SELECT id,title,url,unread FROM post[^"]+)"', SOURCE).group(1)
CURSOR = re.search(r'else "( AND id<\?)".also', SOURCE).group(1)
INDEX = re.search(r'db.execSQL\("(CREATE INDEX post_page[^"]+)"', SOURCE).group(1)


class SourcePages(unittest.TestCase):
    def test_coverage_boundaries_no_duplicate_rows_or_source_leaks(self):
        for n in (0, 1, 99, 100, 101, 211, 5000):
            with self.subTest(size=n), sqlite3.connect(":memory:") as db:
                db.execute("CREATE TABLE post(id INTEGER PRIMARY KEY, owner INTEGER, source TEXT, title TEXT, url TEXT, unread INTEGER)")
                db.execute(INDEX)
                db.executemany("INSERT INTO post(owner,source,title,unread) VALUES(?,?,?,0)",
                               ((owner, source, str(i)) for i in range(1,n+1) for owner,source in
                                ((1,"old"),(1,"feed"),(2,"feed"))))
                gathered, cursor = [], None
                while True:
                    sql = READ.replace("$cursor", CURSOR if cursor is not None else "")
                    args = (1,"feed",cursor,100) if cursor is not None else (1,"feed",100)
                    plan = str(db.execute("EXPLAIN QUERY PLAN "+sql,args).fetchall())
                    self.assertIn("post_page",plan);self.assertNotIn("TEMP B-TREE",plan)
                    rows = db.execute(sql,args).fetchall()
                    if not rows:break
                    gathered.extend(rows);cursor=rows[-1][0]
                self.assertEqual([r[1] for r in gathered],list(map(str,range(n,0,-1))))
                self.assertEqual(len({r[0] for r in gathered}),n)
