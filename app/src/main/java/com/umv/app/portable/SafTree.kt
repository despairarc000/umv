package com.umv.app.portable

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract as D
import android.provider.DocumentsContract.Document as Doc
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** Ordinary user-selected document tree, not Android/data. No broad file permission or filesystem path translation. */
internal class SafTree(private val ctx:Context,private val tree:Uri):Tree {
    private val cr=ctx.contentResolver
    private val rootId=D.getTreeDocumentId(tree)
    private fun doc(id:String)=D.buildDocumentUriUsingTree(tree,id)
    private data class Node(val id:String,val name:String,val dir:Boolean,val flags:Int,val length:Long?,val modified:Long?)
    private val root:Node by lazy { stat(doc(rootId)) }
    private val dirs=mutableMapOf<String,String>()
    private fun stat(uri:Uri):Node {
        val cols=arrayOf(Doc.COLUMN_DOCUMENT_ID,Doc.COLUMN_DISPLAY_NAME,Doc.COLUMN_MIME_TYPE,Doc.COLUMN_FLAGS,Doc.COLUMN_SIZE,Doc.COLUMN_LAST_MODIFIED)
        val c=cr.query(uri,cols,null,null,null)?:throw IOException("The storage provider is unavailable")
        return c.use { need(it.moveToFirst(),"The selected folder is unavailable");Node(it.getString(0),it.getString(1),it.getString(2)==Doc.MIME_TYPE_DIR,it.getInt(3),if(it.isNull(4))null else it.getLong(4),if(it.isNull(5))null else it.getLong(5)) }
    }
    fun writable():Boolean = cr.persistedUriPermissions.any { it.uri==tree && it.isReadPermission && it.isWritePermission } &&
        root.dir && root.flags and Doc.FLAG_DIR_SUPPORTS_CREATE!=0
    private val listing=mutableMapOf<String,Map<String,Node>>()
    override fun refresh() {listing.clear();dirs.clear()}
    private fun children(id:String):Map<String,Node> = listing.getOrPut(id) {
        val uri=D.buildChildDocumentsUriUsingTree(tree,id);val cols=arrayOf(Doc.COLUMN_DOCUMENT_ID,Doc.COLUMN_DISPLAY_NAME,Doc.COLUMN_MIME_TYPE,Doc.COLUMN_FLAGS,Doc.COLUMN_SIZE,Doc.COLUMN_LAST_MODIFIED)
        val c=cr.query(uri,cols,null,null,null)?:throw IOException("Folder cannot be listed")
        c.use {
            val out=HashMap<String,Node>()
            while(it.moveToNext()) {
                need(out.size<100000,"Folder contains too many entries")
                val n=Node(it.getString(0),it.getString(1),it.getString(2)==Doc.MIME_TYPE_DIR,it.getInt(3),if(it.isNull(4))null else it.getLong(4),if(it.isNull(5))null else it.getLong(5))
                need(out.put(n.name,n)==null,"Ambiguous duplicate document name in selected folder")
            }
            need(!it.extras.getBoolean(D.EXTRA_LOADING,false),"Storage provider is still loading; try again")
            out
        }
    }
    private fun directory(path:String):String {
        if(path=="")return rootId
        if(root.name==Archive.ROOT && path==Archive.ROOT) return rootId
        return dirs.getOrPut(path) {
            val name=path.substringAfterLast('/');val p=path.substringBeforeLast('/',"")
            val n=children(directory(p))[name];need(n?.dir==true,"Required vault folder is missing");n!!.id
        }
    }
    override fun list(dir:String):Set<String> {
        if(dir=="" && root.name==Archive.ROOT)return setOf(Archive.ROOT)
        return children(directory(dir)).keys
    }
    private fun make(path:String,mime:String):Node {
        val name=path.substringAfterLast('/');val parent=path.substringBeforeLast('/',"")
        need(name.isNotEmpty() && name!="." && name!=".." && name.all { it.isLetterOrDigit() || it in "._-" },"Invalid managed document name")
        val p=directory(parent);need(name !in children(p),"An existing document was not overwritten")
        val uri=D.createDocument(cr,doc(p),mime,name)?:throw IOException("Provider refused document creation")
        listing.remove(p)
        return stat(uri).also { need(it.name==name && it.dir==(mime==Doc.MIME_TYPE_DIR),"Provider did not preserve the requested name") }
    }
    override fun mkdir(path:String) { val n=make(path,Doc.MIME_TYPE_DIR);dirs[path]=n.id }
    override fun stamp(path:String):String? {
        val n=children(directory(path.substringBeforeLast('/',"")))[path.substringAfterLast('/')]?:return null
        if(n.length==null || n.length<0 || n.modified==null || n.modified<=0)return null
        return n.id+":"+n.length+":"+n.modified
    }
    override fun read(path:String):InputStream {
        val n=children(directory(path.substringBeforeLast('/',"")))[path.substringAfterLast('/')]
        need(n!=null && !n.dir,"Vault document is missing")
        return cr.openInputStream(doc(n!!.id))?:throw IOException("Vault document cannot be opened")
    }
    override fun create(path:String):OutputStream {
        val mime=when(path.substringAfterLast('.')) {
            "jpg"->"image/jpeg";"png"->"image/png";"gif"->"image/gif";"webp"->"image/webp";"avif"->"image/avif";"heic"->"image/heic"
            "mp4"->"video/mp4";"webm"->"video/webm";"mov"->"video/quicktime";"mkv"->"video/x-matroska"
            "txt"->"text/plain"
            else->android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(path.substringAfterLast('.'))?:"application/octet-stream"
        }
        val n=make(path,mime)
        return cr.openOutputStream(doc(n.id),"w")?:throw IOException("Selected folder is not writable")
    }
}
