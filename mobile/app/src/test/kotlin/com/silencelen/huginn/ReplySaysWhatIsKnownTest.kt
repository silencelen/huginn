package com.silencelen.huginn

import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.data.NeverLeftException
import com.silencelen.huginn.notify.replyFailed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.IOException
import java.net.ConnectException

/** A reply typed in a notification whose link broke may be in the session: "Not sent" stands only where that is certain. */
class ReplySaysWhatIsKnownTest {
    @Test
    fun `not sent is said only where nothing can have arrived`() {
        assertEquals(HuginnClient.BROKE_OFF_SENT, replyFailed(HuginnClient.BrokeOffException(HuginnClient.BROKE_OFF_SENT, IOException("unexpected end of stream"))))
        assertFalse("Not sent" in HuginnClient.BROKE_OFF_SENT)
        assertFalse("Not sent" in HuginnClient.NO_ANSWER_SENT)
        val gone = "Not sent: your server could not be reached."
        assertEquals(gone, replyFailed(ConnectException("Failed to connect to /192.0.2.7:8787")))
        assertEquals(gone, replyFailed(NeverLeftException("Connection reset", IOException("Connection reset"))))
        assertEquals("Not sent: no such session.", replyFailed(HuginnClient.HuginnException(404, "no such session")))
    }
}
