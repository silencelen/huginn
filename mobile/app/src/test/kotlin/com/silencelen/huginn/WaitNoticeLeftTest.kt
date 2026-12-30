package com.silencelen.huginn.notify

import org.junit.Test
import org.junit.Assert.assertEquals

class WaitNoticeLeftTest {
    @Test fun onlyWhatIsStillToComeIsCounted() {
        assertEquals(listOf(1_500L, null, null, null), listOf(WaitNotice.left(10_000, 8_500), WaitNotice.left(10_000, 10_000), WaitNotice.left(10_000, 3_600_000), WaitNotice.left(null, 0)))
    }
}
