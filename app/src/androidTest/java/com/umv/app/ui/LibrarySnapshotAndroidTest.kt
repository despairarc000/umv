package com.umv.app.ui

import android.app.Application
import android.content.Context
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import android.os.SystemClock
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.umv.app.VaultStore
import java.io.File
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Real SQLite and real view model; production databases, sessions and folder grants are never touched. */
@RunWith(AndroidJUnit4::class)
class LibrarySnapshotAndroidTest {
    private class Fixture(base:Context,val root:File):Application() {
        init { attachBaseContext(base) }
        override fun getApplicationContext(): Context = this
        override fun getFilesDir()=root.resolve("files").apply { mkdirs() }
        override fun getCacheDir()=root.resolve("cache").apply { mkdirs() }
        override fun getDatabasePath(name:String)=root.resolve("db").apply{mkdirs()}.resolve(name)
        override fun getSharedPreferences(name:String,mode:Int)=super.getSharedPreferences("${root.name}-$name",mode)
        override fun openOrCreateDatabase(name:String,mode:Int,factory:SQLiteDatabase.CursorFactory?)=
            SQLiteDatabase.openOrCreateDatabase(getDatabasePath(name),factory)
        override fun openOrCreateDatabase(name:String,mode:Int,factory:SQLiteDatabase.CursorFactory?,errorHandler:DatabaseErrorHandler?)=
            SQLiteDatabase.openOrCreateDatabase(getDatabasePath(name).path,factory,errorHandler)
    }
    @Test fun searchKeepsActualPreviousRowsUntilTheRequestedQueryFinishes() {
        val inst=InstrumentationRegistry.getInstrumentation()
        val root=File.createTempFile("umv-library-ui-",".fixture",inst.targetContext.cacheDir).apply { delete();check(mkdir()) }
        val app=Fixture(inst.targetContext,root)
        val owner=ViewModelStore()
        try {
            VaultStore(app).use { store ->
                assertNotNull(store.importUrl("https://example.org/amber", "Amber").itemId)
                assertNotNull(store.importUrl("https://example.org/blue", "Blue").itemId)
            }
            lateinit var vm:VaultViewModel
            fun await(check:()->Boolean) {
                val end=SystemClock.uptimeMillis()+5000
                do {
                    var done=false
                    inst.runOnMainSync { done=check() }
                    if(done) return
                    SystemClock.sleep(25)
                } while(SystemClock.uptimeMillis()<end)
                error("Library state did not settle")
            }
            inst.runOnMainSync {
                vm=ViewModelProvider(owner,ViewModelProvider.AndroidViewModelFactory(app))[VaultViewModel::class.java]
                vm.refresh()
            }
            await { vm.entries.size==2 && vm.hasLibrarySnapshot && !vm.loading }
            inst.runOnMainSync {
                vm.updateFilters(VaultFilters(search="Amber"))
                assertTrue(vm.loading);assertEquals(2,vm.entries.size)
                assertFalse(vm.showingRequestedResults)
            }
            await { !vm.loading && vm.showingRequestedResults && vm.entries.map{it.title}==listOf("Amber") }
            inst.runOnMainSync {
                vm.refresh()
                assertEquals("Amber",vm.entries.single().title)
                assertTrue(vm.showingRequestedResults)
            }
            await { !vm.loading }
        } finally {
            inst.runOnMainSync { owner.clear() }
            root.deleteRecursively()
        }
    }
}
