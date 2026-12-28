package com.cricketsim.server

/**
 * Patch 544: the sound of a side call, mixed on the server.
 *
 * WHY IT IS MIXED HERE. The phone plays one voice at a time - it has one player, and three or more voices handed to it one after another
 * would come out in sequence rather than together, which is not a conversation. Handing the streams to the phone to mix would mean a mixer
 * on every phone, in the audio path that a blind player depends on, and it would still arrive as several held requests per speaker. So the
 * server adds the voices together and every phone gets one stream, exactly the one it already knows how to play: the phone's audio path is
 * not touched by a team call at all.
 *
 * WHAT IT COSTS. A quarter of a second of 16 kHz voice is four thousand samples. Six people in a call is five speakers added into each of six
 * listeners' buffers, which is about a hundred thousand integer additions per quarter second - nothing, on the same one CPU that runs the
 * match. The bytes on the wire do not change: each phone still sends four chunks a second, and receives at most four, because a mixed chunk is
 * the same size as a single one.
 *
 * NOTHING IS KEPT. A speaker's chunk waits in memory only until the next tick takes it, and a listener's mixed chunk waits in the same queue
 * an ordinary chunk waits in. There is no recording of anybody's voice anywhere, which is the promise the two person call already makes.
 *
 * THE COMPRESSOR. This is the app's own IMA ADPCM (Adpcm.kt, patch 524), ported so the server can open a chunk to add it and close it again.
 * The two must stay byte for byte compatible: the format is the same four bits a sample with a three byte header carrying the predictor and
 * the step index, and a chunk stands on its own so a lost one takes nothing with it. tools/server_test/CallMixTest.kt checks the port against
 * the same rules the phone's own checker does (tools/check_call_audio.js).
 */
object CallMix {
    /** How many samples one chunk carries: a quarter of a second at the rate the phone records at. */
    const val SAMPLES = 4_000

    /** The IMA step table, in the standard's own order. */
    private val STEP = intArrayOf(
        7, 8, 9, 10, 11, 12, 13, 14, 16, 17, 19, 21, 23, 25, 28, 31, 34, 37, 41, 45, 50, 55, 60, 66, 73, 80, 88, 97, 107, 118,
        130, 143, 157, 173, 190, 209, 230, 253, 279, 307, 337, 371, 408, 449, 494, 544, 598, 658, 724, 796, 876, 963, 1060, 1166, 1282,
        1411, 1552, 1707, 1878, 2066, 2272, 2499, 2749, 3024, 3327, 3660, 4026, 4428, 4871, 5358, 5894, 6484, 7132, 7845, 8630, 9493,
        10442, 11487, 12635, 13899, 15289, 16818, 18500, 20350, 22385, 24623, 27086, 29794, 32767
    )

    /** How far the step moves for each of the eight code values. */
    private val INDEX = intArrayOf(-1, -1, -1, -1, 2, 4, 6, 8, -1, -1, -1, -1, 2, 4, 6, 8)

    /** The most a step index may be: the last entry of the table. */
    private const val MAX_INDEX = 88

    /** Three bytes of header: the predicted sample (two, little endian) and the step index (one). */
    private const val HEADER = 3

    /** Patch 665: the two bytes of length in front of each chunk in a batch. See [frame] and [unframe] at the end of this file. */
    const val FRAME_HEADER = 2

    /** The encoder's and the decoder's shared state, which the header carries into every chunk. */
    class State {
        var predictor: Int = 0
        var index: Int = 0
    }

    /** How many bytes [samples] samples take, header included. */
    fun sizeFor(samples: Int): Int = HEADER + (samples + 1) / 2

    /** One chunk: [count] samples of [pcm] from [offset], compressed, with the state at the start of the chunk in the header. */
    fun encode(pcm: ShortArray, offset: Int, count: Int, state: State): ByteArray {
        val out = ByteArray(sizeFor(count))
        out[0] = (state.predictor and 0xFF).toByte()
        out[1] = ((state.predictor shr 8) and 0xFF).toByte()
        out[2] = state.index.toByte()
        var pos = HEADER
        var i = 0
        while (i < count) {
            val low = encodeOne(pcm[offset + i].toInt(), state)
            var high = 0
            if (i + 1 < count) high = encodeOne(pcm[offset + i + 1].toInt(), state)
            out[pos] = ((high shl 4) or low).toByte()
            pos++
            i += 2
        }
        return out
    }

    /** One sample into four bits, moving [state] on. */
    private fun encodeOne(sample: Int, state: State): Int {
        val step = STEP[state.index]
        var diff = sample - state.predictor
        var code = 0
        if (diff < 0) {
            code = 8
            diff = -diff
        }
        if (diff > 32767) diff = 32767
        var delta = 0
        if (diff >= step) {
            delta = 4
            diff -= step
        }
        if (diff >= (step shr 1)) {
            delta = delta or 2
            diff -= (step shr 1)
        }
        if (diff >= (step shr 2)) delta = delta or 1
        code = code or delta
        var moved = step shr 3
        if ((delta and 4) != 0) moved += step
        if ((delta and 2) != 0) moved += (step shr 1)
        if ((delta and 1) != 0) moved += (step shr 2)
        state.predictor = if ((code and 8) != 0) state.predictor - moved else state.predictor + moved
        if (state.predictor > 32767) state.predictor = 32767
        if (state.predictor < -32768) state.predictor = -32768
        state.index += INDEX[delta]
        if (state.index < 0) state.index = 0
        if (state.index > MAX_INDEX) state.index = MAX_INDEX
        return code and 0x0F
    }

