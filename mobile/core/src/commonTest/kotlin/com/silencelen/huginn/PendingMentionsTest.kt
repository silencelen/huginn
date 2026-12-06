package com.silencelen.huginn

import com.silencelen.huginn.data.ProjectList
import com.silencelen.huginn.data.ProjectPendingChange
import com.silencelen.huginn.ui.PendingChangeRules
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A proposed role whose first prompt only MENTIONS a running member is not a
 * duplicate: the daemon spawns it on Approve and sends the mention as a note
 * (`mentions`), which the card shows beside the role so the person can decide.
 */
class PendingMentionsTest {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private fun change(extra: String): ProjectPendingChange = json.decodeFromString<ProjectList>(
        """{"projects":[{"id":"p1","name":"x","slug":"x","status":"active","pendingChange":{
            "rev":2,"token":"t","summary":"two more lanes","removed":[],"changed":[],
            "added":[{"role":"qa","firstPrompt":"Test every build that iphone-merge lands."},
                     {"role":"translations","firstPrompt":"Translate the app strings."}]$extra}}]}""",
    ).projects[0].pendingChange!!

    @Test
    fun `a mention is a note beside its role, and the role is still approvable`() {
        val c = change(""","mentions":[{"role":"qa","members":["appstores"],"note":"mentions appstores, already running"}]""")
        assertEquals(listOf("appstores"), c.mentions.single().members)
        assertEquals("mentions appstores, already running", PendingChangeRules.noteFor(c, "qa"))
        assertNull(PendingChangeRules.noteFor(c, "translations"))
        val added = PendingChangeRules.sections(c).single { it.heading == PendingChangeRules.ADDED }.rows
        assertTrue(added[0].meta!!.endsWith(" · mentions appstores, already running"), added[0].meta)
        assertEquals(PendingChangeRules.metaLine(c.added[1]), added[1].meta)
        assertTrue(PendingChangeRules.lines(c).any { it.contains("mentions appstores, already running") })
        assertEquals("2 added", PendingChangeRules.countWords(c))
        assertNull(PendingChangeRules.approvable(c))
    }

    @Test
    fun `a daemon that sends no mentions draws the rows exactly as before`() {
        val c = change("")
        assertEquals(emptyList(), c.mentions)
        val added = PendingChangeRules.sections(c).single { it.heading == PendingChangeRules.ADDED }.rows
        assertEquals(c.added.map { PendingChangeRules.metaLine(it) }, added.map { it.meta })
    }
}
