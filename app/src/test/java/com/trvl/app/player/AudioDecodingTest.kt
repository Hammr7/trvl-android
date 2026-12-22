package com.trvl.app.player

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioDecodingTest {
    private fun skip(mode: AudioDecoding, mime: String, name: String, inApp: Boolean = true, silent: Boolean = false) =
        skipDecoder(mode, mime, name, inApp, silent)

    @Test fun automaticPassesOverOnlyTheKnownAndFoundSilentOnes() {
        assertTrue(skip(AudioDecoding.AUTO, "audio/ac3", "OMX.google.ac3.decoder"))
        assertTrue(skip(AudioDecoding.AUTO, "audio/eac3-joc", "omx.google.eac3.decoder"))
        // Android's own decoders share the prefix and work.
        assertFalse(skip(AudioDecoding.AUTO, "audio/mp4a-latm", "OMX.google.aac.decoder"))
        assertFalse(skip(AudioDecoding.AUTO, "audio/ac3", "OMX.amlogic.ac3.decoder"))
        assertTrue(skip(AudioDecoding.AUTO, "audio/ac3", "OMX.amlogic.ac3.decoder", silent = true))
    }

    @Test fun neverLeavesATrackWithoutADecoder() {
        AudioDecoding.entries.forEach { assertFalse(skip(it, "audio/ac4", "c2.dolby.ac4", inApp = false, silent = true)) }
    }

    @Test fun deviceAndSoftwareAreAbsolute() {
        assertFalse(skip(AudioDecoding.DEVICE, "audio/ac3", "OMX.google.ac3.decoder", silent = true))
        assertTrue(skip(AudioDecoding.SOFTWARE, "audio/mp4a-latm", "c2.android.aac.decoder"))
    }

    private var stored: String? = null
    private fun record(system: String = "fw1") = DecoderRecord(system, stored) { stored = it }

    @Test fun aSilentDecoderIsRememberedOnceFfmpegProvesIt() {
        val r = record()
        assertTrue(r.silence("bad", "audio/ac3"))
        assertFalse("already known", r.silence("bad", "audio/ac3"))
        r.heardInApp("audio/ac3", afterUs = 200_000)
        val next = record()
        assertTrue(next.silent("bad", "audio/ac3"))
        assertFalse("other formats stay on the hardware", next.silent("bad", "audio/eac3"))
        assertFalse("new firmware starts over", record("fw2").silent("bad", "audio/ac3"))
    }

    @Test fun aSilentSceneProvesNothing() {
        val r = record()
        assertTrue(r.silence("fine", "audio/ac3"))
        r.heardInApp("audio/ac3", afterUs = 8_000_000)
        r.newPlayback()
        assertFalse(r.silent("fine", "audio/ac3"))
        assertFalse(record().silent("fine", "audio/ac3"))
    }

    @Test fun aDecoderThatOnceGaveSoundIsNotBroken() {
        record().heard("good", "audio/ac3")
        assertFalse(record().silence("good", "audio/ac3"))
        assertTrue("known for that format only", record().silence("good", "audio/eac3"))
    }

    @Test fun anUnreadableRecordStartsEmpty() {
        stored = "{\"system\":\"fw1\",\"broken\":3}"
        assertFalse(record().silent("bad", "audio/ac3"))
    }

    @Test fun meterTellsSilenceFromSound() {
        val m = SoundMeter()
        assertNull(m.peak)
        repeat(60) { m.add(0f, 100_000) }
        assertEquals(6_000_000, m.silentUs)
        m.add(0.5f, 100_000)
        assertEquals(0, m.silentUs)
        assertEquals(-6, decibels(m.peak!!))
        repeat(25) { m.add(0.1f, 100_000) }
        assertEquals("the peak fades after two seconds", -20, decibels(m.peak!!))
    }

    @Test fun peakReadsBothSampleFormatsAndLeavesTheBuffer() {
        val pcm = ByteBuffer.allocate(6).order(ByteOrder.nativeOrder()).putShort(10).putShort(-32768).putShort(5).apply { flip() }
        assertEquals(1f, peakLevel(pcm, float = false), 0f)
        assertEquals(6, pcm.remaining())
        val floats = ByteBuffer.allocate(8).order(ByteOrder.nativeOrder()).putFloat(-0.25f).putFloat(0.1f).apply { flip() }
        assertEquals(0.25f, peakLevel(floats, float = true), 0f)
    }
}
