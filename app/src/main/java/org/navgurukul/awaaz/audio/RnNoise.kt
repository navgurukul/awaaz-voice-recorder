package org.navgurukul.awaaz.audio

import android.util.Log

/**
 * RNNoise (Xiph, BSD-3), built from source in `src/main/cpp`: removes steady and changing background noise (fans, AC,
 * traffic, chatter) from speech. 48 kHz mono, frames of [FRAME] samples in 16-bit scale.
 */
class RnNoise : AutoCloseable {
    private var st = nativeCreate()

    /** De-noises [frame] in place. Returns how sure it is that the frame has a voice (0..1). */
    fun process(frame: FloatArray): Float {
        require(frame.size == FRAME)
        return nativeProcess(st, frame)
    }

    override fun close() { if (st != 0L) { nativeDestroy(st); st = 0 } }

    companion object {
        const val FRAME = 480

        /** False on the rare phone where the library can't load; Clean sound then skips only the noise step. */
        val available: Boolean by lazy {
            runCatching { System.loadLibrary("rnnoise_jni") }.onFailure { Log.w("RnNoise", "not available", it) }.isSuccess
        }

        @JvmStatic external fun nativeCreate(): Long
        @JvmStatic external fun nativeDestroy(st: Long)
        @JvmStatic external fun nativeProcess(st: Long, frame: FloatArray): Float
    }
}
