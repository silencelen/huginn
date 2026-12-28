package com.silencelen.huginn.desktop.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.BuddyCredit
import com.silencelen.huginn.data.BuddyLine
import com.silencelen.huginn.data.BuddyMeadow
import com.silencelen.huginn.data.BuddyPlace
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.BuddyTown
import com.silencelen.huginn.data.GardenDay
import com.silencelen.huginn.data.GardenPicture
import com.silencelen.huginn.ui.GardenGame
import com.silencelen.huginn.ui.buddy.BUDDY_PAGE_TAG
import com.silencelen.huginn.ui.buddy.BuddyPage
import com.silencelen.huginn.ui.buddy.BuddyVerbs
import com.silencelen.huginn.ui.buddy.GardenCard
import com.silencelen.huginn.ui.theme.HuginnTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Whose data the sky of the garden is made from while that is in a town: what stands under the buddy says it whatever that sky is like, and so does a day on which it rained there. Nothing that can be pressed is hidden by that. */
@OptIn(ExperimentalTestApi::class)
class BuddyTownCreditTest : GardenRig() {
    private val credit = listOf(
        BuddyCredit("Weather data by Open-Meteo.com", "https://open-meteo.com/"), BuddyCredit("CC BY 4.0", "https://creativecommons.org/licenses/by/4.0/"), BuddyCredit("Location data based on GeoNames", "https://www.geonames.org/"),
    )
    private val whose = "Weather data by Open-Meteo.com · CC BY 4.0 · Location data based on GeoNames"

    /** Its garden is in a town, or in none. */
    private fun BuddyState.town(set: Boolean) =
        copy(view = view!!.copy(settings = view!!.settings.copy(place = if (set) BuddyPlace("Rain", country = "Nowhere") else null), town = if (set) BuddyTown(credit) else null))

    private fun ComposeUiTest.said(tag: String): String? = onAllNodesWithTag(tag).fetchSemanticsNodes().singleOrNull()?.config?.get(SemanticsProperties.Text)?.joinToString("") { it.text }
    private fun ComposeUiTest.links(): Int = onAllNodes(hasClickAction() and hasAnyAncestor(hasTestTag(CREDIT)), useUnmergedTree = true).fetchSemanticsNodes().size

