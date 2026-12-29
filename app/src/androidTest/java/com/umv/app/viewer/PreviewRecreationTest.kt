package com.umv.app.viewer

import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.umv.app.MainActivity
import com.umv.app.ui.VaultTheme
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicInteger

/** The real renderer and Activity/ViewModel lifecycle, with only the remote transport replaced. */
@RunWith(AndroidJUnit4::class)
class PreviewRecreationTest {
    @Test fun aRequestedCardSurvivesRecompositionAndRotationWithoutAnotherRequest() {
        val target=InstagramTarget.parse("@umv_local_fixture")!!
        val calls=AtomicInteger()
        val factory=object: ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T:ViewModel> create(modelClass:Class<T>):T =
                PreviewModel { calls.incrementAndGet(); InstagramCard.Loaded("<p>Local test card</p>") } as T
        }
        val inst=InstrumentationRegistry.getInstrumentation()
        ActivityScenario.launch(MainActivity::class.java).use { scene ->
            var model:PreviewModel?=null
            fun mount() {
                scene.onActivity { a ->
                    val retained=ViewModelProvider(a,factory)["fixture-card",PreviewModel::class.java]
                    if(model!=null) assertSame(model,retained)
                    model=retained
                    a.setContent { VaultTheme { InstagramDisplayCard(target,retained) } }
                }
            }
            fun rendered():Boolean {
                fun containsCard(node: AccessibilityNodeInfo): Boolean {
                    if (node.isVisibleToUser && node.text?.toString()?.trim() == "Local test card") return true
                    for (index in 0 until node.childCount) {
                        val child = node.getChild(index) ?: continue
                        if (containsCard(child)) return true
                    }
                    return false
                }
                return inst.uiAutomation.rootInActiveWindow?.let(::containsCard) == true
            }
            fun awaitCard() {
                val until=SystemClock.uptimeMillis()+8000
                while(!rendered() && SystemClock.uptimeMillis()<until) SystemClock.sleep(60)
                assertTrue("Static fixture card not displayed",rendered())
            }
            mount()
            assertEquals(0,calls.get())
            scene.onActivity { model!!.load(target) }
            awaitCard()
            mount(); awaitCard()
            scene.recreate()
            mount(); awaitCard()
            assertEquals(1,calls.get())
        }
    }
}
