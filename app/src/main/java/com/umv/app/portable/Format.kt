package com.umv.app.portable

import java.io.BufferedReader
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.UUID

/** Only generated components reach a Tree. No raw URI, database path or catalog-controlled path. */
internal interface Tree {
    fun refresh() {}
    fun stamp(path:String):String? = null
    fun list(dir: String): Set<String>
    fun mkdir(path: String)
    fun read(path: String): InputStream
    /** Exclusive creation, with exact requested name; never truncate a document, even on retry. */
    fun create(path: String): OutputStream
}
internal val hex64 = Regex("[0-9a-f]{64}")
private val uuid = Regex("[a-f0-9]{32}")
internal const val MAX_BLOB = 512L * 1024 * 1024
internal const val MAX_CATALOG = 64L * 1024 * 1024
internal fun need(b: Boolean, reason: String) { if (!b) throw IOException(reason) }
internal fun token() = UUID.randomUUID().toString().replace("-", "")
internal data class Finger(val size: Long, val sha: String)
internal data class Blob(val digest: String, val ext: String, val size: Long) {
    init { need(hex64.matches(digest) && ext in EXT && size in 1..MAX_BLOB, "Invalid media reference") }
    val key get() = "$digest.$ext"
    companion object { val EXT = setOf("jpg","png","gif","webp","avif","heic","mp4","webm","mov","mkv","bin") }
}
internal fun fingerprint(input: InputStream, out: OutputStream? = null, limit: Long): Finger {
    val h=MessageDigest.getInstance("SHA-256"); val buf=ByteArray(65536); var bytes=0L
    input.use { i ->
        while (true) {
            val n=i.read(buf)
            if(n<0) break
            need(n>0 && n<=limit-bytes,"File exceeds the supported size or provider stopped responding")
            h.update(buf,0,n); out?.write(buf,0,n); bytes+=n
        }
    }
    return Finger(bytes,h.digest().joinToString("") { "%02x".format(it.toInt() and 255) })
}
internal fun File.finger(max: Long) = fingerprint(inputStream(),limit=max)

/** Restricted JSON Lines: one flat JSON array of strings/null per line. No executable/object syntax. */
internal object JsonLine {
    private const val MAX_LINE=256*1024
    fun encode(parts: List<String?>): String = buildString {
        append('[')
        parts.forEachIndexed { index,s ->
            if(index>0) append(',')
            if(s==null) append("null") else {
                append('"')
                for(ch in s) when(ch) {
                    '"' -> append("\\\"")
                    '\\' -> append("\\\\")
                    '\n' -> append("\\n")
                    '\r' -> append("\\r")
                    '\t' -> append("\\t")
                    else -> if(ch<' ' || ch.isSurrogate()) append("\\u"+ch.code.toString(16).padStart(4,'0')) else append(ch)
                }
                append('"')
            }
        }
        append(']')
        need(length<=MAX_LINE,"A catalog entry is too long")
    }
    fun read(r: BufferedReader): List<String?>? {
        val s=StringBuilder()
        while(true) {
            val ch=r.read()
            if(ch<0) { if(s.isEmpty()) return null; throw IOException("Incomplete catalog line") }
            if(ch==10) break
            need(s.length<MAX_LINE,"A catalog line is too long");s.append(ch.toChar())
        }
        var p=0
        fun take(): Char { need(p<s.length,"Invalid catalog line");return s[p++] }
        need(take()=='[',"Invalid catalog line")
        val out=mutableListOf<String?>()
        while(true) {
            if(p<s.length && s[p]==']') { p++;break }
            if(out.isNotEmpty()) need(take()==',',"Invalid catalog separator")
            if(p<s.length && s[p]=='n') { need(s.substring(p).startsWith("null"),"Invalid catalog value");p+=4;out+=null }
            else {
                need(take()=='"',"Invalid catalog string")
                out+=buildString {
                    while(true) {
                        val c=take()
                        if(c=='"') break
                        need(c>=' ',"Invalid control character")
                        if(c!='\\') append(c) else when(val e=take()) {
                            '"','\\','/' -> append(e)
                            'n' -> append('\n');'r' -> append('\r');'t' -> append('\t')
                            'b' -> append('\b');'f' -> append('\u000c')
                            'u' -> {
                                need(p+4<=s.length,"Invalid JSON escape")
                                val value=s.substring(p,p+4);need(value.all { it in "0123456789ABCDEFabcdef" },"Invalid JSON escape")
                                append(value.toInt(16).toChar());p+=4
                            }
                            else -> throw IOException("Invalid JSON escape")
                        }
                    }
                }
            }
            need(out.size<=64,"Too many catalog fields")
        }
        need(p==s.length,"Trailing catalog data");return out
    }
}

