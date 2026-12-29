package com.umv.app.portable

import java.io.*
import org.junit.Assert.*
import org.junit.Test

class PortableArchiveTest {
    private class Disk(val root:File):Tree {
        var revoked=false; var crash:String?=null
        private fun file(p:String):File {if(revoked) throw SecurityException("no grant");return File(root,p)}
        override fun list(dir:String)=file(dir).list()?.toSet()?:throw IOException("missing directory")
        override fun mkdir(path:String){check(file(path).mkdir())}
        override fun read(path:String)=file(path).inputStream()
        override fun create(path:String):OutputStream {
            val f=file(path);check(f.createNewFile());val stream=f.outputStream()
            if(path.endsWith(crash?:":"))return object:FilterOutputStream(stream) {
                var bytes=0
                override fun write(b:Int) { if(bytes++>=5) throw IOException("simulated provider interruption");out.write(b) }
                override fun write(b:ByteArray,off:Int,len:Int) { for(i in off until off+len)write(b[i].toInt()) }
            }
            return stream
        }
    }
    private fun fixture(test:(File,Disk,Archive,String)->Unit) {
        val tmp=kotlin.io.path.createTempDirectory("umv-portable-test-").toFile()
        try {val root=File(tmp,"Folder").also { it.mkdir() };val t=Disk(root);val a=Archive(t);val id=a.initialize();test(tmp,t,a,id)}
        finally { tmp.deleteRecursively() }
    }
    private fun fails(block:()->Unit){val failure=runCatching(block).exceptionOrNull();assertNotNull("expected read/write to be refused",failure)}
    @Test fun catalogRoundTripWithNullUnicodeAndControlCharacters() {
        val row=listOf("λ✨",null,"a \\ \" \n \t\r\u0001", "", "null", "😸")
        assertEquals(row,JsonLine.read((JsonLine.encode(row)+"\n").reader().buffered()))
        listOf("[\"bad\\x\"]\n","[null,]\n","[]tail\n","[\"unterminated\n","[null]").forEach {s->fails {JsonLine.read(s.reader().buffered())}}
    }
    @Test fun portableFixtureRestoresEveryByteAndOver101HistoricalRecords()=fixture {tmp,_,a,id->
        val media=File(tmp,"offline").also {it.writeBytes(ByteArray(10201){n->(n%241).toByte()})};val h=media.finger(MAX_BLOB)
        val b=Blob(h.sha,"jpg",h.size);val src=File(tmp,"catalog").also { f->f.bufferedWriter().use {w->for(i in 1..151)w.appendLine(JsonLine.encode(listOf("post",i.toString(),"previous/source"))) } }
        val c=a.publish(id,null,src,mapOf(b to media));assertEquals(c,a.head(id))
        val copied=File(tmp,"restored");a.copyBlob(b,copied);assertArrayEquals(media.readBytes(),copied.readBytes())
        val cat=File(tmp,"verified");a.readCatalog(c,cat);assertEquals(151,cat.readLines().size)
        assertEquals(src.readText(),cat.readText());assertEquals(c,a.publish(id,c.id,src,mapOf(b to media)))
    }
    @Test fun readableIndexIsVerifiedIdempotentAndIndependentOfRecovery()=fixture {tmp,t,a,id->
        val source=File(tmp,"catalog.jsonl")
        source.bufferedWriter().use {w->
            w.appendLine(JsonLine.encode(listOf("UMV catalog","1")))
            for((section,fields) in Catalog.sections) {
                w.appendLine(JsonLine.encode(listOf("columns",section)+fields))
                if(section=="library")w.appendLine(JsonLine.encode(listOf("library","1","url:https://example.org/a","My bookmark","example.org","LINK","https://example.org/a","1","1","0",null,null,"bookmark",null,null)))
            }
            w.appendLine(JsonLine.encode(listOf("end","1")))
        }
        val h=a.publish(id,null,source,emptyMap())
        fun index(day:String)=a.readableIndex(id,h,File(tmp,"input"),File(tmp,"readable"),day)
        t.crash=".txt";fails {index("2026-12-29")};assertEquals(h,a.head(id));t.crash=null
        val valid=index("2026-12-29");assertTrue(valid.startsWith("Browse/Index-2026-12-29-"))
        assertTrue(File(t.root,"UMV/$valid").readText().contains("[Bookmark] [Favorite] My bookmark"))
        assertEquals(valid,index("2026-12-30"));assertEquals(h,a.head(id))
    }
    @Test fun interruptedCommitLeavesLastRevisionAndRetryWorks()=fixture {tmp,t,a,id->
        val file=File(tmp,"cat").also {it.writeText("first")};val first=a.publish(id,null,file,emptyMap())
        file.writeText("second");t.crash=".commit";fails{a.publish(id,first.id,file,emptyMap())}
        assertEquals(first,a.head(id));val old=File(tmp,"old");a.readCatalog(first,old);assertEquals("first",old.readText())
        t.crash=null;val second=a.publish(id,first.id,file,emptyMap());assertEquals(first.id,second.parent);assertEquals(second,a.head(id))
    }
    @Test fun interruptedBlobWriteCanRetryWithoutOverwritingThePartialObject()=fixture {tmp,t,a,id->
        val src=File(tmp,"cat").also { it.writeText("catalog") };val f=File(tmp,"media").also { it.writeText("longer than five bytes") }
        val b=Blob(f.finger(MAX_BLOB).sha,"jpg",f.length())
        t.crash=".jpg";fails {a.publish(id,null,src,mapOf(b to f))};assertNull(a.head(id))
        t.crash=null;val c=a.publish(id,null,src,mapOf(b to f));assertEquals(c,a.head(id))
        val dir=File(t.root,"UMV/Media/${b.digest.take(2)}");assertEquals(2,dir.listFiles()!!.size);assertEquals(5,File(dir,b.key).length())
        val result=File(tmp,"copy");a.copyBlob(b,result);assertEquals(f.readText(),result.readText())
    }
    @Test fun corruptedOrMissingBlobsAndCatalogFailClosed()=fixture {tmp,t,a,id->
        val f=File(tmp,"f").also { it.writeText("real") };val b=Blob(f.finger(MAX_BLOB).sha,"bin",f.length())
        val c=a.publish(id,null,f,mapOf(b to f));val stored=File(t.root,"UMV/Media/${b.digest.take(2)}/${b.key}")
        val out=File(tmp,"out");stored.writeText("fake");fails {a.copyBlob(b,out)};stored.delete();fails {a.copyBlob(b,out)}
        File(t.root,"UMV/Catalog/${c.id}.jsonl").writeText("zero");fails {a.readCatalog(c,out)}
    }
    @Test fun wrongVaultChangedBaseAndRevokedPermissionRefuseWrites()=fixture {tmp,t,a,id->
        val f=File(tmp,"cat").also {it.writeText("one")};val first=a.publish(id,null,f,emptyMap())
        fails {a.initialize()};fails {a.head(token())};fails {a.publish(id,token(),f,emptyMap())}
        t.revoked=true;fails {a.publish(id,first.id,f,emptyMap())}
        t.revoked=false;assertEquals(first,a.head(id))
    }
    @Test fun killAfterReceiptBeforePrivatePointerIsRecoverableOnlyForAnIdenticalSuccessor()=fixture {tmp,_,a,id->
        val f=File(tmp,"catalog").also { it.writeText("one") };val first=a.publish(id,null,f,emptyMap())
        f.writeText("two");val second=a.publish(id,first.id,f,emptyMap())
        assertEquals(second,a.publish(id,first.id,f,emptyMap(),recoverIdenticalSuccessor=true))
        f.writeText("a differing local change");fails {a.publish(id,first.id,f,emptyMap(),recoverIdenticalSuccessor=true)}
        assertEquals(second,a.head(id))
    }
    @Test fun malformedReferenceAndCatalogSizesAreRejected() {
        fails {Blob("../escape","jpg",12)};fails{Blob("a".repeat(64),"../../x",2)}
        fails {Blob("a".repeat(64),"jpg",MAX_BLOB+1)}
        fails {fingerprint(ByteArrayInputStream(ByteArray(11)),limit=10)}
    }
}
