"""Run shipping DDL against Linux SQLite. Not an Android or SAF provider test."""
import re
import sqlite3
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2] / "app/src/main/java/com/umv/app"
DB = (ROOT / "tracking/TrackingStore.kt").read_text()
VAULT = (ROOT / "VaultStore.kt").read_text()


def sqls(text):
    return [a or b for a, b in re.findall(r'db\.execSQL\((?:"""([\s\S]*?)"""|"([^"\n]+)")\)', text)]


class PortableMigration(unittest.TestCase):
    def test_used_v1_tracking_upgrades_without_refetch_or_network_consent(self):
        with sqlite3.connect(":memory:") as c:
            c.execute("PRAGMA foreign_keys=ON")
            for sql in sqls(DB.split("override fun onCreate")[1].split("addPolicies(db)")[0]):
                c.execute(sql)
            c.execute("INSERT INTO account(id,handle,feed,auto,alerts,rev,baseline,etag,modified,status,checked,attempted,wait_until) VALUES(37,'artist','https://photo.example/feed',1,1,7,1,'e','m','old',19,17,400)")
            c.execute("INSERT INTO account(id,handle) VALUES(93,'friend')")
            c.execute("INSERT INTO post VALUES(15,37,'https://old.example/feed','old','Before',NULL,1,1)")
            cur = c.execute("SELECT * FROM account ORDER BY id").fetchall()
            cols = c.execute("SELECT * FROM account").description
            policy = DB.split("private fun addPolicies")[1].split("private inline fun")[0]
            columns = re.findall(r'"([^"]+)"', policy.split("listOf(")[1].split('))\n')[0])
            for col in columns:
                c.execute('ALTER TABLE account ADD COLUMN ' + col)
            for sql in sqls(policy):
                if '$column' not in sql:
                    c.execute(sql)
            self.assertEqual(cur, c.execute("SELECT "+",".join(x[0] for x in cols)+" FROM account ORDER BY id").fetchall())
            self.assertEqual(c.execute("SELECT id,slot,interval_min,auto_save,save_ready,consent_epoch FROM account ORDER BY id").fetchall(),[(37,0,60,0,0,0),(93,1,60,0,0,0)])
            self.assertEqual(c.execute("SELECT id,owner,unread,pending FROM post").fetchall(),[(15,37,1,1)])
            self.assertEqual(c.execute("SELECT count(*) FROM photo_work").fetchone(),(0,))
            self.assertEqual(c.execute("PRAGMA foreign_key_check").fetchall(),[])
            with self.assertRaises(sqlite3.IntegrityError):
                c.execute("UPDATE account SET slot=0 WHERE id=93")

    def test_used_v1_media_survives_both_shipping_additive_upgrades(self):
        with tempfile.TemporaryDirectory() as tmp, sqlite3.connect(":memory:") as c:
            image = Path(tmp)/"fixture"; image.write_bytes(b"fixture")
            c.execute("CREATE TABLE media(id INTEGER PRIMARY KEY,identity TEXT NOT NULL UNIQUE,title TEXT NOT NULL,source TEXT NOT NULL,kind TEXT NOT NULL,url TEXT,file TEXT,added INTEGER NOT NULL,favorite INTEGER NOT NULL DEFAULT 0,viewed INTEGER NOT NULL DEFAULT 0)")
            c.execute("INSERT INTO media VALUES(17,'fixture','Old title','Local','IMAGE',NULL,?,33,1,1)",(str(image),))
            was = c.execute("SELECT * FROM media").fetchone()
            for sql in sqls(VAULT.split("override fun onUpgrade")[1].split("private data class Row")[0]):
                c.execute(sql)
            for sql in sqls(VAULT.split("private fun createPhotoReceipts")[1].split("override fun onUpgrade")[0]):
                c.execute(sql)
            self.assertEqual(c.execute("SELECT * FROM media").fetchone(),was+(None,None))
            self.assertEqual(c.execute("SELECT count(*) FROM feed_photo_receipts").fetchone(),(0,))
            self.assertEqual(image.read_bytes(),b"fixture")