/** Immutable Catalog + append-last receipt. No mutable HEAD and no rename required from a provider. */
internal class AccessCache {
    private val records=object: LinkedHashMap<String,Pair<String,String>>(128,.75f,true) {
        override fun removeEldestEntry(eldest:MutableMap.MutableEntry<String,Pair<String,String>>?)=size>4096
    }
    @Synchronized fun get(path:String,stamp:String?)=if(stamp==null)null else records[path]?.takeIf { it.first==stamp }?.second
    @Synchronized fun put(path:String,stamp:String?,value:String) { if(stamp!=null)records[path]=stamp to value }
}
internal class Archive(private val tree: Tree, private val cache:AccessCache?=null) {
    data class Commit(val id:String,val parent:String?,val catalog:Finger)
    companion object { const val ROOT="UMV"; const val MARK="UMV/Vault.umv"; const val MEDIA="UMV/Media"; const val CAT="UMV/Catalog";const val LOG="UMV/Commits";const val BROWSE="UMV/Browse" }
    private fun small(path:String):String {
        val bytes=java.io.ByteArrayOutputStream()
        fingerprint(tree.read(path),bytes,1024);return bytes.toString("UTF-8")
    }
    private fun writeSmall(path:String,text:String) {
        tree.create(path).use { it.write(text.toByteArray(Charsets.UTF_8)) };need(small(path)==text,"Folder did not retain a complete receipt")
    }
    fun initialize():String {
        need(ROOT !in tree.list(""),"This folder already contains UMV. Open its vault, or choose another empty destination.")
        tree.mkdir(ROOT)
        val id=token();writeSmall(MARK,"UMV/1\n$id\n")
        listOf(MEDIA,CAT,LOG,BROWSE).forEach(tree::mkdir)
        writeSmall("$ROOT/README.txt","UMV portable vault, version 1\n\nMedia: saved photos and videos.\nCatalog: searchable, versioned JSON Lines with titles, bookmarks, favorites, following, and download history.\nCommits: verified recovery receipts.\nBrowse: optional human-readable index. In Storage, tap Write readable index for titles, links and the actual saved-file paths.\n\nIn UMV, open Storage > Open or reconnect existing vault to restore. Keep these folders together. No passwords or login sessions are stored here.\n")
        return id
    }
    fun identity():String {
        val s=small(MARK).split('\n')
        need(s.size==3 && s[0]=="UMV/1" && uuid.matches(s[1]) && s[2].isEmpty(),"Not a supported UMV vault")
        return s[1]
    }
    private fun commit(name:String,vault:String):Commit? {
        if(!name.endsWith(".commit") || !uuid.matches(name.removeSuffix(".commit"))) return null
        // Only incomplete receipts missing the end marker may be ignored. Never silently skip I/O/permission errors.
        val path="$LOG/$name";val stamp=tree.stamp(path)
        val text=cache?.get(path,stamp)?:small(path)
        val s=text.split('\n')
        if(s.size!=8 || s[6]!="END" || s[7]!="") { need("END" !in s,"Invalid committed receipt");return null }
        need(s[0]=="UMV-COMMIT/1" && s[1]==vault && s[2]+".commit"==name && (s[3]=="-" || uuid.matches(s[3])) && hex64.matches(s[5]),"Invalid vault receipt")
        val size=s[4].toLongOrNull()
        need(size!=null && size in 1..MAX_CATALOG,"Invalid catalog size")
        cache?.put(path,stamp,text)
        return Commit(s[2],s[3].takeUnless { it=="-" },Finger(size!!,s[5]))
    }
    fun head(vault:String):Commit? {
        tree.refresh()
        need(identity()==vault,"The selected folder belongs to a different vault")
        val names=tree.list(LOG);need(names.size<=50000,"Too many receipts to verify")
        val all=names.mapNotNull { commit(it,vault) }.associateBy { it.id }
        if(all.isEmpty()) return null
        val parents=all.values.mapNotNull { it.parent }.toSet()
        val heads=all.keys-parents
        need(heads.size==1,"External vault has competing writers; no data was overwritten")
        val head=all.getValue(heads.single());var n:Commit?=head;var walked=0
        while(n!=null) { walked++;need(walked<=all.size,"Invalid receipt history");val parent=n.parent
            n=if(parent==null) null else all[parent]?:throw IOException("External vault history is incomplete") }
        need(walked==all.size,"External vault history diverged");return head
    }
    private fun findBlob(b:Blob,allowCache:Boolean=true):String? {
        val bucket="$MEDIA/"+b.digest.take(2)
        if(b.digest.take(2) !in tree.list(MEDIA)) return null
        val ext=b.ext
        val names=tree.list(bucket)
        // A provider crash may have left the canonical name partly written. Retain it and try a verified alternate copy.
        val namesForHash=names.filter { it==b.key || (it.startsWith(b.digest+"-") && it.endsWith(".$ext") &&
            uuid.matches(it.removePrefix(b.digest+"-").removeSuffix(".$ext"))) }.sorted()
        need(namesForHash.size<=64,"Too many conflicting copies of a media file")
        for(name in namesForHash) {
            val path="$bucket/$name";val stamp=tree.stamp(path);val expected=b.digest+":"+b.size
            if(allowCache && cache?.get(path,stamp)==expected)return path
            if(fingerprint(tree.read(path),limit=MAX_BLOB)==Finger(b.size,b.digest)) {
                cache?.put(path,stamp,expected);return path
            }
        }
        return null
    }
    private fun putBlob(b:Blob,f:File) {
        val prefix=b.digest.take(2);val bucket="$MEDIA/$prefix"
        if(findBlob(b)!=null) return
        if(prefix !in tree.list(MEDIA)) tree.mkdir(bucket)
        val name=if(b.key !in tree.list(bucket)) b.key else "${b.digest}-${token()}.${b.ext}"
        val written=tree.create("$bucket/$name").use { fingerprint(f.inputStream(),it,MAX_BLOB) }
        need(written==Finger(b.size,b.digest),"Local media changed during copying")
        need(fingerprint(tree.read("$bucket/$name"),limit=MAX_BLOB)==written,"Provider did not retain the full media file")
        cache?.put("$bucket/$name",tree.stamp("$bucket/$name"),b.digest+":"+b.size)
    }
    fun publish(vault:String,previous:String?,catalog:File,blobs:Map<Blob,File>,recoverIdenticalSuccessor:Boolean=false):Commit {
        val before=head(vault);val f=catalog.finger(MAX_CATALOG)
        // The phone can lose power AFTER a receipt became durable but BEFORE the private pointer advanced.
        // Only adopt one direct, byte-identical successor after rereading the catalog and its objects.
        val recover=recoverIdenticalSuccessor && previous!=null && before?.parent==previous && before.catalog==f
        need(before?.id==previous || recover,"Vault changed elsewhere; this copy has not been uploaded")
        blobs.forEach { (b,src)->putBlob(b,src) }
        if(before?.catalog==f) { need(fingerprint(tree.read("$CAT/${before.id}.jsonl"),limit=MAX_CATALOG)==f,"Stored catalog is damaged");return before }
        val id=token();val cat="$CAT/$id.jsonl"
        need(tree.create(cat).use { fingerprint(catalog.inputStream(),it,MAX_CATALOG) }==f,"Catalog write interrupted")
        need(fingerprint(tree.read(cat),limit=MAX_CATALOG)==f,"Provider did not retain the full catalog")
        need(head(vault)?.id==previous,"Another writer changed the vault during sync")
        writeSmall("$LOG/$id.commit","UMV-COMMIT/1\n$vault\n$id\n${previous?:"-"}\n${f.size}\n${f.sha}\nEND\n")
        val ret=head(vault);need(ret?.id==id,"External vault changed during commit");return ret!!
    }
    fun readCatalog(h:Commit,to:File) {
        need(to.outputStream().use { fingerprint(tree.read("$CAT/${h.id}.jsonl"),it,h.catalog.size) }==h.catalog,"Catalog integrity check failed")
    }
    /** Human convenience only. Never used as evidence of a committed recovery revision. */
    fun readableIndex(vault:String,h:Commit,catalog:File,index:File,day:String):String {
        need(day.matches(Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}")) && head(vault)?.id==h.id,"External vault changed before indexing")
        readCatalog(h,catalog)
        Catalog.writeReadable(catalog,index,h.id) { b->
            (findBlob(b)?:throw IOException("A saved file is no longer available")).removePrefix("$ROOT/")
        }
        val expected=index.finger(MAX_CATALOG)
        if("Browse" !in tree.list(ROOT))tree.mkdir(BROWSE)
        val suffix="-${h.id}.txt"
        val candidates=tree.list(BROWSE).filter {it.startsWith("Index-") && it.endsWith(suffix) && it.matches(Regex("[A-Za-z0-9.-]{1,110}"))}.sorted()
        need(candidates.size<=32,"Too many incomplete indexes; choose a new vault folder")
        val existing=candidates.firstOrNull { fingerprint(tree.read("$BROWSE/$it"),limit=MAX_CATALOG)==expected }
        val name=existing?:("Index-"+day+"-"+token().take(8)+suffix)
        if(existing==null) {
            need(tree.create("$BROWSE/$name").use {fingerprint(index.inputStream(),it,MAX_CATALOG)}==expected,"Index write interrupted")
            need(fingerprint(tree.read("$BROWSE/$name"),limit=MAX_CATALOG)==expected,"Index readback failed")
        }
        need(head(vault)?.id==h.id,"Vault changed while indexing; write a fresh index")
        return "Browse/$name"
    }
    fun copyBlob(b:Blob,to:File) {
        val path=findBlob(b,false)?:throw IOException("Saved media is missing or damaged; nothing was restored")
        need(to.outputStream().use { fingerprint(tree.read(path),it,b.size) }==Finger(b.size,b.digest),"Media changed during restore")
    }
}
