package com.silencelen.huginn.desktop.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.SentFile
import com.silencelen.huginn.ui.SentFileHost
import com.silencelen.huginn.ui.buddy.GardenCard
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred

/** All that one of them has made, bound as a book, for whoever would like to keep that. */
@OptIn(ExperimentalTestApi::class)
class GardenBookTest : GardenRig() {
    private val opened = mutableListOf<Pair<SentFile, ByteArray>>()
    private val saved = mutableListOf<Pair<SentFile, ByteArray>>()
    private val host = object : SentFileHost {
        override suspend fun fetch(id: String) = error("nothing is fetched for this")
        override suspend fun download(file: SentFile, bytes: ByteArray): String { saved += file to bytes; return "Saved to Downloads" }
        override suspend fun open(file: SentFile, bytes: ByteArray): String? { opened += file to bytes; return without }
    }
    /** What it says where this device has nothing that opens a book. */
    private var without: String? = null
    private val cloth = Color(0xFF000000 or CUT.drop(1).toLong(16))

    private fun ComposeUiTest.card(on: GardenCard) { runOnUiThread { visit.show(on) }; settle() }

    @Test
    fun `an old one has its book on its card, with the cover the server draws, and it opens in what there is for that`() = runComposeUiTest {
        files = host
        show()
        card(GardenCard.Elder(1))
        node("card.book").performClick()
        until("its cover") { there("card.cover") && node("card.cover").captureToImage().toPixelMap().let { it[it.width / 2, it.height / 2] == cloth } }
        node("card.name").assertTextEquals("The book of Wauvimi")
        node("card.cover").fetchSemanticsNode().size.let { assertEquals(100f / 142, it.width.toFloat() / it.height, 0.01f, "as a book is") }
        node("card.open").performClick()
        until("the book") { opened.isNotEmpty() }
        assertEquals("The book of Wauvimi.pdf" to "application/pdf", opened.single().first.let { it.name to it.mime })
        assertContentEquals(bound, opened.single().second)
        assertEquals(1, asked.count { it == "book 1" }, "of that very one")
    }

    @Test
    fun `where nothing opens a book its card names the button that keeps it`() = runComposeUiTest {
        files = host
        without = "Nothing on this computer opens it - Download keeps it"
        show()
        card(GardenCard.Book(1))
        node("card.open").performClick()
        until("the book") { opened.isNotEmpty() }
        settle()
        onNodeWithText("Nothing here opens it. Save keeps it.").assertExists()
        node("card.save").assertExists()
    }

    @Test
    fun `while it is being bound that is said, and nobody can ask for it twice`() = runComposeUiTest {
        files = host
        binds = CompletableDeferred()
        show()
        card(GardenCard.Book(2))
        node("card.save").performClick()
        settle()
        onNodeWithText("It is being bound\u2026").assertExists()
        node("card.save").assertIsNotEnabled()
        node("card.open").assertIsNotEnabled()
        // Whoever presses once more has it bound that once.
        node("card.save").performClick()
        node("card.open").performClick()
        binds!!.complete(Unit)
        until("it is saved") { saved.isNotEmpty() }
        assertEquals(1, asked.count { it == "book 2" })
        onNodeWithText("It is being bound\u2026").assertDoesNotExist()
        onNodeWithText("Saved to Downloads").assertExists()
        node("card.open").assertIsEnabled()
        assertEquals("The book of Tavupath.pdf", saved.single().first.name)
    }

    @Test
    fun `whoever closes its card meanwhile finds it at that still, and what came of it once`() = runComposeUiTest {
        files = host
        binds = CompletableDeferred()
        show()
        card(GardenCard.Book(2))
        node("card.save").performClick()
        settle()
        runOnUiThread { visit.close() }
        settle()
        // That of another one is another book.
        card(GardenCard.Book(1))
        node("card.save").assertIsEnabled()
        onNodeWithText("It is being bound\u2026").assertDoesNotExist()
        card(GardenCard.Book(2))
        onNodeWithText("It is being bound\u2026").assertExists()
        node("card.save").assertIsNotEnabled()
        node("card.save").performClick()
        runOnUiThread { visit.close() }
        settle()
        binds!!.complete(Unit)
        until("it is saved") { saved.isNotEmpty() }
        assertEquals(1, asked.count { it == "book 2" })
        card(GardenCard.Book(2))
        onNodeWithText("Saved to Downloads").assertExists()
        node("card.save").assertIsEnabled()
        runOnUiThread { visit.close() }
        settle()
        card(GardenCard.Book(2))
        onNodeWithText("Saved to Downloads").assertDoesNotExist()
    }

    @Test
    fun `a book that could not be had says so, and can be asked for again`() = runComposeUiTest {
        files = host
        show()
        card(GardenCard.Book(2))
        down = true
        node("card.save").performClick()
        until("that is said") { there("card.said") }
        assertTrue(saved.isEmpty())
        down = false
        node("card.save").performClick()
        until("it is saved") { saved.isNotEmpty() }
    }

    @Test
    fun `the one that lives there has its book once there is something in it`() = runComposeUiTest {
        files = host
        show()
        card(GardenCard.Home)
        onNodeWithContentDescription("More for Skaii").performClick()
        settle()
        onNodeWithText("Its book").assertDoesNotExist()
        made = 3
        runOnUiThread { visit.close() }
        learns("its works") { keeper.state.value.garden!!.family.last().works == 3 }
        card(GardenCard.Home)
        fromMenu("Its book")
        until("its cover") { there("card.cover") }
        node("card.name").assertTextEquals("The book of Skaii")
    }

    @Test
    fun `one that has written but made nothing yet has a book as well, and what is in that is said`() = runComposeUiTest {
        files = host
        wrote = 1
        show()
        card(GardenCard.Home)
        fromMenu("Its book")
        until("its cover") { there("card.cover") }
        onNodeWithText("1 day in its diary").assertExists()
        made = 4
        wrote = 7
        runOnUiThread { visit.close() }
        learns("its works") { keeper.state.value.garden!!.family.last().works == 4 }
        card(GardenCard.Home)
        fromMenu("Its book")
        until("both are said") { onAllNodesWithText("4 works, and 7 days in its diary").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun `all of its cover is in view, and so is what can be done with it`() = runComposeUiTest {
        files = host
        show()
        for (at in listOf(DpSize(360.dp, 480.dp), DpSize(640.dp, 360.dp), DpSize(320.dp, 460.dp), DpSize(900.dp, 700.dp))) {
            size = at
            settle()
            card(GardenCard.Book(2))
            until("its cover") { there("card.cover") }
            for (what in listOf("card.cover", "card.save", "card.open")) assertTrue(whole(what), "$what at $at")
            tap("card.close")
        }
    }

    @Test
    fun `it is before them still once their phone is turned`() = runComposeUiTest {
        files = host
        show()
        card(GardenCard.Book(2))
        turns(DpSize(TALL.dp, WIDE.dp))
        assertTrue(there("card.cover"))
        node("card.name").assertTextEquals("The book of Tavupath")
    }
}
