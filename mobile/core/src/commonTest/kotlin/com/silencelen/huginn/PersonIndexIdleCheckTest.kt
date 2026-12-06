package com.silencelen.huginn

import com.silencelen.huginn.data.PersonIndex
import com.silencelen.huginn.data.PersonMark
import com.silencelen.huginn.ui.PersonIndexFeed
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.test.Test
import kotlin.test.assertNotNull

/**
 * Hostile check on the map's open gate (OverviewCadence.SETTLE_MS, 12-05).
 *
 * Both clients' `awaitOpened()` ends with [PersonIndexFeed.awaitIdle], and nothing
 * bounds the wait. `awaitIdle()` joins the feed's job, and that job folds every
 * `refresh()` that lands while an ask is in flight into one more ask. A tail page
 * that brings a message of the person's calls `refresh()` (SessionLoads on the
 * phone, SessionController on the desktop), so while messages keep landing faster
 * than the host answers the index, the job never ends, the gate never opens, and
 * the map's first fetch behind the other tabs never comes.
 */
class PersonIndexIdleCheckTest {

    private val index = PersonIndex(listOf(PersonMark(at = 10, ts = 1, text = "look")), size = 50)

    @Test
    fun awaitIdleEndsWhileMessagesKeepLanding() = runTest {
        var asks = 0
        // A huge session's index on a busy host: each ask takes 4 s to answer.
        val feed = PersonIndexFeed(backgroundScope) {
            asks++
            delay(4_000)
            index
        }
        feed.refresh() // the open's first ask, as the history's first page lands
        // A message every 3 s for as long as the test runs, each brought by the tail.
        backgroundScope.launch {
            while (true) {
                delay(3_000)
                feed.refresh()
            }
        }
        val idle = withTimeoutOrNull(300_000) { feed.awaitIdle() }
        assertNotNull(
            idle,
            "awaitIdle() still waiting after 5 minutes and $asks asks folded into one job: " +
                "the map's open gate never opens while messages keep landing",
        )
    }
}
