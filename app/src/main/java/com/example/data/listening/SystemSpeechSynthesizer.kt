package com.example.data.listening

import android.os.Handler
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.io.File
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal data class SystemTiming(val sampleRate: Int, val ranges: List<Pair<Int, Int>>)

internal class SystemSpeechSynthesizer(
    private val handler: Handler,
    private val engineFailed: (TextToSpeech) -> Unit,
) {
    private val mutex = Mutex()
    private var sequence = 0L
    @Volatile private var pending: Request? = null

    private class Request(val id: String, val result: CancellableContinuation<SystemTiming>) {
        var sampleRate = 0
        val ranges = mutableListOf<Pair<Int, Int>>()
    }

    fun install(engine: TextToSpeech) {
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = Unit
            override fun onBeginSynthesis(utteranceId: String?, sampleRateInHz: Int, audioFormat: Int, channelCount: Int) {
                handler.post { pending?.takeIf { it.id == utteranceId }?.sampleRate = sampleRateInHz }
            }

            override fun onRangeStart(utteranceId: String?, start: Int, end: Int, frame: Int) {
                handler.post { pending?.takeIf { it.id == utteranceId }?.ranges?.add(start to frame) }
            }

            override fun onDone(utteranceId: String?) { finish(engine, utteranceId, null) }

            @Deprecated("Android TTS callback")
            override fun onError(utteranceId: String?) { finish(engine, utteranceId, TextToSpeech.ERROR) }
            override fun onError(utteranceId: String?, errorCode: Int) { finish(engine, utteranceId, errorCode) }
        })
    }

    private fun finish(engine: TextToSpeech, id: String?, error: Int?) {
        handler.post {
            val request = pending?.takeIf { it.id == id } ?: return@post
            if (error == TextToSpeech.ERROR_SERVICE) engineFailed(engine)
            if (!request.result.isActive) return@post
            if (error != null) request.result.resumeWithException(IOException("朗读失败，请检查系统语音引擎"))
            else request.result.resume(SystemTiming(request.sampleRate, request.ranges.toList()))
        }
    }

    suspend fun synthesize(engine: TextToSpeech, key: SegmentKey, file: File, selectVoice: suspend () -> Unit): SystemTiming =
        mutex.withLock {
            withContext(Dispatchers.IO) {
                selectVoice()
                engine.setSpeechRate(key.pace)
                engine.setPitch(key.pitch)
                try {
                    suspendCancellableCoroutine { continuation ->
                        val request = Request("segment-${++sequence}", continuation)
                        pending = request
                        if (engine.synthesizeToFile(key.text, null, file, request.id) != TextToSpeech.SUCCESS) {
                            handler.post { engineFailed(engine) }
                            continuation.resumeWithException(IOException("朗读请求失败"))
                        }
                    }
                } finally {
                    if (pending?.result?.isCancelled == true) runCatching { engine.stop() }
                    pending = null
                }
            }
        }
}

internal fun wavSampleRate(file: File): Int = runCatching {
    file.inputStream().use { stream ->
        val header = ByteArray(28)
        java.io.DataInputStream(stream).readFully(header)
        if (String(header, 0, 4, Charsets.US_ASCII) != "RIFF" ||
            String(header, 8, 4, Charsets.US_ASCII) != "WAVE") return 0
        java.nio.ByteBuffer.wrap(header).order(java.nio.ByteOrder.LITTLE_ENDIAN).getInt(24).coerceAtLeast(0)
    }
}.getOrDefault(0)
