package com.umv.app.ui

import org.junit.Assert.*
import org.junit.Test

class PresentationPolicyTest {
    @Test fun intervalsAndExistingCustomValuesRoundTrip() {
        listOf(60,720,1440,15,17,90,10080).forEach { minutes ->
            val choice=CheckChoice.from(minutes)
            assertEquals(minutes,selectedInterval(choice,minutes.toString()))
        }
        assertEquals("every hour",cadenceLabel(60))
        assertEquals("every 12 hours",cadenceLabel(720))
        assertEquals("every 24 hours",cadenceLabel(1440))
        assertEquals("every 7 days",cadenceLabel(10080))
        assertEquals("every 90 minutes",cadenceLabel(90))
    }
    @Test fun invalidCustomIntervalsNeverSilentlyRoundOrOverflow() {
        listOf("", "0", "14","10081","999999999999","1.5","15h","-15"," 60","６０").forEach {
            assertNull(it,selectedInterval(CheckChoice.CUSTOM,it))
        }
        // Preset is independent of previously invalid custom input.
        assertEquals(60,selectedInterval(CheckChoice.HOURLY,"-1"))
    }
    @Test fun loadingAndRetryNeverReplaceACachedSnapshotWithSkeleton() {
        assertEquals(ReadPresentation.FIRST_READ,readPresentation(false,true,false))
        assertEquals(ReadPresentation.READY,readPresentation(true,false,false))
        assertEquals(ReadPresentation.UPDATING,readPresentation(true,true,false))
        assertEquals(ReadPresentation.ERROR,readPresentation(true,false,true))
        assertEquals(ReadPresentation.ERROR,readPresentation(false,false,true))
    }
    @Test fun permissionBindsToTheExactSourceNotTheAccount() {
        val a="https://publisher.example/feed"
        assertTrue(mayEnablePhotoSave(" $a ",true,a))
        assertFalse(mayEnablePhotoSave(a,true,null))
        assertFalse(mayEnablePhotoSave(a,false,a))
        assertFalse(mayEnablePhotoSave(a+"2",true,a))
        assertFalse(mayEnablePhotoSave("",true,""))
    }
}
