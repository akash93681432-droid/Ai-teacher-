package com.example.ai

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.util.Log
import com.example.data.AppLanguage
import com.example.data.AssistantMode
import com.example.data.SaraVoice
import com.google.firebase.Firebase
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.GenerativeBackend
import com.google.firebase.ai.type.InlineData
import com.google.firebase.ai.type.LiveServerContent
import com.google.firebase.ai.type.LiveServerMessage
import com.google.firebase.ai.type.LiveSession
import com.google.firebase.ai.type.PublicPreviewAPI
import com.google.firebase.ai.type.ResponseModality
import com.google.firebase.ai.type.SpeechConfig
import com.google.firebase.ai.type.Voice
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.liveGenerationConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

sealed interface LiveVoiceState {
    data object Idle : LiveVoiceState
    data object Connecting : LiveVoiceState
    data object Listening : LiveVoiceState
    data object Speaking : LiveVoiceState
    data object Interrupted : LiveVoiceState
    data class Reconnecting(val attempt: Int) : LiveVoiceState
    data class Error(val message: String) : LiveVoiceState
}

data class LiveTranscriptEvent(
    val isUser: Boolean,
    val text: String,
    val isTurnComplete: Boolean
)

/**
 * Real-time two-way audio manager using Firebase AI Logic Gemini Live API (`gemini-4-live`).
 * Streams 16kHz PCM mic input to LiveSession and plays back 24kHz PCM female Hindi voice output
 * with instant barge-in interruption and auto-reconnect.
 */
