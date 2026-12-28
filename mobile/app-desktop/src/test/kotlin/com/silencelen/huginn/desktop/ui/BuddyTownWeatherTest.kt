package com.silencelen.huginn.desktop.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteractionCollection
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.Buddy
import com.silencelen.huginn.data.BuddyCredit
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.BuddyPlace
import com.silencelen.huginn.data.BuddySettings
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.BuddyTown
import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.data.GardenPicture
import com.silencelen.huginn.ui.buddy.BuddyInWords
import com.silencelen.huginn.ui.theme.HuginnTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What the buddy's page says of the weather in the town of its garden, and beside that whose data it is, with the way there. */
@OptIn(ExperimentalTestApi::class)
class BuddyTownWeatherTest {
    private val meteo = BuddyCredit("Weather data by Open-Meteo.com", "https://open-meteo.com/")
    private val names = BuddyCredit("Names by GeoNames", "https://www.geonames.org/")
    private var weather by mutableStateOf<String?>(GardenPicture.RAIN)
    private var town by mutableStateOf<String?>("Oslo")
    private var credit by mutableStateOf(listOf(meteo, names))
    private val opened = mutableListOf<String>()

    private fun ComposeUiTest.page() = setContent {
        val view = BuddyView(
            family = "f", hatched = true, buddy = Buddy(name = "Skaii", stage = "grown", mood = BuddyMood(pose = "idle", mood = "content", energy = 64)),
            settings = BuddySettings(place = town?.let { BuddyPlace(it, country = "Norway") }), town = town?.let { BuddyTown(credit) },
        )
        CompositionLocalProvider(LocalUriHandler provides object : UriHandler { override fun openUri(uri: String) { opened += uri } }) {
            HuginnTheme(darkTheme = true) {
                Box(Modifier.size(360.dp, 700.dp)) {
                    BuddyInWords(BuddyState(available = true, view = view), 1_800_000_000_000L, wrong = null, weather = weather, hint = HINT)
                }
            }
        }
    }
    private fun ComposeUiTest.said(tag: String): String? = onAllNodesWithTag(tag).fetchSemanticsNodes().singleOrNull()?.config?.get(SemanticsProperties.Text)?.joinToString("") { it.text }
    private fun ComposeUiTest.links(): SemanticsNodeInteractionCollection = onAllNodes(hasClickAction() and hasAnyAncestor(hasTestTag(CREDIT)), useUnmergedTree = true)

    @Test
    fun `under the rain there is whose data that is and each of them leads there`() = runComposeUiTest {
        page()
        assertEquals("It is raining in Oslo.", said(LINE))
        assertEquals("Weather data by Open-Meteo.com · Names by GeoNames", said(CREDIT))
        assertEquals(2, links().fetchSemanticsNodes().size)
        links()[0].performClick()
        assertEquals(listOf("https://open-meteo.com/"), opened)
        links()[1].performClick()
        assertEquals(listOf("https://open-meteo.com/", "https://www.geonames.org/"), opened)
        // Right under it, and in letters that are smaller.
        fun of(tag: String) = onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
        assertTrue(of(CREDIT).top - of(LINE).bottom in 0f..12f && of(CREDIT).height < of(LINE).height, "${of(LINE)}, ${of(CREDIT)}")
        weather = GardenPicture.SNOW
        waitForIdle()
        assertEquals("It is snowing in Oslo.", said(LINE))
        assertEquals("Weather data by Open-Meteo.com · Names by GeoNames", said(CREDIT))
    }

    @Test
    fun `where nothing falls there is only whose sky that is and without a town there is neither`() = runComposeUiTest {
        page()
        for (none in listOf(GardenPicture.GREY, GardenPicture.MIST, null, "hail")) {
            weather = none
            waitForIdle()
            assertEquals(null to "Weather data by Open-Meteo.com · Names by GeoNames", said(LINE) to said(CREDIT), "$none")
        }
        weather = GardenPicture.RAIN
        waitForIdle()
        assertEquals("It is raining in Oslo.", said(LINE))
        town = null
        waitForIdle()
        assertEquals(null to null, said(LINE) to said(CREDIT))
    }

    @Test
    fun `trouble on the server is said instead and that is nobody else's word`() = runComposeUiTest {
        weather = GardenPicture.STORM
        page()
        assertEquals("There is a storm: the server can't keep up.", said(LINE))
        // The light and what lies on the ground are the town's all the same: that is said at the end of the card, and not beside this.
        assertEquals("Weather data by Open-Meteo.com · Names by GeoNames", said(CREDIT))
        assertTrue(onNodeWithTag(CREDIT).fetchSemanticsNode().boundsInRoot.top >= onNodeWithText(HINT).fetchSemanticsNode().boundsInRoot.bottom)
        town = null
        waitForIdle()
        assertEquals("There is a storm: the server can't keep up." to null, said(LINE) to said(CREDIT))
    }

    @Test
    fun `where nobody is to be named there are only the words`() = runComposeUiTest {
        credit = emptyList()
        page()
        assertEquals("It is raining in Oslo." to null, said(LINE) to said(CREDIT))
    }

    private companion object {
        const val LINE = "buddy.page.weather"
        const val CREDIT = "buddy.town.credit"
        /** The last of all that is there to be read, but for whose data that is. */
        const val HINT = "Tap it to see what you can do."
    }
}
