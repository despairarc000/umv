package com.umv.app.ui

import android.content.Intent
import android.graphics.Rect
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.umv.app.MainActivity
import com.umv.app.tracking.TrackingJobs
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** No real account, media, storage folder or system setting is modified by these scenarios. */
@RunWith(AndroidJUnit4::class)
class NavigationSmokeTest {
    private val inst get()=InstrumentationRegistry.getInstrumentation()
    private fun findTab(label:String, selected:Boolean?=null): AccessibilityNodeInfo? {
        val root=inst.uiAutomation.rootInActiveWindow ?: return null
        for(node in root.findAccessibilityNodeInfosByText(label)) {
            if(node.text?.toString()!=label && node.contentDescription?.toString()!=label) continue
            var n:AccessibilityNodeInfo?=node
            while(n!=null) {
                if(n.isClickable && n.isVisibleToUser && (selected==null || n.isSelected==selected)) return n
                n=n.parent
            }
        }
        return null
    }
    private fun waitTab(label:String, selected:Boolean?=null): AccessibilityNodeInfo {
        val deadline=SystemClock.uptimeMillis()+5000
        do {
            findTab(label,selected)?.let { return it }
            SystemClock.sleep(50)
        } while(SystemClock.uptimeMillis()<deadline)
        error("Destination not accessible: $label; selected=$selected")
    }
    @Test fun notificationOpensFollowingAndRecreationKeepsTheDestination() {
        val intent=Intent(inst.targetContext,MainActivity::class.java).putExtra(TrackingJobs.OPEN_FOLLOWING,true)
        ActivityScenario.launch<MainActivity>(intent).use { scene ->
            waitTab("Following",true)
            scene.recreate()
            waitTab("Following",true)
            assertTrue(waitTab("Library",false).performAction(AccessibilityNodeInfo.ACTION_CLICK))
            waitTab("Library",true)
        }
    }
    @Test fun threeDestinationsHaveNonoverlapping48dpTargetsAt320dpAndDoubleTextSize() {
        val dm=inst.targetContext.resources.displayMetrics
        assumeTrue(dm.widthPixels / dm.density >= 320f)
        for(dark in listOf(false,true)) ActivityScenario.launch(MainActivity::class.java).use { scene ->
            scene.onActivity { a -> a.setContent {
                CompositionLocalProvider(LocalDensity provides Density(dm.density,2f)) {
                    VaultTheme(dark=dark) {
                        var selection by remember { mutableStateOf("library") }
                        Box(Modifier.width(320.dp)) { VaultNavigation(selection,false) { selection=it } }
                    }
                }
            } }
            val tabBounds=VaultDestination.entries.map { dest ->
                val node=waitTab(dest.label,dest==VaultDestination.LIBRARY)
                Rect().apply { node.getBoundsInScreen(this) }
            }
            tabBounds.forEach { r ->
                assertTrue("Too small: $r", r.width()>=48*dm.density-1 && r.height()>=48*dm.density-1)
            }
            tabBounds.zipWithNext().forEach { (a,b)->assertFalse(Rect.intersects(a,b)) }
            assertTrue(waitTab("Storage",false).performAction(AccessibilityNodeInfo.ACTION_CLICK))
            waitTab("Storage",true)
        }
    }
}
