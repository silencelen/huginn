package com.silencelen.huginn.desktop.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.Density
import com.silencelen.huginn.data.BuddyKeeper
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.mockTransport
import com.silencelen.huginn.ui.buddy.BirthPapers
import com.silencelen.huginn.ui.buddy.BuddyVerbs
import com.silencelen.huginn.ui.buddy.GardenCard
import com.silencelen.huginn.ui.buddy.GardenPage
import com.silencelen.huginn.ui.buddy.LocalBirthPapers
import com.silencelen.huginn.ui.theme.HuginnTheme
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

/** The ways to a birth certificate in the garden: on the card of an old one, and among the things of the buddy there is now. */
@OptIn(ExperimentalTestApi::class)
class BirthInGardenTest : GardenRig() {
    private var certificates = true
    private val papers = BirthPapers(scope = scope, keeper = BuddyKeeper(
        HuginnClient({ "http://appd.test" }, { "t" }, transport = mockTransport("t") { r ->
            when (r.url.encodedPath) {
                "/v1/garden/birth" -> if (certificates) respond("""{"generation":${r.url.parameters["generation"]},"name":"N"}""") else respond("""{"error":"not found"}""", HttpStatusCode.NotFound)
                "/v1/buddy" -> respond("""{"family":"f","hatched":true,"buddy":{"name":"Skaii","generation":3}}""")
                else -> respond("""{"error":"not found"}""", HttpStatusCode.NotFound)
            }
        }),
        "desktop",
    ) { 0 })

    private fun ComposeUiTest.garden() {
        runBlocking { papers.keeper.refresh(); papers.keeper.certify() }
        scope.launch { keeper.followWhile(MutableStateFlow(true)) }
        mainClock.autoAdvance = false
        until("the garden") { keeper.state.value.let { it.land != null && it.elders.size == 2 } }
        val clock = mainClock
        setContent {
            HuginnTheme(darkTheme = true) {
                CompositionLocalProvider(LocalDensity provides Density(1f), LocalBirthPapers provides papers) {
                    Box(Modifier.size(size)) {
                        GardenPage(
                            buddy, keeper, visit, playing = playing, still = false, verbs = BuddyVerbs({}, {}, {}, {}, {}, {}), here = emptyList(), onPet = {}, onActed = {}, onNotNow = {},
                            now = { clock.currentTime }, nowMs = 1_766_500_000_000, minutesLeftToday = 60,
                        )
                    }
                }
            }
        }
        until("the picture") { there("silo") }
    }

    private fun ComposeUiTest.says(words: String) = onAllNodesWithText(words, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun `an old one has it on its card, and the buddy among its things`() = runComposeUiTest {
        garden()
        runOnUiThread { visit.show(GardenCard.Elder(1)) }
        settle()
        node("card.birth").performClick()
        settle()
        assertEquals(1, papers.open)
        runOnUiThread { papers.close(); visit.show(GardenCard.Home) }
        settle()
        bubbles("things", "birth")
        assertEquals(3, papers.open)
        assertNull(visit.card, "its bubbles are gone")
    }

    @Test
    fun `with a server that writes none nothing in the garden speaks of one`() = runComposeUiTest {
        certificates = false
        garden()
        runOnUiThread { visit.show(GardenCard.Elder(1)) }
        settle()
        assertFalse(there("card.birth") || says("Birth certificate"))
        runOnUiThread { visit.show(GardenCard.Home) }
        settle()
        bubbles("things")
        assertFalse("birth" in round())
    }
}
