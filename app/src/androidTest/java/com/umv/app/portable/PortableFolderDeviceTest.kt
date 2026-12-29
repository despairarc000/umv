package com.umv.app.portable

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.DocumentsContract
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.result.contract.ActivityResultContracts
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.umv.app.ImportStatus
import com.umv.app.MainActivity
import com.umv.app.VaultStore
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Opt-in blank hosted emulator only; creates its own synthetic folder, never an existing user's tree. */
@RunWith(AndroidJUnit4::class)
class PortableFolderDeviceTest {
    private val inst get()=InstrumentationRegistry.getInstrumentation()
    private fun clickSystem(label:String) {
        val end=SystemClock.elapsedRealtime()+20000
        do {
            val root=inst.uiAutomation.rootInActiveWindow
            if(root!=null && root.packageName?.toString() in setOf("com.android.documentsui","com.google.android.documentsui","android")) {
                for(candidate in root.findAccessibilityNodeInfosByText(label)) {
                    if(!candidate.text?.toString().orEmpty().equals(label,true))continue
                    var node:AccessibilityNodeInfo?=candidate
                    while(node!=null) {
                        if(node.isVisibleToUser && node.isClickable && node.isEnabled && node.performAction(AccessibilityNodeInfo.ACTION_CLICK))return
                        node=node.parent
                    }
                }
            }
            SystemClock.sleep(100)
        }while(SystemClock.elapsedRealtime()<end)
        error("System folder picker did not offer $label")
    }
    @Test fun realTreeGrantExternalBytesRevokeAndRegrant() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("umvDisposable")=="true" &&
            Build.VERSION.SDK_INT>=26 && Build.HARDWARE in listOf("goldfish","ranchu"))
        val ctx=inst.targetContext.applicationContext
        assumeTrue(ctx.packageName=="com.umv.app.qa" && Catalog.connect(ctx,Catalog::empty) &&
            !ctx.getSharedPreferences("umv.portable.v1",0).contains("tree"))
        val leaf="UMVQA-"+token().take(10)
        // Unique synthetic parent on the emulator; no traversal of existing Documents contents.
        android.os.ParcelFileDescriptor.AutoCloseInputStream(inst.uiAutomation.executeShellCommand("mkdir -p /sdcard/Documents/$leaf")).use { it.readBytes() }
        val docId="primary:Documents/$leaf"
        val initial=DocumentsContract.buildDocumentUri("com.android.externalstorage.documents",docId)
        val flags=Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        ActivityScenario.launch(MainActivity::class.java).use { scene ->
            fun pick():Uri {
                val latch=CountDownLatch(1);val granted=AtomicReference<Uri?>()
                scene.onActivity { a->
                    val l=a.activityResultRegistry.register("umv-test-"+token(),ActivityResultContracts.OpenDocumentTree()){uri->
                        granted.set(uri);latch.countDown()
                    }
                    l.launch(initial)
                }
                clickSystem("Use this folder");clickSystem("Allow")
                assertTrue(latch.await(20,TimeUnit.SECONDS))
                val uri=requireNotNull(granted.get())
                assertEquals(docId,DocumentsContract.getTreeDocumentId(uri))
                return uri
            }
            val uri=pick()
            val label="Fixture $leaf"
            val book="https://example.org/umv/$leaf"
            VaultStore(ctx).use { v->
                val id=requireNotNull(v.importUrl(book,label).itemId)
                v.favorite(id,true);v.viewed(id)
                assertEquals(ImportStatus.SAVED,v.importFile(Uri.parse("content://com.umv.app.qa.test.fixtures/image"),"image/png").status)
            }
            PortableVault.create(ctx,uri)
            assertTrue(PortableVault.canAutoSave(ctx,true))
            val fmt=Archive(SafTree(ctx,uri));val vault=fmt.identity()
            val catalog=java.io.File.createTempFile("umv-real-",".jsonl",ctx.cacheDir)
            try {
                fmt.readCatalog(requireNotNull(fmt.head(vault)),catalog)
                val saved=mutableListOf<Blob>();var bookmark=false
                assertEquals(2,Catalog.visit(catalog){ s,row->if(s=="library") {
                    if(row["url"]==book)bookmark=row["title"]==label && row["viewed"]=="1" && row["favorite"]=="1"
                    if(row["storage"]=="saved")saved+=Catalog.blob(row)
                }})
                assertTrue(bookmark);val photo=saved.single()
                fmt.copyBlob(photo,catalog);assertEquals(photo.digest,catalog.finger(MAX_BLOB).sha)
                val index=PortableVault.writeIndex(ctx).substringAfter("Verified index: ")
                assertTrue(SafTree(ctx,uri).read(index).bufferedReader().use {it.readText()}.contains(label))
                ctx.contentResolver.releasePersistableUriPermission(uri,flags)
                assertFalse(PortableVault.canAutoSave(ctx,true))
                assertEquals(uri,pick());PortableVault.open(ctx,uri)
                assertTrue(PortableVault.canAutoSave(ctx,true))
                assertEquals(2,VaultStore(ctx).use {it.all().size})
            } finally { catalog.delete() }
        }
    }
}
