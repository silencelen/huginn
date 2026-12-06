package com.silencelen.huginn

import com.silencelen.huginn.data.Project
import com.silencelen.huginn.data.ProjectList
import com.silencelen.huginn.data.ProjectPendingChange
import com.silencelen.huginn.data.ProjectRow
import com.silencelen.huginn.ui.PendingChangeRules
import com.silencelen.huginn.ui.ProjectRules
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A lead's proposal never spawns a duplicate of a member already running: the
 * daemon refuses a proposed role that names a running member and lists it on the
 * change as `duplicates`, each with the member and the reason. Both shells draw
 * the card from [PendingChangeRules], so what it says is decided (and read) here.
 */
class PendingDuplicatesTest {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private val dupes = """[
        {"role":"appstores","member":"appstores","name":"appstores","memberRole":"iphone-merge","reason":"duplicates appstores, already running as iphone-merge: the role appstores is its name"},
        {"role":"andvari-release","member":"andvari-release","name":"andvari-release","memberRole":"release","reason":"duplicates andvari-release, already running as release: the role andvari-release is its name"}
    ]"""

    private fun change(added: String = "[]"): ProjectPendingChange = json.decodeFromString<ProjectList>(
        """{"projects":[{"id":"p1","name":"x","slug":"x","status":"active","pendingChange":{
            "rev":2,"token":"t","summary":"the release cluster","added":$added,"removed":[],"changed":[],
            "duplicates":$dupes,"problem":"nothing here can be approved","receivedAt":1}}]}""",
    ).projects[0].pendingChange!!

    @Test
    fun `a change decodes its refused duplicates, each with the member it duplicates and the reason`() {
        val c = change()
        assertEquals(listOf("appstores", "andvari-release"), c.duplicates.map { it.role })
        assertEquals(listOf("iphone-merge", "release"), c.duplicates.map { it.memberRole })
        assertEquals("andvari-release", c.duplicates[1].name)
        assertTrue(c.duplicates[0].reason.contains("appstores"))
    }

    @Test
    fun `the card lists every refused role with its reason, under its own heading`() {
        val lines = PendingChangeRules.lines(change())
        assertTrue(PendingChangeRules.NOT_SPAWNED in lines, lines.toString())
        assertTrue(lines.any { it.contains("andvari-release") && it.contains("already running as release") }, lines.toString())
        assertEquals("2 not spawned", PendingChangeRules.countWords(change()))
        assertEquals(emptyList(), PendingChangeRules.textRoles(change()), "a refused role has no text Approve would type")
    }

    @Test
    fun `when every role is refused there is nothing to approve, and the card says why`() {
        assertEquals(PendingChangeRules.NOTHING_LEFT, PendingChangeRules.approvable(change()))
    }

    @Test
    fun `a new role beside refused ones is approvable - only it spawns`() {
        val mixed = change(added = """[{"role":"docs","firstPrompt":"Write the user guide for the vault"}]""")
        assertNull(PendingChangeRules.approvable(mixed))
        assertEquals("1 added · 2 not spawned", PendingChangeRules.countWords(mixed))
    }

    @Test
    fun `a daemon that sends no duplicates draws the card exactly as before`() {
        val plain = json.decodeFromString<ProjectList>(
            """{"projects":[{"id":"p1","pendingChange":{"rev":1,"token":"t","added":[{"role":"docs","firstPrompt":"x"}]}}]}""",
        ).projects[0].pendingChange!!
        assertEquals(emptyList(), plain.duplicates)
        assertFalse(PendingChangeRules.lines(plain).contains(PendingChangeRules.NOT_SPAWNED))
        assertNull(PendingChangeRules.approvable(plain))
    }

    @Test
    fun `no Spawn card is offered for a proposal beside running members - the daemon refuses that spawn`() {
        val proposal = """"status":"proposed","manifest":{"rev":1,"sessions":[{"role":"builder","firstPrompt":"build the vault"}]}"""
        val empty = json.decodeFromString<Project>("{$proposal}")
        assertTrue(ProjectRules.hasProposal(empty), "a first spawn with nobody running is offered as before")
        val adopted = json.decodeFromString<Project>(
            """{$proposal,"members":[{"role":"merge","name":"lane-c","claudeName":"lane-c"}]}""",
        )
        assertFalse(ProjectRules.hasProposal(adopted))
        val windingDown = json.decodeFromString<Project>(
            """{$proposal,"members":[{"role":"merge","name":"lane-c","claudeName":"lane-c","endedAt":5}]}""",
        )
        assertTrue(ProjectRules.hasProposal(windingDown), "a member asked to wrap up is not running on")
        assertTrue(ProjectRules.hasProposal(json.decodeFromString<ProjectRow>("""{"status":"proposed","manifestRev":1}""")))
        assertFalse(ProjectRules.hasProposal(json.decodeFromString<ProjectRow>("""{"status":"proposed","manifestRev":1,"memberCount":1}""")))
    }
}
