package com.silencelen.huginn

import com.silencelen.huginn.buddy.PhoneBuddy
import com.silencelen.huginn.data.Garden
import com.silencelen.huginn.data.GardenKin
import com.silencelen.huginn.data.GardenState
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.ui.buddy.GardenCard
import io.ktor.client.engine.mock.respond
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** When a phone introduces somebody to one that has hatched there, and when its certificate goes from the screen by itself. */
@OptIn(ExperimentalCoroutinesApi::class)
class BirthOnPhoneTest {
    private val scope = CoroutineScope(StandardTestDispatcher())
    private var generation = 1
    private var laid = true
    private val client = HuginnClient({ "http://appd.test" }, { "t" }, transport = mockTransport { r ->
        when (r.url.encodedPath) {
            "/v1/garden/birth" -> respond("""{"generation":${r.url.parameters["generation"]},"name":"N"}""")
            "/v1/buddy/treat" -> respond("""{"needsConfirm":true,"warning":"This feast uses Opus time."}""")
            "/v1/buddy/hatch" -> { generation++; laid = false; respond(view()) }
            "/v1/buddy/sheet" -> respond("""{"key":"${r.url.parameters["of"]}$generation","size":2,"palette":{"r":"#cc2200"},"frames":[["r.",".r"]],"clips":{"now":[[0,500]],"waiting":[[0,900]],"hatching":[[0,100]]}}""")
            else -> respond(view())
        }
    })
    private fun view() = """{"family":"f","hatched":true,"canHatch":$laid,${if (laid) """"egg":{"laidAt":5},""" else ""}"buddy":{"name":"N","generation":$generation},"sheets":{"buddy":"b$generation"${if (laid) ""","egg":"e$generation"""" else ""}}}"""
    private val buddy = PhoneBuddy(client, flowOf(true), flowOf(true), flowOf(true), scope, now = { 0 })

    @After fun end() = scope.cancel()

    private val family = listOf(GardenKin(generation = 1, name = "Tisail"), GardenKin(generation = 2, name = "Skaii", living = true))
    private val garden = GardenState(garden = Garden(family = family))
    private fun meets(garden: GardenState? = null, meadow: Boolean = false, inFront: Boolean = true) = buddy.introduces(born = 2, garden = garden, meadow = meadow, inFront = inFront, still = false)

    @Test
    fun `it is introduced in its meadow and in its garden, and nowhere else`() {
        buddy.meadowInFront = true
        assertTrue(meets(meadow = true))
        assertTrue(meets(garden = garden))
        assertFalse("over a chat, or a list", meets())
        // Its meadow can be open over its garden.
        buddy.visit.show(GardenCard.Elder(1))
        assertFalse(meets(garden = garden))
        assertTrue(meets(garden = garden, meadow = true))
    }

    @Test
    fun `and not over a dialog, a menu or a sheet there, whatever that asks`() {
        // The app's own window has not got the focus while its meadow is open: that is a window before it.
        assertFalse(meets(garden = garden, inFront = false))
        buddy.meadowInFront = true
        assertTrue(meets(meadow = true, inFront = false))
        buddy.meadowInFront = false
        assertFalse(meets(garden = garden, meadow = true))
    }

    @Test
    fun `an egg pressed open that opened where nobody saw it introduces whoever came out of it later`() = runBlocking {
        buddy.keeper.refresh()
        buddy.keeper.hatch()
        // Under a conversation, say, or on its way as the meadow was closed.
        assertNull("not before it is open", buddy.keeper.state.value.born)
        buddy.keeper.acted(there(buddy.keeper.state.value.opening).id)
        buddy.keeper.refresh()
        assertEquals(2, buddy.keeper.state.value.born)
    }
    private fun <T : Any> there(it: T?): T { assertNotNull(it); return it!! }

    @Test
    fun `it goes from the screen as the app goes somewhere else, and to another server`() = runBlocking {
        buddy.keeper.refresh()
        buddy.births.show(1)
        assertEquals(1, buddy.births.open)
        buddy.unasked()
        assertNull(buddy.births.open)
        buddy.births.show(1)
        buddy.moved()
        assertNull(buddy.births.open)
    }
}
