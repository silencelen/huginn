package com.silencelen.huginn.desktop.ui

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.runComposeUiTest
import com.silencelen.huginn.data.GardenLeg
import com.silencelen.huginn.data.GardenOuting
import com.silencelen.huginn.data.GardenToy
import com.silencelen.huginn.data.GardenWith
import com.silencelen.huginn.ui.GardenGame
import com.silencelen.huginn.ui.buddy.GARDEN_TAG
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * They were in the garden before the buddy left, and come again while it is out there. What is known at first is of the
 * last time: the first answer takes them to where it is, and for as long as that fades in there are two views of the garden,
 * of which only the new one has anything to say about this visit.
 */
@OptIn(ExperimentalTestApi::class)
class GardenComesAgainTest : GardenRig() {
    private val stones = GardenToy("stones", at = listOf(770, 154), right = true, hops = listOf(listOf(784, 146), listOf(796, 144), listOf(806, 142), listOf(814, 141), listOf(820, 141)), sheets = mapOf("pebble" to "pebble"))
    private val kite = GardenToy("kite", at = listOf(760, 154), roam = listOf(660, 840), sheets = mapOf("kite" to "kite"))
    private val busy = fires.copy(does = "fish", at = listOf(760, 154), things = emptyList(), wind = 1, games = listOf(kite, stones))

    /** Out on its board further than they see from where it began. */
    private val surfs = busy.copy(
        does = "surf", at = listOf(740, 150), right = false,
        things = listOf(GardenWith("surfboard", listOf(0, 1), rides = listOf(0, 1, 2, 3), sheet = "surfboard"), GardenWith("wave", listOf(-12, 4), front = true, rides = listOf(3), sheet = "wave")),
        way = listOf(GardenLeg(listOf(740, 150), 3_000), GardenLeg(listOf(740, 150), 6_000), GardenLeg(listOf(840, 142), 1_500), GardenLeg(listOf(840, 142), 4_000)),
    )

    /** @param knows the app has heard of the trip before they come */
    private fun ComposeUiTest.wereAtHome(on: GardenOuting, knows: Boolean) {
        far = true
        roamsThere = listOf(600, 860)
        show()
        check(inView("silo")) { "they were at home" }
        open = false
        settle()
        trip = on
        if (knows) learns("it is out there") { keeper.state.value.garden!!.outing?.isOut == true }
    }

    /** They come, and all of its pictures are here within a door's time, as on a fast line. */
    private fun ComposeUiTest.comeAgain() {
        open = true
        mainClock.advanceTimeByFrame()
        val end = System.nanoTime() + 10_000_000_000
        while (!keeper.state.value.run { garden?.outing?.let { out -> out.isOut && out.games.all { toy -> ready(GardenGame.Kind.of(toy.id)!!) != null } && out.things.all { it.id in things } } == true }) {
            check(System.nanoTime() < end) { "no answer" }
            Thread.sleep(3)
        }
        repeat(6) { mainClock.advanceTimeByFrame(); Thread.sleep(60) }
    }

    /** It is as far out as it goes. While the new view fades in the last one is there too, and it in both of them. */
    private fun ComposeUiTest.isFarOut() = onAllNodesWithTag("$GARDEN_TAG.it", useUnmergedTree = true).fetchSemanticsNodes().size == 1 && column("it") > 836

    private fun rides(knows: Boolean) = runComposeUiTest {
        wereAtHome(surfs, knows)
        comeAgain()
        watch(20_000, "it is out there") { isFarOut() }
        assertTrue(inView("it"), "they go along with it")
    }

    @Test
    fun `whoever comes to it for the first time while it rides goes along with it`() = rides(knows = false)

    @Test
    fun `and so does whoever has heard of that before`() = rides(knows = true)

    @Test
    fun `there is something to play with it from the first time on`() = runComposeUiTest {
        wereAtHome(busy, knows = false)
        comeAgain()
        pass(2_000)
        bubbles("play")
        assertTrue(inView("it") && round().size > 1, "it is there, and so is what there is to play: ${round()}")
    }

    @Test
    fun `what they wish for from elsewhere is played before their eyes, also where nobody has heard of the trip yet`() = runComposeUiTest {
        wereAtHome(surfs, knows = false)
        visit.play(GardenGame.Kind.STONES)
        comeAgain()
        watch(40_000, "it begins") { there("hand") }
        assertTrue(inView("it"))
        tap("enough")
        watch(60_000, "it is out there again") { isFarOut() }
        assertTrue(inView("it"), "whoever has played with it goes along")
    }
}
