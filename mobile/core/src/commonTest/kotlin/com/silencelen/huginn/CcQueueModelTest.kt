package com.silencelen.huginn

import com.silencelen.huginn.data.Screen
import com.silencelen.huginn.data.SessionList
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * `ccQueue` — the messages still waiting in Claude Code's own input queue — on
 * the session row and on /screen, decoded both ways round: present, explicitly
 * null (no transcript), and absent on an older daemon.
 */
class CcQueueModelTest {

    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

    @Test
    fun `a session row carries Claude Code's own queue, or nothing at all`() {
        val list = json.decodeFromString<SessionList>(
            """
            {"sessions":[
              {"name":"w1","ccQueue":{"certain":true,"items":[
                {"id":"0a1b2c3d4e5f","text":"please also do this","at":1795920000450,"system":false,"editable":true,"truncated":false},
                {"id":"ffeeddccbbaa","text":"<task-notification>…","at":1795920001000,"system":true,"editable":false,"truncated":true,"later":1}
              ]}},
              {"name":"shell","ccQueue":null},
              {"name":"legacy"}
            ]}
            """.trimIndent(),
        )
        val q = assertNotNull(list.sessions[0].ccQueue)
        assertTrue(q.certain)
        assertEquals(2, q.items.size)
        val typed = q.items[0]
        assertEquals("0a1b2c3d4e5f", typed.id)
        assertEquals("please also do this", typed.text)
        assertEquals(1_795_920_000_450L, typed.at)
        assertTrue(typed.editable)
        assertFalse(typed.system)
        assertFalse(typed.truncated)
        assertTrue(q.items[1].system)
        assertFalse(q.items[1].editable)
        assertTrue(q.items[1].truncated)
        assertNull(list.sessions[1].ccQueue, "no transcript")
        assertNull(list.sessions[2].ccQueue, "an older daemon")
    }

    @Test
    fun `screen carries the same queue, and a sparse item decodes to safe defaults`() {
        val scr = json.decodeFromString<Screen>(
            """{"width":80,"height":24,"ccQueue":{"items":[{"id":"x"}]}}""",
        )
        val q = assertNotNull(scr.ccQueue)
        assertFalse(q.certain, "absent certainty is not certainty")
        val item = q.items.single()
        assertEquals("x", item.id)
        assertEquals("", item.text)
        assertNull(item.at)
        assertFalse(item.editable, "absent is never editable")
        assertNull(json.decodeFromString<Screen>("""{"width":80,"height":24}""").ccQueue)
    }
}
