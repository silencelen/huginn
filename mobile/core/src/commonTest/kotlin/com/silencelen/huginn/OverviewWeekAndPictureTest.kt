package com.silencelen.huginn

import com.silencelen.huginn.data.SessionGraph
import com.silencelen.huginn.data.SessionOverview
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The part of the week and the picture of the day, as the server sends them and as an older one does not. */
class OverviewWeekAndPictureTest {
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

    @Test
    fun bothAreReadFromTheOverviewAndTheMap() {
        val beside = """"week":{"percent":14.27,"accounts":2,"since":1798538077},
            "picture":{"until":1798541400,"open":"wait","day":{"from":1798450200,"step":900,"work":[0,100],"wait":[0,0],"helpers":[0,3]},
            "life":{"from":1785585600,"step":43200,"work":[12],"wait":[70],"helpers":[]}}"""
        val o = json.decodeFromString<SessionOverview>("""{"name":"s",$beside}""")
        val g = json.decodeFromString<SessionGraph>("""{"name":"s",$beside}""")
        assertEquals(14.27, o.week?.percent)
        assertEquals(2, o.week?.accounts)
        assertEquals(1798538077L, o.week?.since)
        assertEquals(listOf(0, 3), o.picture?.day?.helpers)
        assertEquals(43200L, o.picture?.life?.step)
        assertEquals("wait", o.picture?.open)
        assertEquals(o.week, g.week)
        assertEquals(o.picture, g.picture)
    }

    @Test
    fun restAndOthersOnTheAccountAreReadWhereTheServerSaysThem() {
        val o = json.decodeFromString<SessionOverview>("""{"week":{"percent":3,"accounts":1,"since":null,"elsewhere":true},"picture":{"until":9,"open":"wait","restsAt":14409,"day":{"from":0,"step":900,"work":[1],"wait":[9],"rest":[90],"helpers":[]}}}""")
        assertEquals(true, o.week?.elsewhere)
        assertEquals(14_409L, o.picture?.restsAt)
        assertEquals(listOf(90), o.picture?.day?.rest)
    }

    @Test
    fun notKnownIsNotNothingAndAnOlderServerSaysNeither() {
        val o = json.decodeFromString<SessionOverview>("""{"week":{"percent":null,"accounts":0,"since":null},"picture":null}""")
        assertEquals(0, o.week?.accounts)
        assertNull(o.week?.percent)
        val old = json.decodeFromString<SessionGraph>("""{"unchanged":true,"cursor":{"size":5}}""")
        assertNull(old.week)
        assertNull(old.picture)
    }
}
