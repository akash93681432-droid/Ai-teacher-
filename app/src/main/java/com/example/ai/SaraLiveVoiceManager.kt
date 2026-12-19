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
import com.example.core.NetworkUtils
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
import java.util.concurrent.atomic.AtomicInteger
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
 * Streams 16kHz PCM mic input to LiveSession using `audio/pcm` (matching firebase-ai LiveSession)
 * and plays back 24kHz PCM female Hindi voice output with barge-in interruption and safe reconnect.
 */
@OptIn(PublicPreviewAPI::class)
class SaraLiveVoiceManager(
    private val scope: CoroutineScope,
    private val onTranscript: (LiveTranscriptEvent) -> Unit,
    private val isNetworkAvailable: () -> Boolean = { true }
) {
    companion object {
        private const val TAG = "SaraLiveVoice"
        private const val INPUT_SAMPLE_RATE = 16000
        private const val OUTPUT_SAMPLE_RATE = 24000
        private const val MAX_RECONNECT_ATTEMPTS = 3
        private const val LIVE_MODEL_NAME = "gemini-4-live"
        // Matches firebase-ai 18.1.0 LiveSession.recordUserAudio MIME type exactly
        private const val AUDIO_INPUT_MIME_TYPE = "audio/pcm"
    }

    private val _state = MutableStateFlow<LiveVoiceState>(LiveVoiceState.Idle)
    val state: StateFlow<LiveVoiceState> = _state.asStateFlow()

    private val _amplitude = MutableStateFlow(0f)
    val amplitude: StateFlow<Float> = _amplitude.asStateFlow()

    private val _isMuted = MutableStateFlow(false)
    val isMuted: StateFlow<Boolean> = _isMuted.asStateFlow()

    private val sessionGeneration = AtomicInteger(0)
    private val reconnectAttempts = AtomicInteger(0)
    private val audioLock = Any()

    @Volatile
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

    @Volatile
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
        reconnectAttempts.set(0)

        stopInternal(resetToIdle = false)
        val gen = sessionGeneration.incrementAndGet()
        sessionJob = scope.launch {
            connectWithRetry(generation = gen, startingAttempt = 0)
        }
    }

    fun sendTextPrompt(text: String) {
        val current = session ?: return
        if (current.isClosed()) {
            scheduleReconnect("कनेक्शन बंद था, फिर से जोड़ रहे हैं…")
            return
        }
        scope.launch(Dispatchers.IO) {
            try {
                current.send(content("user") { text(text) })
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Failed sending text to live session (cause=${e.cause})", e)
                if (current.isClosed()) {
                    scheduleReconnect("कनेक्शन टूट गया, फिर से जोड़ रहे हैं…")
                } else {
                    _state.value = LiveVoiceState.Error("संदेश भेजने में समस्या आई। कृपया फिर कोशिश करें।")
                }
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
        sessionGeneration.incrementAndGet()
        stopInternal(resetToIdle = true)
    }

    private fun scheduleReconnect(reasonLog: String) {
        if (userRequestedStop) return
        if (!isNetworkAvailable()) {
            Log.w(TAG, "$reasonLog (device offline)")
            stopInternal(resetToIdle = false)
            _state.value = LiveVoiceState.Error(NetworkUtils.OFFLINE_MESSAGE_HI)
            return
        }
        val nextAttempt = reconnectAttempts.incrementAndGet()
        if (nextAttempt > MAX_RECONNECT_ATTEMPTS) {
            Log.w(TAG, "$reasonLog (max reconnect attempts reached)")
            stopInternal(resetToIdle = false)
            _state.value = LiveVoiceState.Error(
                "कनेक्शन बार-बार टूट रहा है। कृपया नेटवर्क जाँचकर 'जोड़ें' दबाएँ।"
            )
            return
        }
        Log.w(TAG, "$reasonLog (attempt=$nextAttempt)")
        val nextGen = sessionGeneration.incrementAndGet()
        stopInternal(resetToIdle = false)
        sessionJob = scope.launch {
            delay(1000L * nextAttempt)
            connectWithRetry(generation = nextGen, startingAttempt = nextAttempt)
        }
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
                    if (!oldSession.isClosed()) {
                        oldSession.close()
                    }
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

    private suspend fun connectWithRetry(generation: Int, startingAttempt: Int) {
        var attempt = startingAttempt
        while (!userRequestedStop && generation == sessionGeneration.get() && attempt <= MAX_RECONNECT_ATTEMPTS) {
            if (!isNetworkAvailable()) {
                Log.w(TAG, "No active internet connection before LiveSession connect")
                _state.value = LiveVoiceState.Error(NetworkUtils.OFFLINE_MESSAGE_HI)
                return
            }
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
                if (userRequestedStop || generation != sessionGeneration.get()) {
                    withContext(Dispatchers.IO) {
                        try {
                            if (!newSession.isClosed()) newSession.close()
                        } catch (_: Exception) {
                        }
                    }
                    return
                }
                session = newSession

                initAudioTrack()
                startReceiveLoop(newSession, generation)
                startAudioCaptureLoop(newSession, generation)

                _state.value = LiveVoiceState.Listening

                // Optional starter greeting when launching from Kids Teacher activity
                val starter = initialGreetingPrompt
                initialGreetingPrompt = null
                if (!starter.isNullOrBlank() && !newSession.isClosed()) {
                    withContext(Dispatchers.IO) {
                        try {
                            newSession.send(content("user") { text(starter) })
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Log.w(TAG, "Failed sending initial greeting prompt: ${e.message}")
                        }
                    }
                }
                return
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (NetworkUtils.isAuthOrAppCheckError(e)) {
                    Log.e(TAG, "Live session auth/App Check failure (attempt=$attempt)", e)
                    _state.value = LiveVoiceState.Error(
                        "सेवा सत्यापन (App Check) में समस्या आई: ${e.localizedMessage ?: "403"}"
                    )
                    return
                }
                if (NetworkUtils.isNetworkOrDnsError(e)) {
                    val causeDesc = e.cause?.message ?: e.message ?: "DNS/network unavailable"
                    Log.w(TAG, "Live session network/DNS failure (attempt=$attempt): $causeDesc")
                    if (!isNetworkAvailable()) {
                        _state.value = LiveVoiceState.Error(NetworkUtils.OFFLINE_MESSAGE_HI)
                        return
                    }
                    // Allow only one quick retry for transient DNS glitches (e.g., EAI_AGAIN / EAI_NODATA)
                    if (attempt >= 1) {
                        _state.value = LiveVoiceState.Error(
                            NetworkUtils.userFacingNetworkMessage(e) ?: NetworkUtils.DNS_ERROR_MESSAGE_HI
                        )
                        return
                    }
                    attempt++
                    delay(1500L)
                    continue
                }
                Log.w(TAG, "Live session connect failed (attempt=$attempt, cause=${e.cause?.message ?: e.message})")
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

    private fun startReceiveLoop(liveSession: LiveSession, generation: Int) {
        receiveJob = scope.launch(Dispatchers.IO) {
            val modelTurnText = StringBuilder()
            val userTurnText = StringBuilder()
            try {
                liveSession.receive().collect { message: LiveServerMessage ->
                    if (generation != sessionGeneration.get() || userRequestedStop) return@collect
                    when (message) {
                        is LiveServerContent -> {
                            reconnectAttempts.set(0)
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
                if (!userRequestedStop && generation == sessionGeneration.get()) {
                    // Stop capture loop before reconnecting so sendAudioRealtime never hits a closed channel
                    recordJob?.cancel()
                    scheduleReconnect("LiveSession stream closed unexpectedly; reconnecting")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val netMsg = NetworkUtils.userFacingNetworkMessage(e)
                if (netMsg != null) {
                    Log.w(TAG, "LiveSession stream dropped due to network/DNS: ${e.cause?.message ?: e.message}")
                } else {
                    Log.e(TAG, "Error receiving from LiveSession (cause=${e.cause})", e)
                }
                if (!userRequestedStop && generation == sessionGeneration.get()) {
                    recordJob?.cancel()
                    releaseAudioHardware()
                    val detail = e.cause?.localizedMessage ?: e.localizedMessage
                    _state.value = LiveVoiceState.Error(
                        netMsg ?: if (!detail.isNullOrBlank()) {
                            "कनेक्शन टूट गया: $detail"
                        } else {
                            "कनेक्शन टूट गया। 'जोड़ें' दबाएँ।"
                        }
                    )
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun startAudioCaptureLoop(liveSession: LiveSession, generation: Int) {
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
            synchronized(audioLock) {
                if (userRequestedStop || generation != sessionGeneration.get()) {
                    recorder.release()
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
            }

            val pcmChunk = ByteArray(3200) // ~100ms at 16kHz 16-bit mono
            try {
                recorder.startRecording()
                while (isActive && !userRequestedStop && generation == sessionGeneration.get()) {
                    if (liveSession.isClosed() || session !== liveSession) {
                        Log.w(TAG, "LiveSession closed while recording; stopping audio capture loop")
                        break
                    }
                    val read = recorder.read(pcmChunk, 0, pcmChunk.size)
                    if (read > 0 && !_isMuted.value) {
                        val copy = pcmChunk.copyOf(read)
                        val rms = computeRmsAmplitude(copy)

                        if (_state.value !is LiveVoiceState.Speaking) {
                            _amplitude.value = rms
                        } else if (rms > 0.35f) {
                            flushAudioOutput()
                            _state.value = LiveVoiceState.Interrupted
                            _amplitude.value = rms
                        }

                        if (liveSession.isClosed() || session !== liveSession || generation != sessionGeneration.get()) {
                            break
                        }

                        try {
                            liveSession.sendAudioRealtime(
                                InlineData(
                                    data = copy,
                                    mimeType = AUDIO_INPUT_MIME_TYPE
                                )
                            )
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            val causeDesc = e.cause?.let { "${it::class.simpleName}: ${it.message}" } ?: e.message
                            Log.w(TAG, "sendAudioRealtime failed (isClosed=${liveSession.isClosed()}, cause=$causeDesc)", e)
                            if (!userRequestedStop && generation == sessionGeneration.get()) {
                                // Only reconnect/error if this generation is still active; don't crash capture loop abruptly
                                if (liveSession.isClosed()) {
                                    scheduleReconnect("WebSocket closed during sendAudioRealtime; reconnecting")
                                } else {
                                    _state.value = LiveVoiceState.Error(
                                        "आवाज़ भेजने में समस्या आई। 'फिर से जोड़ें' दबाएँ।"
                                    )
                                }
                            }
                            break
                        }
                    } else if (_isMuted.value) {
                        delay(40)
                    } else if (read < 0) {
                        Log.w(TAG, "AudioRecord read returned error code: $read")
                        delay(50)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Audio capture loop error (cause=${e.cause})", e)
                if (!userRequestedStop && generation == sessionGeneration.get()) {
                    _state.value = LiveVoiceState.Error("ऑडियो रिकॉर्डिंग में समस्या आई।")
                }
            } finally {
                synchronized(audioLock) {
                    if (audioRecord === recorder) {
                        try {
                            if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                                recorder.stop()
                            }
                        } catch (_: Exception) {
                        }
                        try {
                            recorder.release()
                        } catch (_: Exception) {
                        }
                        audioRecord = null
                    }
                }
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
        synchronized(audioLock) {
            try {
                echoCanceler?.release()
            } catch (_: Exception) {
            } finally {
                echoCanceler = null
            }
            try {
                noiseSuppressor?.release()
            } catch (_: Exception) {
            } finally {
                noiseSuppressor = null
            }
            val recorder = audioRecord
            audioRecord = null
            if (recorder != null) {
                try {
                    if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                        recorder.stop()
                    }
                } catch (_: Exception) {
                }
                try {
                    recorder.release()
                } catch (_: Exception) {
                }
            }
            val track = audioTrack
            audioTrack = null
            if (track != null) {
                try {
                    track.pause()
                    track.flush()
                    track.release()
                } catch (_: Exception) {
                }
            }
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
