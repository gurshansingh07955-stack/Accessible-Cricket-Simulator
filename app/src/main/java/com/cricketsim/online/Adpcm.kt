package com.cricketsim.online

/**
 * Patch 524: the compressor that carries a voice call, and nothing else.
 *
 * WHY IT EXISTS AT ALL. A call sends the microphone up to the server four times a second. Raw 16 kHz speech is 32 KB every second, which on a
 * phone's data is 115 MB an hour, and on the free server is bandwidth nobody agreed to pay for. This is IMA ADPCM, the four-bit scheme a telephone
 * network has used for thirty years: four bits a sample instead of sixteen, so the same voice in a quarter of the bytes, with no library to add and
 * no decoder the server has to run (the server only ever moves the bytes).
 *
 * WHAT IT COSTS IN QUALITY. About 37 dB of signal to noise on a steady tone and about 25 dB on speech, which is a telephone, not a recording. It is
 * the right trade for a conversation and the wrong one for a voice message, which is why voice messages stay on the phone's own AAC recorder
 * (OnlineChat.kt) and are not touched by this.
 *
 * EACH CHUNK STANDS ON ITS OWN. Every chunk begins with the encoder's own state at the moment it started - the predicted sample and the step size -
 * so a chunk that is lost on the way takes nothing with it: the next one is decoded correctly from its own header. That is what makes a dropped
 * chunk a dropped syllable instead of a burst of noise that grows.
 *
 * The two directions are written as mirror images on purpose, and they are checked against each other by tools/check_call_audio.js.
 */
internal object Adpcm {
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

    /** The encoder's and the decoder's shared state. Kept across chunks so speech is not re-learnt every quarter second. */
    class State {
        var predictor: Int = 0
        var index: Int = 0
    }

    /** How many bytes [samples] samples of voice take, header included. */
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

    /** Decodes one chunk into [out] from [offset]; answers how many samples it held. A chunk too short to have a header answers none. */
    fun decode(bytes: ByteArray, out: ShortArray, offset: Int): Int {
        if (bytes.size <= HEADER) return 0
        val state = State()
        state.predictor = (bytes[0].toInt() and 0xFF) or ((bytes[1].toInt() and 0xFF) shl 8)
        if (state.predictor > 32767) state.predictor -= 65536
        state.index = (bytes[2].toInt() and 0xFF).coerceAtMost(MAX_INDEX)
        var written = 0
        var pos = HEADER
        while (pos < bytes.size) {
            val byte = bytes[pos].toInt() and 0xFF
            pos++
            if (written < out.size - offset) {
                out[offset + written] = decodeOne(byte and 0x0F, state).toShort()
                written++
            }
            if (written < out.size - offset) {
                out[offset + written] = decodeOne((byte shr 4) and 0x0F, state).toShort()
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
}

/**
 * Patch 666: several chunks in one request, each way, on the phone's side of the call.
 *
 * The server writes and reads the same format (CallMix.frame and CallMix.unframe), and tools/check_call_audio.js checks that the two still agree: two
 * bytes, big endian, of the chunk's own length, then the chunk. A frame adds two bytes to a chunk and changes nothing at all in the voice itself.
 *
 * WHY A CALL NEEDS IT. A call moved one quarter second of voice per request, each way, and each loop waited for its answer before it did anything else.
 * On a line whose round trip is longer than the quarter second a chunk lasts, that is slower than the voice being spoken, so the phone fell a little
 * further behind every second of the call and never caught up. One round trip carrying a second of voice keeps up on any line the game itself gets
 * through, and it does it on the same connection, with no relay and nothing to pay for.
 */
internal object CallFrames {
    /** The two bytes of length in front of each chunk. */
    const val HEADER = 2

    /** [chunks] written one after another, each with its length in front of it. */
    fun frame(chunks: List<ByteArray>): ByteArray {
        var size = 0
        for (chunk in chunks) size += HEADER + chunk.size
        val out = ByteArray(size)
        var pos = 0
        for (chunk in chunks) {
            out[pos] = ((chunk.size shr 8) and 0xFF).toByte()
            out[pos + 1] = (chunk.size and 0xFF).toByte()
            pos += HEADER
            System.arraycopy(chunk, 0, out, pos, chunk.size)
            pos += chunk.size
        }
        return out
    }

    /**
     * The chunks in [bytes], in the order they were written. A frame whose length runs past the end is dropped along with everything after it, which is
     * the right thing for speech: half a chunk is noise, and the next request brings the next words.
     */
    fun unframe(bytes: ByteArray): List<ByteArray> {
        val out = ArrayList<ByteArray>()
        var pos = 0
        while (pos + HEADER <= bytes.size) {
            val length = ((bytes[pos].toInt() and 0xFF) shl 8) or (bytes[pos + 1].toInt() and 0xFF)
            val start = pos + HEADER
            if (length <= 0 || start + length > bytes.size) break
            out.add(bytes.copyOfRange(start, start + length))
            pos = start + length
        }
        return out
    }
}
