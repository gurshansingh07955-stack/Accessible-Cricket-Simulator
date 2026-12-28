package com.cricketsim.server

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Patch 544: the side call's sound. The compressor is the app's own (Adpcm.kt, patch 524) ported to the server, so these check the port against the
 * same rules the phone's checker does (tools/check_call_audio.js): a chunk stands on its own, a chunk decodes to as many samples as were put in it,
 * and a chunk that is lost takes nothing with it. The mixing is checked as arithmetic, because that is all it is: voices added, and held at the rail
 * rather than wrapping round.
 */
class CallMixTest {

    /** A ramp is a fair test of a compressor: every step of the table gets used. */
    private fun ramp(amplitude: Int): ShortArray {
        val pcm = ShortArray(CallMix.SAMPLES)
        for (i in pcm.indices) pcm[i] = ((i * amplitude / CallMix.SAMPLES) - amplitude / 2).toShort()
        return pcm
    }

    @Test
    fun aChunkDecodesToTheSamplesThatWentIntoIt() {
        val bytes = CallMix.encode(ramp(8000), 0, CallMix.SAMPLES, CallMix.State())
        val out = ShortArray(CallMix.SAMPLES)
        val n = CallMix.decode(bytes, out)
        assertEquals("a chunk of a quarter second holds four thousand samples", CallMix.SAMPLES, n)
        assertEquals("a chunk is three header bytes and two samples a byte", 3 + CallMix.SAMPLES / 2, bytes.size)
    }

    @Test
    fun aChunkStandsOnItsOwn() {
        // Encoded with the state at its start in the header, so a chunk after a lost one decodes correctly from its own first bytes.
        val first = CallMix.encode(ramp(12000), 0, CallMix.SAMPLES, CallMix.State())
        val second = CallMix.encode(ramp(12000), 0, CallMix.SAMPLES, CallMix.State())
        val a = ShortArray(CallMix.SAMPLES)
        val b = ShortArray(CallMix.SAMPLES)
        CallMix.decode(first, a)
        CallMix.decode(second, b)
        assertEquals("the same chunk twice decodes the same way", a.toList(), b.toList())
    }

    @Test
    fun theQuietestChunkIsStillAChunk() {
        val silence = ShortArray(CallMix.SAMPLES)
        val bytes = CallMix.encode(silence, 0, CallMix.SAMPLES, CallMix.State())
        val out = ShortArray(CallMix.SAMPLES)
        val n = CallMix.decode(bytes, out)
        assertEquals(CallMix.SAMPLES, n)
        for (s in out) assertTrue("silence stays silent", s.toInt() in -2..2)
    }

    @Test
    fun voicesAreAddedAndHeldAtTheRail() {
        val dst = ShortArray(4)
        val src = ShortArray(4)
        dst[0] = 100; src[0] = -50
        dst[1] = 30_000; src[1] = 30_000
        dst[2] = -30_000; src[2] = -30_000
        dst[3] = 0; src[3] = 0
        CallMix.add(dst, src, 4)
        assertEquals("two people add up", 50, dst[0].toInt())
        assertEquals("a sum past the top is held, not wrapped round", 32_767, dst[1].toInt())
        assertEquals("a sum past the bottom is held too", -32_768, dst[2].toInt())
        assertEquals(0, dst[3].toInt())
    }

    @Test
    fun aMixedChunkIsLouderThanEitherVoiceAlone() {
        val one = ramp(6000)
        val two = ramp(6000)
        val mixed = ShortArray(CallMix.SAMPLES)
        CallMix.decode(CallMix.mix(listOf(one, two)), mixed)
        val alone = ShortArray(CallMix.SAMPLES)
        CallMix.decode(CallMix.encode(one, 0, CallMix.SAMPLES, CallMix.State()), alone)
        var mixedEnergy = 0L
        var aloneEnergy = 0L
        for (i in 0 until CallMix.SAMPLES) {
            mixedEnergy += Math.abs(mixed[i].toLong())
            aloneEnergy += Math.abs(alone[i].toLong())
        }
        assertTrue("two voices are louder than one: $mixedEnergy against $aloneEnergy", mixedEnergy > aloneEnergy * 3 / 2)
    }

    // Patch 665: several chunks in one request, each way. A batch is a length and the bytes, repeated, and it has to come back exactly as it went in:
    // a lost syllable is a lost syllable, but a chunk decoded from the wrong offset is a burst of noise.

    @Test
    fun aBatchCarriesEveryChunkItWasGiven() {
        val a = CallMix.encode(ramp(9000), 0, CallMix.SAMPLES, CallMix.State())
        val b = CallMix.encode(ramp(4000), 0, CallMix.SAMPLES, CallMix.State())
        val body = CallMix.frame(listOf(a, b))
        assertEquals("two frames are two headers longer than the two chunks", a.size + b.size + 2 * CallMix.FRAME_HEADER, body.size)
        val back = CallMix.unframe(body)
        assertEquals("both chunks come back", 2, back.size)
        assertEquals("in the order they were spoken", a.toList(), back[0].toList())
        assertEquals(b.toList(), back[1].toList())
    }

    @Test
    fun aFrameThatRunsPastTheEndIsDropped() {
        val a = CallMix.encode(ramp(9000), 0, CallMix.SAMPLES, CallMix.State())
        val body = CallMix.frame(listOf(a))
        val cut = body.copyOfRange(0, body.size - 100)
        assertEquals("half a chunk is not a chunk", 0, CallMix.unframe(cut).size)
    }

    @Test
    fun anEmptyBodyHoldsNoChunks() {
        assertTrue("nothing arrived, so nothing is a chunk", CallMix.unframe(ByteArray(0)).isEmpty())
        assertTrue("a single stray byte is not a header", CallMix.unframe(byteArrayOf(7)).isEmpty())
    }
}
