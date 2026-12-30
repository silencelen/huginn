package com.silencelen.huginn.data

import com.silencelen.huginn.ui.InOwnWords
import com.silencelen.huginn.ui.LinkWords
import java.io.FileNotFoundException
import java.io.IOException
import java.net.ConnectException
import java.nio.file.AccessDeniedException
import java.nio.file.NoSuchFileException
import kotlin.test.Test
import kotlin.test.assertEquals

/** Not every failure is the server's: what is wrong on this device never reads as if the server were off. */
class WhoseWordsTest {
    private class Core(message: String, override val kind: String? = null) : IOException(message), InOwnWords

    @Test
    fun `huginn core on this computer that does not answer is said as that`() {
        for (why in listOf("Connection refused", "No such file or directory", "null", ""))
            assertEquals(LinkWords.CORE_AWAY, LinkWords.of(ConnectException("${LinkWords.CORE_GONE}: $why"), "x"), why)
        assertEquals(LinkWords.CORE_AWAY, LinkWords.plain("huginn core does not answer: Connection refused"))
    }

    @Test
    fun `what the core says in its own words stays, and what the network said through it does not`() {
        for (own in listOf("this is not the token of the huginn at https://192.0.2.10:8787, so nothing was changed.", "no such address", "that is the only address"))
            assertEquals(own, LinkWords.of(Core(own), "x"))
        assertEquals(LinkWords.AWAY, LinkWords.of(Core("https://192.0.2.10:8787: dial tcp 192.0.2.10:8787: connect: connection refused"), "x"))
        assertEquals(LinkWords.NO_WAY, LinkWords.of(Core("reaching huginn: https://192.0.2.10:8787: dial tcp 192.0.2.10:8787: connect: no route to host", "unreachable"), "x"))
        assertEquals(LinkWords.NOT_CONNECTED, LinkWords.of(Core("huginn core is not paired with huginn: pair it first", "unpaired"), "x"))
        val between = "https://192.0.2.10:8787: ${DaemonTls.INTERCEPTED}"
        assertEquals(DaemonTls.INTERCEPTED.replaceFirstChar { it.uppercaseChar() }, LinkWords.of(Core(between, "tls"), "x"))
    }

    @Test
    fun `a file that is not there is no server that is off`() {
        for (e in listOf(NoSuchFileException("/home/alex/pears.png"), FileNotFoundException("/home/alex/pears.png (No such file or directory)"), AccessDeniedException("/home/alex/pears.png")))
            assertEquals(e.message, LinkWords.of(e, "x"))
    }

    @Test
    fun `where nobody asked the server, only the words of a network are taken for one`() {
        val none = "Cannot run program \"claude\": error=2, No such file or directory"
        assertEquals(none, LinkWords.of(IOException(none), "x", asked = false))
        assertEquals(LinkWords.SLOW, LinkWords.of(IOException("reaching huginn: i/o timeout"), "x", asked = false))
    }
}
