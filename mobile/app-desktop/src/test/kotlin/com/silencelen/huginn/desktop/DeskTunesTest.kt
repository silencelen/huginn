package com.silencelen.huginn.desktop

import com.silencelen.huginn.ui.TuneSound
import java.lang.reflect.Proxy
import java.util.concurrent.CopyOnWriteArrayList
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.Clip
import javax.sound.sampled.LineUnavailableException
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DeskTunesTest {
    private var format: AudioFormat? = null
    private var bytes = ByteArray(0)
    private var position = 0
    private val calls = CopyOnWriteArrayList<String>()

    /** A sound output that keeps what it is given. */
    private fun output(refuses: Boolean = false): Clip = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(Clip::class.java)) { _, method, args ->
        when (method.name) {
            "open" -> {
                if (refuses) throw LineUnavailableException("it is in use")
                calls += "open"
                format = args[0] as AudioFormat
                bytes = (args[1] as ByteArray).copyOfRange(args[2] as Int, (args[2] as Int) + (args[3] as Int))
                null
            }
            "getFramePosition" -> position
            // As one does whose device has gone.
            "close" -> { Thread.sleep(300); calls += "close"; null }
            else -> { calls += method.name; null }
        }
    } as Clip

    @Test
    fun `it gives every sample to the computer's output, and says how far that is`() {
        val run = assertNotNull(DeskTunes { output() }.play(shortArrayOf(0, 1, -1, 258, Short.MIN_VALUE, Short.MAX_VALUE)))
        assertContentEquals(byteArrayOf(0, 0, 1, 0, -1, -1, 2, 1, 0, -128, -1, 127), bytes)
        assertEquals(listOf("open", "start"), calls)
        assertEquals(listOf(TuneSound.RATE.toFloat(), 16, 1, 2, false), format!!.let { listOf(it.sampleRate, it.sampleSizeInBits, it.channels, it.frameSize, it.isBigEndian) })
        // The lowest sample is a sample, and not the loudest one the other way round.
        assertEquals(AudioFormat.Encoding.PCM_SIGNED, format!!.encoding)
        assertEquals(0, run.heard())
        position = 5
        assertEquals(5, run.heard())
        position = 6
        assertNull(run.heard(), "that was all")
        position = 3
        val before = System.nanoTime()
        run.stop()
        assertTrue(System.nanoTime() - before < 150_000_000, "nobody waits for the device")
        assertNull(run.heard())
        val end = before + 5_000_000_000
        while ("close" !in calls && System.nanoTime() < end) Thread.sleep(5)
        assertEquals("close", calls.last())
    }

    @Test
    fun `a computer that has no sound, or is using it, says so instead of failing`() {
        for (none in listOf<() -> Clip>({ throw IllegalArgumentException("no line") }, { throw LineUnavailableException() }, { output(refuses = true) }))
            assertNull(DeskTunes(none).play(ShortArray(100)))
        // The one these tests run on, whichever that is.
        DeskTunes().play(ShortArray(100))?.stop()
        assertEquals(AudioSystem.getMixerInfo().isEmpty(), DeskTunes().play(ShortArray(TuneSound.RATE)).let { it?.stop(); it == null })
    }
}