    /** Down to the end of all there is on the card, or the page. */
    private fun ComposeUiTest.down() {
        onNode(hasScrollAction() and hasAnyDescendant(hasTestTag(CREDIT))).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 5_000f) }
        pass(1_500)
    }

    /** All of it, also what of it is cut off. */
    private val SemanticsNode.all get() = Rect(positionInRoot.x, positionInRoot.y, positionInRoot.x + size.width, positionInRoot.y + size.height)
    private val SemanticsNode.isWhole get() = boundsInRoot.height >= size.height - 1f && boundsInRoot.width >= size.width - 1f && size.height > 0

    /** Phones that are held upright, and on their side, and how large their letters are. */
    private val phones = listOf(Triple(320, 480, 1f), Triple(320, 568, 1.3f), Triple(360, 640, 1f), Triple(360, 640, 2f), Triple(568, 320, 1f), Triple(640, 360, 1.3f))

    // ------------------------------------------------------------ under it

    @Test
    fun `what stands under it in the garden says whose sky that is whatever it is like`() = runComposeUiTest {
        buddy.value = there.town(true)
        show()
        visit.show(GardenCard.Home)
        until("the card") { there("card") }
        for (one in listOf(null, GardenPicture.RAIN, GardenPicture.SHOWER, GardenPicture.SNOW, GardenPicture.GREY, GardenPicture.MIST, GardenPicture.STORM, GardenPicture.FOG)) {
            weather = one
            keeper.look()
            until("it is $one") { keeper.state.value.land!!.weather == one }
            assertEquals(whose to 3, said(CREDIT) to links(), "$one")
        }
        buddy.value = there.town(false)
        settle()
        assertNull(said(CREDIT), "in no town that is nobody's")
    }

    /** What there is on it: only how it is; what it has said as well, and an egg that can hatch. */
    private val simple = there.copy(view = there.view!!.run { copy(buddy = buddy!!.copy(wardrobe = listOf("bow", "hat"))) })
    private val full = simple.copy(view = simple.view!!.copy(lines = listOf(BuddyLine(1, 1_766_400_000_000, "Two green runs before noon. I counted them twice, and then once more.")), canHatch = true))

    @Test
    fun `on a small phone every bubble is whole in view with that there too, and so is all of that`() = runComposeUiTest {
        buddy.value = simple.town(false)
        show()
        for ((wide, tall, large) in phones) for ((what, on) in listOf("simple" to simple, "full" to full)) {
            size = DpSize(wide.dp, tall.dp)
            letters = large
            fun now(town: Boolean): List<String> {
                runOnUiThread { visit.close() }
                settle()
                buddy.value = on.town(town)
                runOnUiThread { visit.show(GardenCard.Home) }
                settle()
                val end = onAllNodesWithTag(CREDIT).fetchSemanticsNodes().singleOrNull()
                assertEquals(town, end != null)
                assertTrue(end?.isWhole != false, "$what, $wide by $tall, letters $large: ${end?.all} ${end?.boundsInRoot}")
                for (id in round()) bubble(id).fetchSemanticsNode().let {
                    assertTrue(it.isWhole, "$id: $what, $wide by $tall, letters $large, town $town: ${it.all} ${it.boundsInRoot}")
                    assertTrue(end == null || !it.all.overlaps(end.all), "$id is over whose that is: $what, $wide by $tall, letters $large: ${it.all} ${end?.all}")
                }
                return round()
            }
            val seen = now(town = false)
            assertTrue(seen.size >= 3, "$seen")
            assertEquals(seen, now(town = true), "$what, $wide by $tall, letters $large")
            assertEquals(whose, said(CREDIT))
        }
    }

    @Test
    fun `so they are on its page of a phone`() {
        for ((wide, tall, large) in phones) runComposeUiTest {
            mainClock.autoAdvance = false
            buddy.value = full.town(false).copy(meadow = BuddyMeadow(key = "m", wide = 260, tall = 96, turf = 61, stand = 110, palette = mapOf("s" to SKY, "g" to GRASS), rows = List(96) { (if (it < 61) "s" else "g").repeat(260) }, weather = GardenPicture.GREY))
            setContent {
                HuginnTheme(darkTheme = true) {
                    CompositionLocalProvider(LocalDensity provides Density(1f, large)) {
                        Box(Modifier.size(wide.dp, tall.dp)) {
                            BuddyPage(
                                buddy.collectAsState().value, 1_766_500_000_000, minutesLeftToday = 60, playing, BuddyVerbs({}, {}, {}, {}, {}, {}, play = { _: GardenGame.Kind -> }), onPet = {}, onActed = {}, here = emptyList(), onNotNow = {}, tallest = (tall / 2).dp,
                                // They do not float here: one that is somewhere else has made room for something.
                                still = true,
                            )
                        }
                    }
                }
            }
            settle()
            // With all that can be done with it there: none of that moves for whose data it is, and that is under it.
            onNodeWithTag("$BUDDY_PAGE_TAG.it").performClick()
            pass(800)
            fun places() = round().associateWith { bubble(it).fetchSemanticsNode().all }
            val place = places()
            assertEquals(listOf("play", "treat", "clothes", "things", "more", "hatch"), place.keys.toList())
            assertNull(said(CREDIT))
            buddy.value = buddy.value.town(true)
            settle()
            assertEquals(place, places(), "$wide by $tall, letters $large")
            assertEquals(whose to 3, said(CREDIT) to links())
            val end = onNodeWithTag(CREDIT).fetchSemanticsNode().all
            assertTrue(place.values.none { it.overlaps(end) }, "$wide by $tall, letters $large: $end over $place")
            down()
            assertTrue(onNodeWithTag(CREDIT).fetchSemanticsNode().isWhole, "$wide by $tall, letters $large")
        }
    }

    // ------------------------------------------------------------ on the card of a day

    private val dry = GardenDay("2025-12-20", "stormy", storm = 30.0, fog = 20.0)
    private val wet = GardenDay("2025-12-21", "quiet", turns = 3.0, rain = 95.0)
    private val white = GardenDay("2025-12-22", "quiet", snow = 0.2, line = "It is white outside, and nobody has walked on it yet.", story = "The path to the pond is gone. I went by the trees.")

    @Test
    fun `a day on which it rained or snowed there says whose data that is and no other does`() = runComposeUiTest {
        days = listOf(dry, wet, white)
        buddy.value = there.town(true)
        show()
        fun on(day: GardenDay) { runOnUiThread { visit.show(GardenCard.Day(day.day)) }; settle() }
        for ((day, words) in listOf(wet to "Claude answered 3 times. It rained for 2 hours.", white to "It snowed.")) {
            on(day)
            node("card.text").assertTextEquals(words)
            assertEquals(whose to 3, said(CREDIT) to links(), day.day)
            val (told, by) = node("card.text").fetchSemanticsNode().all to onNodeWithTag(CREDIT).fetchSemanticsNode().all
            assertTrue(by.top - told.bottom in 0f..12f, "right under that: $told, $by")
        }
        on(dry)
        node("card.text").assertTextEquals("There was a storm for 30 minutes. There was fog for 20 minutes.")
        assertNull(said(CREDIT), "that was trouble on the server")
        on(wet)
        buddy.value = there.town(false)
        settle()
        assertNull(said(CREDIT), "where the server names nobody")
        node("card.text").assertTextEquals("Claude answered 3 times. It rained for 2 hours.")
    }

    @Test
    fun `on a small phone the bubbles under a day are whole in view and beside each other as they are without that`() = runComposeUiTest {
        days = listOf(dry, white, wet.copy(day = "2025-12-23", kind = null))
        buddy.value = there.town(false)
        // Where nothing moves they do not float either.
        show(moves = false)
        visit.show(GardenCard.Day(white.day))
        until("the card") { there("card") }
        for ((wide, tall, large) in phones) {
            size = DpSize(wide.dp, tall.dp)
            letters = large
            fun now(town: Boolean): List<Rect> {
                buddy.value = there.town(town)
                settle()
                // The paper over them is as high as what is written on it.
                val end = node("card.paper").fetchSemanticsNode().all.bottom
                return listOf("previous", "next", "close").map { node("card.$it").fetchSemanticsNode().let { button -> assertTrue(button.isWhole, "$it, $wide by $tall, letters $large"); button.all.translate(0f, -end) } }
            }
            val without = now(town = false)
            assertEquals(without, now(town = true), "$wide by $tall, letters $large")
            down()
            assertTrue(onNodeWithTag(CREDIT).fetchSemanticsNode().isWhole, "$wide by $tall, letters $large")
        }
    }

    private companion object {
        const val CREDIT = "buddy.town.credit"
    }
}