@OptIn(PublicPreviewAPI::class)
class SaraLiveVoiceManager(
    private val scope: CoroutineScope,
    private val onTranscript: (LiveTranscriptEvent) -> Unit
) {
    companion object {
        private const val TAG = "SaraLiveVoice"
        private const val INPUT_SAMPLE_RATE = 16000
        private const val OUTPUT_SAMPLE_RATE = 24000
        private const val MAX_RECONNECT_ATTEMPTS = 3
        private const val LIVE_MODEL_NAME = "gemini-4-live"
    }

    private val _state = MutableStateFlow<LiveVoiceState>(LiveVoiceState.Idle)
    val state: StateFlow<LiveVoiceState> = _state.asStateFlow()

    private val _amplitude = MutableStateFlow(0f)
    val amplitude: StateFlow<Float> = _amplitude.asStateFlow()

    private val _isMuted = MutableStateFlow(false)
    val isMuted: StateFlow<Boolean> = _isMuted.asStateFlow()

    private var session: LiveSession? = null
    private var audioRecord: AudioRecord? = null
    private var audioTrack: AudioTrack? = null
    private var echoCanceler: AcousticEchoCanceler? = null
    private var noiseSuppressor: NoiseSuppressor? = null

    private var sessionJob: Job? = null
    private var recordJob: Job? = null
    private var receiveJob: Job? = null

    private var activeMode: AssistantMode = AssistantMode.VOICE
    private var activeLanguage: AppLanguage = AppLanguage.HINDI
    private var activeVoice: SaraVoice = SaraVoice.AOEDE
    private var initialGreetingPrompt: String? = null
    private var userRequestedStop = false

    fun toggleMute() {
        _isMuted.value = !_isMuted.value
        if (_isMuted.value && _state.value is LiveVoiceState.Listening) {
            _amplitude.value = 0f
        }
    }

    fun startSession(
        mode: AssistantMode,
        language: AppLanguage,
        voice: SaraVoice,
        greetingPrompt: String? = null
    ) {
        activeMode = mode
        activeLanguage = language
        activeVoice = voice
        initialGreetingPrompt = greetingPrompt
        userRequestedStop = false
        _isMuted.value = false

        stopInternal(resetToIdle = false)
        sessionJob = scope.launch {
            connectWithRetry()
        }
    }

    fun sendTextPrompt(text: String) {
        val current = session ?: return
        scope.launch(Dispatchers.IO) {
            try {
                current.send(content("user") { text(text) })
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Failed sending text to live session", e)
                _state.value = LiveVoiceState.Error("संदेश भेजने में समस्या आई। कृपया फिर कोशिश करें।")
            }
        }
    }

    /**
     * Immediately interrupts Sara's current audio playback and keeps mic open for user input.
     */
    fun interrupt() {
        flushAudioOutput()
        _state.value = LiveVoiceState.Interrupted
        _amplitude.value = 0.05f
        scope.launch(Dispatchers.IO) {
            delay(350)
            if (_state.value is LiveVoiceState.Interrupted) {
                _state.value = LiveVoiceState.Listening
            }
        }
    }

    fun stopSession() {
        userRequestedStop = true
        stopInternal(resetToIdle = true)
    }

    private fun stopInternal(resetToIdle: Boolean) {
        recordJob?.cancel()
        receiveJob?.cancel()
        sessionJob?.cancel()
        recordJob = null
        receiveJob = null
        sessionJob = null

        releaseAudioHardware()

        val oldSession = session
        session = null
        if (oldSession != null) {
            scope.launch(Dispatchers.IO) {
                try {
                    oldSession.close()
                } catch (e: Exception) {
                    Log.w(TAG, "Error closing LiveSession: ${e.message}")
                }
            }
        }
        _amplitude.value = 0f
        if (resetToIdle) {
            _state.value = LiveVoiceState.Idle
        }
    }

    private suspend fun connectWithRetry() {
        var attempt = 0
        while (!userRequestedStop && attempt <= MAX_RECONNECT_ATTEMPTS) {
            _state.value = if (attempt == 0) {
                LiveVoiceState.Connecting
            } else {
                LiveVoiceState.Reconnecting(attempt)
            }
            try {
                val liveVoiceName = if (activeMode == AssistantMode.KIDS) {
                    SaraVoice.LEDA.apiName
                } else {
                    activeVoice.apiName
                }
                val liveConfig = liveGenerationConfig {
                    responseModality = ResponseModality.AUDIO
                    speechConfig = SpeechConfig(voice = Voice(liveVoiceName))
                }

                val liveModel = Firebase.ai(backend = GenerativeBackend.googleAI()).liveModel(
                    modelName = LIVE_MODEL_NAME,
                    generationConfig = liveConfig,
                    systemInstruction = content("system") {
                        text(SaraPrompts.voiceSystemPrompt(activeMode, activeLanguage))
                    }
                )

                val newSession = withContext(Dispatchers.IO) { liveModel.connect() }
                session = newSession

                initAudioTrack()
                startReceiveLoop(newSession)
                startAudioCaptureLoop(newSession)

                _state.value = LiveVoiceState.Listening

                // Optional starter greeting when launching from Kids Teacher activity
                val starter = initialGreetingPrompt
                initialGreetingPrompt = null
                if (!starter.isNullOrBlank()) {
                    withContext(Dispatchers.IO) {
                        newSession.send(content("user") { text(starter) })
                    }
                }
                return
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Live session connect failed (attempt $attempt)", e)
                val msg = e.message.orEmpty().lowercase()
                if ("app check" in msg || "403" in msg || "401" in msg || "permission" in msg) {
                    _state.value = LiveVoiceState.Error(
                        "सेवा सत्यापन (App Check) में समस्या आई: ${e.localizedMessage ?: "403"}"
                    )
                    return
                }
                attempt++
                if (attempt > MAX_RECONNECT_ATTEMPTS) {
                    _state.value = LiveVoiceState.Error(
                        "इंटरनेट या Live API से जुड़ नहीं सके। कृपया नेटवर्क जाँच कर फिर कोशिश करें।"
                    )
                    return
                }
                delay(1200L * attempt)
            }
        }
    }

    private fun startReceiveLoop(liveSession: LiveSession) {
        receiveJob = scope.launch(Dispatchers.IO) {
            val modelTurnText = StringBuilder()
            val userTurnText = StringBuilder()
            try {
                liveSession.receive().collect { message: LiveServerMessage ->
                    when (message) {
                        is LiveServerContent -> {
                            if (message.interrupted) {
                                flushAudioOutput()
                                _state.value = LiveVoiceState.Interrupted
                                modelTurnText.clear()
                            }

                            message.inputTranscription?.text?.let { chunk ->
                                if (chunk.isNotEmpty()) {
                                    userTurnText.append(chunk)
                                    onTranscript(LiveTranscriptEvent(true, userTurnText.toString(), false))
                                }
                            }

                            message.outputTranscription?.text?.let { chunk ->
                                if (chunk.isNotEmpty()) {
                                    modelTurnText.append(chunk)
                                    onTranscript(LiveTranscriptEvent(false, modelTurnText.toString(), false))
                                }
                            }

                            message.content?.parts?.forEach { part ->
                                // Check for inline PCM audio chunks
                                val data = (part as? com.google.firebase.ai.type.InlineDataPart)
                                if (data != null && data.mimeType.startsWith("audio/pcm")) {
                                    playPcmChunk(data.inlineData)
                                }
                                val textPart = (part as? com.google.firebase.ai.type.TextPart)
                                if (textPart != null && textPart.text.isNotBlank() && message.outputTranscription == null) {
                                    modelTurnText.append(textPart.text)
                                    onTranscript(LiveTranscriptEvent(false, modelTurnText.toString(), false))
                                }
                            }

                            if (message.turnComplete) {
                                if (userTurnText.isNotBlank()) {
                                    onTranscript(LiveTranscriptEvent(true, userTurnText.toString().trim(), true))
                                    userTurnText.clear()
                                }
                                if (modelTurnText.isNotBlank()) {
                                    onTranscript(LiveTranscriptEvent(false, modelTurnText.toString().trim(), true))
                                    modelTurnText.clear()
                                }
                                if (_state.value is LiveVoiceState.Speaking || _state.value is LiveVoiceState.Interrupted) {
                                    _state.value = LiveVoiceState.Listening
                                    _amplitude.value = 0.04f
                                }
                            }
                        }
                        else -> Unit
                    }
                }
                if (!userRequestedStop) {
                    Log.w(TAG, "LiveSession stream closed unexpectedly; attempting reconnect")
                    connectWithRetry()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Error receiving from LiveSession", e)
                if (!userRequestedStop) {
                    _state.value = LiveVoiceState.Error(
                        "कनेक्शन टूट गया। 'फिर से जोड़ें' दबाएँ।"
                    )
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun startAudioCaptureLoop(liveSession: LiveSession) {
        recordJob = scope.launch(Dispatchers.IO) {
            val minBufferSize = AudioRecord.getMinBufferSize(
                INPUT_SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            if (minBufferSize <= 0) {
                _state.value = LiveVoiceState.Error("माइक्रोफ़ोन बफ़र तैयार नहीं हो सका।")
                return@launch
            }
            val bufferSize = maxOf(minBufferSize * 2, 6400)
            val recorder = AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                INPUT_SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferSize
            )
            if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                recorder.release()
                _state.value = LiveVoiceState.Error("माइक्रोफ़ोन शुरू नहीं हो सका। कृपया अनुमति जाँचें।")
                return@launch
            }
            audioRecord = recorder

            try {
                if (AcousticEchoCanceler.isAvailable()) {
                    echoCanceler = AcousticEchoCanceler.create(recorder.audioSessionId)?.apply {
                        enabled = true
                    }
                }
                if (NoiseSuppressor.isAvailable()) {
                    noiseSuppressor = NoiseSuppressor.create(recorder.audioSessionId)?.apply {
                        enabled = true
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Optional audio FX unavailable: ${e.message}")
            }

            val pcmChunk = ByteArray(3200) // ~100ms at 16kHz 16-bit mono
            try {
                recorder.startRecording()
                while (isActive && !userRequestedStop) {
                    val read = recorder.read(pcmChunk, 0, pcmChunk.size)
                    if (read > 0 && !_isMuted.value) {
                        val copy = pcmChunk.copyOf(read)
                        val rms = computeRmsAmplitude(copy)

                        // Simple responsive visual amplitude when user is speaking
                        if (_state.value !is LiveVoiceState.Speaking) {
                            _amplitude.value = rms
                        } else if (rms > 0.35f) {
                            // Barge-in hint: user spoke loudly while Sara was talking
                            flushAudioOutput()
                            _state.value = LiveVoiceState.Interrupted
                            _amplitude.value = rms
                        }

                        liveSession.sendAudioRealtime(
                            InlineData(
                                data = copy,
                                mimeType = "audio/pcm;rate=$INPUT_SAMPLE_RATE"
                            )
                        )
                    } else if (_isMuted.value) {
                        delay(40)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Audio capture error", e)
                if (!userRequestedStop) {
                    _state.value = LiveVoiceState.Error("ऑडियो रिकॉर्डिंग में समस्या आई।")
                }
            } finally {
                try {
                    if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                        recorder.stop()
                    }
                } catch (_: Exception) {
                }
                recorder.release()
                if (audioRecord === recorder) audioRecord = null
            }
        }
    }

    private fun initAudioTrack() {
        val minBuf = AudioTrack.getMinBufferSize(
            OUTPUT_SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(4800)

        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(OUTPUT_SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(minBuf * 2)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()

        track.play()
        audioTrack = track
    }

    private fun playPcmChunk(pcmBytes: ByteArray) {
        val track = audioTrack ?: return
        if (pcmBytes.isEmpty()) return
        try {
            if (_state.value !is LiveVoiceState.Speaking) {
                _state.value = LiveVoiceState.Speaking
            }
            if (track.playState != AudioTrack.PLAYSTATE_PLAYING) {
                track.play()
            }
            track.write(pcmBytes, 0, pcmBytes.size)
            _amplitude.value = computeRmsAmplitude(pcmBytes).coerceAtLeast(0.22f)
        } catch (e: Exception) {
            Log.w(TAG, "AudioTrack write error: ${e.message}")
        }
    }

    private fun flushAudioOutput() {
        try {
            audioTrack?.pause()
            audioTrack?.flush()
            audioTrack?.play()
        } catch (e: Exception) {
            Log.w(TAG, "AudioTrack flush error: ${e.message}")
        }
    }

    private fun releaseAudioHardware() {
        try {
            echoCanceler?.release()
            echoCanceler = null
            noiseSuppressor?.release()
            noiseSuppressor = null
        } catch (_: Exception) {
        }
        try {
            audioRecord?.stop()
            audioRecord?.release()
        } catch (_: Exception) {
        } finally {
            audioRecord = null
        }
        try {
            audioTrack?.pause()
            audioTrack?.flush()
            audioTrack?.release()
        } catch (_: Exception) {
        } finally {
            audioTrack = null
        }
    }

    private fun computeRmsAmplitude(pcm16Le: ByteArray): Float {
        if (pcm16Le.size < 2) return 0f
        val shorts = ByteBuffer.wrap(pcm16Le).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val count = shorts.remaining()
        if (count == 0) return 0f
        var sumSq = 0.0
        for (i in 0 until count) {
            val sample = shorts.get(i).toDouble() / 32768.0
            sumSq += sample * sample
        }
        val rms = sqrt(sumSq / count).toFloat()
        return (rms * 3.8f).coerceIn(0f, 1f)
    }
}
