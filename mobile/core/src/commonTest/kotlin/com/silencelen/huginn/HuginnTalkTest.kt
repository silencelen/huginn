package com.silencelen.huginn

import com.silencelen.huginn.data.GardenSaid
import com.silencelen.huginn.ui.HuginnTalk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** When each of the signs is there in which Huginn and the buddy tell each other about the day. */
@OptIn(ExperimentalCoroutinesApi::class)
class HuginnTalkTest {
    private fun h(id: String) = GardenSaid(GardenSaid.HUGINN, id)
    private fun b(id: String) = GardenSaid(GardenSaid.BUDDY, id)
    private val all = MutableStateFlow(listOf(h("rain"), b("book"), h("star")))
    private val signs = ArrayList<Pair<Long, String?>>()
    private var lacks = emptySet<String>()

    /** What there is to be seen of it in so many milliseconds, and when each of that began. Null: nothing from then on. */
    private fun TestScope.seen(ms: Long, meanwhile: suspend () -> Unit = {}): List<Pair<Long, String?>> {
        val it = launch { HuginnTalk.goOn(all, { it.id !in lacks }) { signs += testScheduler.currentTime to it?.id } }
        val other = launch { meanwhile() }
        advanceTimeBy(ms)
        runCurrent()
        it.cancel()
        other.cancel()
        return signs.toList()
    }

    @Test
    fun `one sign after the other and after the last of them nothing for a while`() = runTest {
        val first = listOf(1_200L to "rain", 3_000L to null, 3_700L to "book", 5_500L to null, 6_200L to "star", 8_000L to null)
        assertEquals(first + first.map { (at, what) -> at + 20_800 to what }, seen(30_000))
    }

    @Test
    fun `what is said just as there is something else to tell is said to its end`() = runTest {
        assertEquals(
            listOf(1_200L to "rain", 3_000L to null, 3_700L to "book", 5_500L to null, 6_200L to "mill", 8_000L to null, 22_000L to "mill", 23_800L to null),
            seen(24_000) { delay(4_000); all.value = listOf(h("mill")) },
        )
    }

    @Test
    fun `and where nothing is said just then they begin with that`() = runTest {
        assertEquals(
            listOf(1_200L to "rain", 3_000L to null, 3_700L to "book", 5_500L to null, 6_200L to "star", 8_000L to null, 12_700L to "mill", 14_500L to null),
            seen(16_000) { delay(12_000); all.value = listOf(h("mill")) },
        )
    }

    @Test
    fun `a sign that cannot be shown is left out`() = runTest {
        lacks = setOf("star")
        assertEquals(listOf(1_200L to "rain", 3_000L to null, 3_700L to "book", 5_500L to null, 19_500L to "rain"), seen(20_000))
    }

    @Test
    fun `while there is none to be shown they wait for one`() = runTest {
        lacks = setOf("rain", "book", "star")
        assertEquals(listOf(5_700L to "mill", 7_500L to null), seen(9_000) { delay(5_000); all.value = listOf(h("mill")) })
        signs.clear()
        all.value = emptyList()
        assertEquals(emptyList(), seen(60_000))
    }

    @Test
    fun `it is known when all of it has been said or when there is nothing that could be`() = runTest {
        val said = ArrayList<Long>()
        val it = launch { HuginnTalk.goOn(all, { it.id !in lacks }, over = { said += testScheduler.currentTime }) {} }
        advanceTimeBy(30_000)
        assertEquals(listOf(8_000L, 28_800L), said)
        // What takes its place meanwhile is all there is from then on.
        lacks = setOf("mill")
        all.value = listOf(h("mill"))
        advanceTimeBy(2_000)
        assertEquals(3, said.size)
        it.cancel()
    }

    @Test
    fun `called away they stop in the middle of a word`() = runTest {
        assertEquals(listOf<Pair<Long, String?>>(1_200L to "rain"), seen(2_000))
        runCurrent()
        assertEquals(listOf(1_200L to "rain", 2_000L to null), signs)
    }
}
