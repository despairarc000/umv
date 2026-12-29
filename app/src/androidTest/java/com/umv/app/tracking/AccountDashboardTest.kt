package com.umv.app.tracking

import android.content.Intent
import android.graphics.Rect
import android.os.Bundle
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.umv.app.MainActivity
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.ArrayDeque
import java.util.UUID

/** Real app through Android accessibility. Facebook pointers are local; the first-party button is never clicked. */
@RunWith(AndroidJUnit4::class)
class AccountDashboardTest {
    private val inst get()=InstrumentationRegistry.getInstrumentation()

    private fun nodes(): List<AccessibilityNodeInfo> {
        val root=inst.uiAutomation.rootInActiveWindow ?: return emptyList()
        val result=mutableListOf<AccessibilityNodeInfo>()
        val queue=ArrayDeque<AccessibilityNodeInfo>(); queue.add(root)
        while(queue.isNotEmpty() && result.size<500) {
            val n=queue.removeFirst()
            if(n.isVisibleToUser) result+=n
            for(i in 0 until n.childCount) n.getChild(i)?.let(queue::add)
        }
        return result
    }
    private fun waitNode(description:String, predicate:(AccessibilityNodeInfo)->Boolean):AccessibilityNodeInfo {
        val until=SystemClock.uptimeMillis()+8000
        do {
            nodes().firstOrNull(predicate)?.let { return it }
            SystemClock.sleep(60)
        } while(SystemClock.uptimeMillis()<until)
        error("Not available in accessibility tree: $description")
    }
    private fun button(label:String):AccessibilityNodeInfo {
        val n=waitNode(label) { node ->
            (node.text?.toString()==label || node.contentDescription?.toString()==label) &&
                generateSequence(node){it.parent}.any {it.isClickable && it.isEnabled}
        }
        return generateSequence(n){it.parent}.first {it.isClickable && it.isEnabled}
    }
    @Test fun oneInputOpensAccountAndRecreationKeepsItWithoutASecondEditor() {
        val c=inst.targetContext
        require(c.packageName.endsWith(".qa"))
        val profile="umv.fixture."+UUID.randomUUID().toString().replace("-","").take(12)
        val key="fb:"+profile
        val store=TrackingStore.get(c)
        check(store.accounts().none {it.handle==key})
        try {
            val intent=Intent(c,MainActivity::class.java).putExtra(TrackingJobs.OPEN_FOLLOWING,true)
            ActivityScenario.launch<MainActivity>(intent).use { scene ->
                val field=waitNode("account input"){it.isEditable}
                assertEquals(1,nodes().count{it.isEditable})
                assertTrue(field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,Bundle().apply{
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,"https://www.facebook.com/$profile/")
                }))
                val find=button("Find")
                val rect=Rect().apply{find.getBoundsInScreen(this)}
                val minimum=c.resources.displayMetrics.density*48-1
                assertTrue("Find target: $rect", rect.height()>=minimum && rect.width()>=minimum)
                assertTrue(find.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                button("Open on Facebook")
                assertEquals(0,nodes().count{it.isEditable})
                assertTrue(store.accounts().single{it.handle==key}.feed.isBlank())
                scene.recreate()
                button("Open on Facebook")
                assertEquals(0,nodes().count{it.isEditable})
                assertTrue(button("Settings").performAction(AccessibilityNodeInfo.ACTION_CLICK))
                button("Advanced: publisher source")
                assertEquals(0,nodes().count{it.isEditable})
                assertTrue(button("Advanced: publisher source").performAction(AccessibilityNodeInfo.ACTION_CLICK))
                waitNode("advanced source input"){it.isEditable}
            }
        } finally {
            store.accounts().firstOrNull{it.handle==key}?.let { store.remove(it.id) }
        }
    }
}
