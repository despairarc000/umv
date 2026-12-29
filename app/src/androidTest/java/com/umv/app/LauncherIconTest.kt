package com.umv.app

import android.graphics.drawable.AdaptiveIconDrawable
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Verify the icon actually assigned to the installed app, not just that an XML file exists. */
@RunWith(AndroidJUnit4::class)
class LauncherIconTest {
    @Test fun installedLauncherUsesAppropriateResource() {
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        val resources = target.resources
        val id = target.applicationInfo.icon
        assertEquals("mipmap", resources.getResourceTypeName(id))
        assertEquals("ic_umv", resources.getResourceEntryName(id))
        val icon = requireNotNull(target.getDrawable(id))
        if (Build.VERSION.SDK_INT >= 26) {
            assertTrue(icon is AdaptiveIconDrawable)
            val adaptive = icon as AdaptiveIconDrawable
            assertNotNull(adaptive.background)
            assertNotNull(adaptive.foreground)
            if (Build.VERSION.SDK_INT >= 33) assertNotNull(adaptive.monochrome)
        }
    }
}
