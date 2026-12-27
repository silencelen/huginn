package com.silencelen.huginn

import com.silencelen.huginn.data.BuddyPlace
import com.silencelen.huginn.data.BuddyPlaces
import com.silencelen.huginn.ui.BuddyTownSearch
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** What somebody pastes into the search for a town: it is a name on one line, and every letter of it is whole. */
@OptIn(ExperimentalCoroutinesApi::class)
class BuddyTownTypedTest {
    private val asked = mutableListOf<String>()
    private fun TestScope.search() = BuddyTownSearch(backgroundScope, towns = { asked += it; BuddyPlaces(listOf(BuddyPlace(it))) to null }, set = { null }).apply { open() }
    private val smile = "\uD83D\uDE00"

    @Test
    fun `a line break in it is a blank and so is whatever else is no letter`() = runTest {
        val s = search()
        for ((pasted, stands) in listOf(
            "New\nYork" to "New York", "New\r\nYork" to "New  York", "\tOslo\n" to " Oslo ", "Rio\u0000de\u007FJaneiro" to "Rio de Janeiro", "Bad\u0085Ems" to "Bad Ems", "Los\u2028Angeles\u2029" to "Los Angeles ",
        )) {
            s.type(pasted)
            assertEquals(stands, s.state.value!!.typed)
            advanceTimeBy(BuddyTownSearch.PAUSE_MS)
            runCurrent()
            assertEquals(stands.trim(), asked.last())
        }
        assertEquals(6, asked.size)
    }

    @Test
    fun `where it is too long it ends after a whole letter`() = runTest {
        val s = search()
        for ((pasted, stands) in listOf(
            "a".repeat(79) + smile to "a".repeat(79), "a".repeat(78) + smile to "a".repeat(78) + smile, "a".repeat(78) + smile + "b" to "a".repeat(78) + smile,
            smile.repeat(60) to smile.repeat(40), "a" + smile.repeat(60) to "a" + smile.repeat(39), "a".repeat(200) to "a".repeat(80),
        )) {
            s.type(pasted)
            assertEquals(stands, s.state.value!!.typed)
        }
    }
}
