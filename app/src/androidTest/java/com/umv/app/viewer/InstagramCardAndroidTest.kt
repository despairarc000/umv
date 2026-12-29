package com.umv.app.viewer

import android.text.Spanned
import android.text.style.ClickableSpan
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** No external service or real account is used. */
@RunWith(AndroidJUnit4::class)
class InstagramCardAndroidTest {
    @Test fun decodesOnlyNonemptyAttributedMarkup() {
        assertEquals("<p>Creator fixture</p>", InstagramPreview.decode("""{"html":"<p>Creator fixture</p>","other":123}"""))
        for (invalid in listOf("", "[]", "{}", """{"html":null}""", """{"html":5}""", """{"html":" "}"""))
            assertNull(InstagramPreview.decode(invalid))
    }

    @Test fun staticPreviewHasNoActiveLinksOrBrowserRenderer() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val card = staticCard(instrumentation.targetContext,
                """<blockquote><a href="https://www.instagram.com/test_fixture/">Test fixture attribution</a><img src="https://example.invalid/pixel.png"></blockquote>""")
            assertEquals(TextView::class.java, card.javaClass)
            assertTrue(card.text.contains("Test fixture attribution"))
            assertFalse(card.linksClickable)
            assertNull(card.movementMethod)
            val rendered = card.text
            if (rendered is Spanned)
                assertEquals(0, rendered.getSpans(0, rendered.length, ClickableSpan::class.java).size)
        }
    }
}
