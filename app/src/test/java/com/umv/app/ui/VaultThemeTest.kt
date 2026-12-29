package com.umv.app.ui

import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertTrue
import org.junit.Test

class VaultThemeTest {
    @Test fun textOnChipsPanelsAndTabsMeetsNormalTextContrastInBothThemes() {
        listOf(false,true).forEach { dark ->
            val c=vaultColorScheme(dark)
            listOf(
                c.primary to c.surface, c.onPrimary to c.primary, c.onSurface to c.background,
                c.onSurfaceVariant to c.surface, c.onSurfaceVariant to c.surfaceVariant,
                c.onPrimaryContainer to c.primaryContainer, c.onSecondaryContainer to c.secondaryContainer,
                c.onSurfaceVariant to c.surfaceContainerLow, c.onErrorContainer to c.errorContainer
            ).forEach{(fg,bg) ->
                val (a,b)=listOf(fg.luminance(),bg.luminance()).sorted()
                assertTrue("Theme dark=$dark: foreground $fg on $bg", (b+0.05)/(a+0.05)>=4.5)
            }
        }
    }
}
