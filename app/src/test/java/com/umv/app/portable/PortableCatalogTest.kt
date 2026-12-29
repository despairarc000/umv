package com.umv.app.portable

import java.io.File
import org.junit.Assert.*
import org.junit.Test

class PortableCatalogTest {
    private fun runCatalog(overrides:Map<String,String?> = emptyMap(),work:(File)->Unit) {
        val local=File.createTempFile("umv-fixture-", ".jsonl")
        try {
            val digest="1".repeat(64)
            local.bufferedWriter().use { w->
                fun line(vararg cells:String?) {w.appendLine(JsonLine.encode(cells.asList()))}
                line("UMV catalog","1");var count=0
                fun row(k:String,vararg v:String?) {
                    val col=Catalog.sections.getValue(k);val clean=v.mapIndexed { i,s->if(k+".${col[i]}" in overrides)overrides[k+".${col[i]}"] else s }
                    w.appendLine(JsonLine.encode(listOf(k)+clean));count++
                }
                Catalog.sections.forEach { (k,cols)->
                    w.appendLine(JsonLine.encode(listOf("columns",k)+cols))
                    when(k) {
                        "library"-> {
                            row(k,"5","url:https://example.org/album","Starred","example.org","LINK","https://example.org/album","100","1","1",null,null,"bookmark",null,null)
                            row(k,"6","file:$digest","Portrait","Local","IMAGE",null,"101","0","0","image/png","30","saved",digest,"png")
                        }
                        "following"->row(k,"7","test_account","https://feeds.example.org/current","1","1","1","Last check","1","1","0","720","1","Saved")
                        "posts"->for(i in 1..151)row(k,i.toString(),"7","https://feeds.example.org/"+if(i%2==0)"old" else "current","item:$i","Title $i","https://example.org/posts/$i",if(i==151)"1" else "0")
                        "saved_photo_receipts"->row(k,"feed-$digest","6",digest)
                        "download_history"->row(k,"feed-$digest","7","https://feeds.example.org/current","image/png","Portrait","saved","111","Saved","6")
                    }
                }
                line("end",count.toString())
            };work(local)
        } finally {local.delete()}
    }
    @Test fun allHistoricSourcesAndDisplayStateAreRepresented()=runCatalog {f->
        val names=mutableMapOf<String,Int>();val sources=mutableSetOf<String>();var unread=0
        val total=Catalog.visit(f) {s,v->names[s]=(names[s]?:0)+1
            if(s=="posts"){sources+=v.getValue("source")!!;if(v["unread"]=="1")unread++}
            if(s=="library" && v["storage"]=="bookmark"){assertEquals("1",v["favorite"]);assertEquals("1",v["viewed"])}
            if(s=="following"){assertEquals("720",v["interval_min"]);assertEquals("1",v["auto_save"])}
        }
        assertEquals(156,total);assertEquals(151,names["posts"]);assertEquals(2,sources.size);assertEquals(1,unread)
    }
    @Test fun maliciousAndUnsupportedCatalogsFailBeforeImport() {
        val variants=listOf(mapOf("following.interval_min" to "11"), mapOf("following.feed" to "https://feeds.example.org/f?%74oken=bad"),
            mapOf("posts.url" to "file:///data/private"),mapOf("following.handle" to "../../bad"),mapOf("library.extension" to "../../else"),
            mapOf("saved_photo_receipts.op_key" to "https://bad"),mapOf("download_history.state" to "run-shell"),
            mapOf("library.title" to "https://host.test/path#access_token=s"))
        for(over in variants) runCatalog(over) {f->assertTrue(over.keys.toString(),runCatching {Catalog.visit(f){_,_->}}.isFailure)}
    }
    @Test fun readableIndexUsesActualSavedPathsNotDevicePathsOrHtml()=runCatalog { f->
        val out=File.createTempFile("umv-read-index-",".txt")
        try {
            val rev="b".repeat(32)
            Catalog.writeReadable(f,out,rev){ b -> "Media/${b.digest.take(2)}/${b.digest}-recovered.${b.ext}" }
            val text=out.readText()
            assertTrue(text.contains("[Bookmark] [Favorite] Starred\n  Link: https://example.org/album"))
            assertTrue(text.contains("[Photo] Portrait\n  File: Media/11/"+"1".repeat(64)+"-recovered.png"))
            assertTrue(text.contains("[Post] test_account: Title 151"));assertTrue(text.endsWith("END • revision $rev\n"))
            assertFalse(text.contains("file:///"));assertFalse(text.contains("feed-"+"1".repeat(64)))
        } finally { out.delete() }
    }
    @Test fun publisherKeyAndFeedMustAgreeAndFormatOneRemainsReadable() {
        val feed="https://feeds.example.org/current"
        val p=com.umv.app.tracking.PublisherSources.profile(feed)!!
        runCatalog(mapOf("following.handle" to p.key)) { f->
            assertEquals(156,Catalog.visit(f){_,_->})
            val out=File.createTempFile("umv-publisher-index-",".txt")
            try { Catalog.writeReadable(f,out,"b".repeat(32)){ "Media/file.png" }
                assertTrue(out.readText().contains("[Following] feeds.example.org"));assertFalse(out.readText().contains(p.key))
            } finally { out.delete() }
        }
        runCatalog(mapOf("following.handle" to p.key,"following.feed" to "https://other.example/feed")) { f->
            assertTrue(runCatching{Catalog.visit(f){_,_->}}.isFailure)
        }
    }
    @Test fun truncatedAndReorderedSchemaRejected()=runCatalog { f->
        val original=f.readText();f.writeText(original.substringBeforeLast("[\"end\""));assertTrue(runCatching{Catalog.visit(f){_,_->}}.isFailure)
        f.writeText(original.replaceFirst("\"identity\",\"title\"","\"title\",\"identity\""));assertTrue(runCatching{Catalog.visit(f){_,_->}}.isFailure)
    }
}