    /** Decodes one chunk into [out] from the start; answers how many samples it held. A chunk too short to have a header answers none. */
    fun decode(bytes: ByteArray, out: ShortArray): Int {
        if (bytes.size <= HEADER) return 0
        val state = State()
        state.predictor = (bytes[0].toInt() and 0xFF) or ((bytes[1].toInt() and 0xFF) shl 8)
        if (state.predictor > 32767) state.predictor -= 65536
        state.index = (bytes[2].toInt() and 0xFF).coerceAtMost(MAX_INDEX)
        var written = 0
        var pos = HEADER
        while (pos < bytes.size && written < out.size) {
            val byte = bytes[pos].toInt() and 0xFF
            pos++
            out[written] = decodeOne(byte and 0x0F, state).toShort()
            written++
            if (written < out.size) {
                out[written] = decodeOne((byte shr 4) and 0x0F, state).toShort()
                written++
            }
        }
        return written
    }

    /** Four bits back into a sample, moving [state] on the same way the encoder did. */
    private fun decodeOne(code: Int, state: State): Int {
        val step = STEP[state.index]
        var moved = step shr 3
        if ((code and 4) != 0) moved += step
        if ((code and 2) != 0) moved += (step shr 1)
        if ((code and 1) != 0) moved += (step shr 2)
        state.predictor = if ((code and 8) != 0) state.predictor - moved else state.predictor + moved
        if (state.predictor > 32767) state.predictor = 32767
        if (state.predictor < -32768) state.predictor = -32768
        state.index += INDEX[code and 7]
        if (state.index < 0) state.index = 0
        if (state.index > MAX_INDEX) state.index = MAX_INDEX
        return state.predictor
    }

    /**
     * Adds [src] into [dst], [count] samples, and clips. Two people talking at once is louder than one, and a sum that runs past what a sample
     * holds would wrap round into a crackle, so it is held at the rail instead.
     */
    fun add(dst: ShortArray, src: ShortArray, count: Int) {
        val n = if (count < dst.size) count else dst.size
        for (i in 0 until n) {
            val sum = dst[i].toInt() + src[i].toInt()
            dst[i] = (if (sum > 32767) 32767 else if (sum < -32768) -32768 else sum).toShort()
        }
    }

    /** One mixed chunk: everything [speakers] said in the tick, added together, ready for one listener. */
    fun mix(speakers: List<ShortArray>): ByteArray {
        val mixed = ShortArray(SAMPLES)
        for (pcm in speakers) add(mixed, pcm, SAMPLES)
        return encode(mixed, 0, SAMPLES, State())
    }

    /**
     * Patch 665: several chunks in one answer, and several chunks in one request.
     *
     * WHY IT EXISTS. A call moved one quarter second of voice per request, each way, and each loop waited for its answer before it did anything else.
     * That is fine on a line whose round trip is shorter than a quarter of a second and hopeless on one whose round trip is longer: the phone can then
     * never carry voice faster than one chunk per round trip, so it falls further behind every second somebody speaks. One round trip carrying a
     * second of voice fixes that on the same road: no relay, no second connection, nothing to pay for and nothing new to explain.
     *
     * THE FORMAT. Nothing but a length and the bytes: two bytes, big endian, of the chunk's own length, then the chunk. A chunk already carries its own
     * three byte header (Adpcm.kt, patch 524), so a frame adds two bytes to the voice and changes nothing in it. The phone reads it back by the same rule
     * (Adpcm.kt, CallFrames), and tools/check_call_audio.js checks that the two still agree.
     */
    fun frame(chunks: List<ByteArray>): ByteArray {
        var size = 0
        for (chunk in chunks) size += FRAME_HEADER + chunk.size
        val out = ByteArray(size)
        var pos = 0
        for (chunk in chunks) {
            out[pos] = ((chunk.size shr 8) and 0xFF).toByte()
            out[pos + 1] = (chunk.size and 0xFF).toByte()
            pos += FRAME_HEADER
            System.arraycopy(chunk, 0, out, pos, chunk.size)
            pos += chunk.size
        }
        return out
    }

    /**
     * The frames in [bytes], in the order they were written. A frame whose length runs past what arrived is dropped along with everything after it: half
     * a chunk is noise, and the next request brings the next words. It cannot be asked to guess: a raw chunk can begin with bytes that look like a
     * length, which is why the answer says what it is in its content type (CallApi.hear) and the phone never has to guess.
     */
    fun unframe(bytes: ByteArray): List<ByteArray> {
        val out = ArrayList<ByteArray>()
        var pos = 0
        while (pos + FRAME_HEADER <= bytes.size) {
            val length = ((bytes[pos].toInt() and 0xFF) shl 8) or (bytes[pos + 1].toInt() and 0xFF)
            val start = pos + FRAME_HEADER
            if (length <= 0 || start + length > bytes.size) break
            out.add(bytes.copyOfRange(start, start + length))
            pos = start + length
        }
        return out
    }
}
