package com.example.viewmodel

import android.app.Application
import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.ai.LiveTranscriptEvent
import com.example.ai.LiveVoiceState
import com.example.ai.MediaAttachment
import com.example.ai.MediaHelper
import com.example.ai.SaraAiRepository
import com.example.ai.SaraLiveVoiceManager
import com.example.core.NetworkUtils
import com.example.data.AppLanguage
import com.example.data.AppSettings
import com.example.data.AssistantMode
import com.example.data.Conversation
import com.example.data.FirestoreHistoryRepository
import com.example.data.KidsActivity
import com.example.data.SaraVoice
import com.example.data.SettingsStore
import com.example.data.UiMessage
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.UUID

sealed interface HistoryUiState {
    data object SignedOut : HistoryUiState
    data object Loading : HistoryUiState
    data class Success(val conversations: List<Conversation>) : HistoryUiState
    data class Error(val message: String) : HistoryUiState
}

class SaraViewModel(application: Application) : AndroidViewModel(application) {
    private val TAG = "SaraViewModel"

    private val settingsStore = SettingsStore(application)
    private val aiRepository = SaraAiRepository()
    private val historyRepo: FirestoreHistoryRepository? = try {
        FirestoreHistoryRepository(application)
    } catch (e: Exception) {
        Log.e(TAG, "Failed initializing FirestoreHistoryRepository", e)
        null
    }

    val settings: StateFlow<AppSettings> = settingsStore.settingsFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000L),
        initialValue = AppSettings()
    )

    private val _currentUser = MutableStateFlow<FirebaseUser?>(
        try { Firebase.auth.currentUser } catch (_: Exception) { null }
    )
    val currentUser: StateFlow<FirebaseUser?> = _currentUser.asStateFlow()

    private val _historyState = MutableStateFlow<HistoryUiState>(HistoryUiState.SignedOut)
    val historyState: StateFlow<HistoryUiState> = _historyState.asStateFlow()

    private var historyObserverJob: Job? = null
    private val authStateListener = FirebaseAuth.AuthStateListener { auth ->
        val user = auth.currentUser
        _currentUser.value = user
        if (user != null && user.uid.isNotBlank()) {
            startHistoryListener(user.uid)
            syncProfileToCloud(user)
        } else {
            stopHistoryListener()
            _historyState.value = HistoryUiState.SignedOut
        }
    }

    // --- Voice Mode State ---
    private val _voiceMode = MutableStateFlow(AssistantMode.VOICE)
    val voiceMode: StateFlow<AssistantMode> = _voiceMode.asStateFlow()

    private val _voiceTranscripts = MutableStateFlow<List<UiMessage>>(emptyList())
    val voiceTranscripts: StateFlow<List<UiMessage>> = _voiceTranscripts.asStateFlow()
    private var voiceConversationId: String? = null

    private val voiceManager = SaraLiveVoiceManager(
        scope = viewModelScope,
        onTranscript = ::handleLiveTranscript,
        isNetworkAvailable = { NetworkUtils.isInternetAvailable(application) }
    )
    val liveVoiceState: StateFlow<LiveVoiceState> = voiceManager.state
    val liveAmplitude: StateFlow<Float> = voiceManager.amplitude
    val isVoiceMuted: StateFlow<Boolean> = voiceManager.isMuted

    // --- Smart AI Mode State ---
    private val _smartMessages = MutableStateFlow<List<UiMessage>>(emptyList())
    val smartMessages: StateFlow<List<UiMessage>> = _smartMessages.asStateFlow()

    private val _isSmartStreaming = MutableStateFlow(false)
    val isSmartStreaming: StateFlow<Boolean> = _isSmartStreaming.asStateFlow()

    private val _smartError = MutableStateFlow<String?>(null)
    val smartError: StateFlow<String?> = _smartError.asStateFlow()

    private val _searchEnabled = MutableStateFlow(true)
    val searchEnabled: StateFlow<Boolean> = _searchEnabled.asStateFlow()

    private val _deepReasoningEnabled = MutableStateFlow(false)
    val deepReasoningEnabled: StateFlow<Boolean> = _deepReasoningEnabled.asStateFlow()

    private val _pendingAttachment = MutableStateFlow<MediaAttachment?>(null)
    val pendingAttachment: StateFlow<MediaAttachment?> = _pendingAttachment.asStateFlow()

    private var smartConversationId: String? = null
    private var smartJob: Job? = null

    // --- Kids Teacher Mode State ---
    private val _kidsMessages = MutableStateFlow<List<UiMessage>>(emptyList())
    val kidsMessages: StateFlow<List<UiMessage>> = _kidsMessages.asStateFlow()

    private val _isKidsStreaming = MutableStateFlow(false)
    val isKidsStreaming: StateFlow<Boolean> = _isKidsStreaming.asStateFlow()

    private val _kidsError = MutableStateFlow<String?>(null)
    val kidsError: StateFlow<String?> = _kidsError.asStateFlow()

    private val _activeKidsActivity = MutableStateFlow<KidsActivity?>(null)
    val activeKidsActivity: StateFlow<KidsActivity?> = _activeKidsActivity.asStateFlow()

    private var kidsConversationId: String? = null
    private var kidsJob: Job? = null

    init {
        try {
            Firebase.auth.addAuthStateListener(authStateListener)
        } catch (e: Exception) {
            Log.w(TAG, "Auth listener unavailable: ${e.message}")
        }
    }

    private fun startHistoryListener(uid: String) {
        historyObserverJob?.cancel()
        val repo = historyRepo ?: run {
            _historyState.value = HistoryUiState.Error("डेटाबेस उपलब्ध नहीं है।")
            return
        }
        _historyState.value = HistoryUiState.Loading
        historyObserverJob = viewModelScope.launch {
            repo.observeConversations(uid)
                .map<List<Conversation>, HistoryUiState> { HistoryUiState.Success(it) }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val root = firestoreError ?: error
                    emit(HistoryUiState.Error(root.localizedMessage ?: "इतिहास लोड करने में समस्या आई।"))
                }
                .collect { state ->
                    _historyState.value = state
                }
        }
    }

    fun stopHistoryListener() {
        historyObserverJob?.cancel()
        historyObserverJob = null
    }

    private fun syncProfileToCloud(user: FirebaseUser) {
        val repo = historyRepo ?: return
        viewModelScope.launch {
            repo.upsertUserProfile(settings.value, user.displayName)
        }
    }

    // --- Settings Actions ---
    fun setLanguage(language: AppLanguage) {
        viewModelScope.launch {
            settingsStore.setLanguage(language)
            _currentUser.value?.let { user ->
                historyRepo?.upsertUserProfile(settings.value.copy(language = language), user.displayName)
            }
        }
    }

    fun setVoice(voice: SaraVoice) {
        viewModelScope.launch {
            settingsStore.setVoice(voice)
            _currentUser.value?.let { user ->
                historyRepo?.upsertUserProfile(settings.value.copy(voice = voice), user.displayName)
            }
        }
    }

    fun setThemeMode(mode: String) {
        viewModelScope.launch {
            settingsStore.setThemeMode(mode)
            _currentUser.value?.let { user ->
                historyRepo?.upsertUserProfile(settings.value.copy(themeMode = mode), user.displayName)
            }
        }
    }

    // --- Voice Controls ---
    fun setVoiceMode(mode: AssistantMode) {
        val target = if (mode == AssistantMode.KIDS) AssistantMode.KIDS else AssistantMode.VOICE
        _voiceMode.value = target
    }

    fun startVoiceConversation(
        mode: AssistantMode = _voiceMode.value,
        greetingPrompt: String? = null
    ) {
        _voiceMode.value = if (mode == AssistantMode.KIDS) AssistantMode.KIDS else AssistantMode.VOICE
        val s = settings.value
        voiceManager.startSession(
            mode = _voiceMode.value,
            language = s.language,
            voice = s.voice,
            greetingPrompt = greetingPrompt
        )
    }

    fun stopVoiceConversation() {
        voiceManager.stopSession()
    }

    fun toggleVoiceMute() {
        voiceManager.toggleMute()
    }

    fun interruptSara() {
        voiceManager.interrupt()
    }

    fun sendVoiceQuickPrompt(prompt: String) {
        if (liveVoiceState.value is LiveVoiceState.Idle || liveVoiceState.value is LiveVoiceState.Error) {
            startVoiceConversation(_voiceMode.value, greetingPrompt = prompt)
        } else {
            voiceManager.sendTextPrompt(prompt)
        }
    }

    fun clearVoiceTranscripts() {
        _voiceTranscripts.value = emptyList()
        voiceConversationId = null
    }

    private fun handleLiveTranscript(event: LiveTranscriptEvent) {
        val role = if (event.isUser) "user" else "model"
        val currentList = _voiceTranscripts.value.toMutableList()
        val last = currentList.lastOrNull()

        if (last != null && last.role == role && last.isStreaming) {
            currentList[currentList.lastIndex] = last.copy(
                text = event.text,
                isStreaming = !event.isTurnComplete
            )
        } else {
            currentList.add(
                UiMessage(
                    id = UUID.randomUUID().toString(),
                    role = role,
                    text = event.text,
                    mode = _voiceMode.value,
                    isStreaming = !event.isTurnComplete
                )
            )
        }
        _voiceTranscripts.value = currentList

        if (event.isTurnComplete && event.text.isNotBlank()) {
            persistMessageIfSignedIn(
                existingConvId = voiceConversationId,
                mode = _voiceMode.value,
                role = role,
                text = event.text,
                titleHint = event.text.take(40),
                sources = emptyList(),
                hasAttachment = false,
                onConvIdAssigned = { voiceConversationId = it }
            )
        }
    }

    // --- Smart AI Mode Actions ---
    fun toggleSearch() {
        _searchEnabled.value = !_searchEnabled.value
    }

    fun toggleDeepReasoning() {
        _deepReasoningEnabled.value = !_deepReasoningEnabled.value
    }

    fun attachUri(context: Context, uri: Uri) {
        viewModelScope.launch {
            _smartError.value = null
            MediaHelper.loadAttachment(context, uri)
                .onSuccess { attachment ->
                    _pendingAttachment.value = attachment
                }
                .onFailure { err ->
                    _smartError.value = err.localizedMessage ?: "फ़ाइल संलग्न नहीं हो सकी।"
                }
        }
    }

    fun attachCameraBitmap(bitmap: android.graphics.Bitmap) {
        val scaled = MediaHelper.scaleBitmap(bitmap)
        _pendingAttachment.value = MediaAttachment(
            displayName = "camera_photo.jpg",
            mimeType = "image/jpeg",
            isImage = true,
            bitmap = scaled
        )
    }

    fun clearAttachment() {
        _pendingAttachment.value = null
    }

    fun clearSmartChat() {
        smartJob?.cancel()
        _smartMessages.value = emptyList()
        _smartError.value = null
        _isSmartStreaming.value = false
        _pendingAttachment.value = null
        smartConversationId = null
    }

    fun sendSmartMessage(rawText: String) {
        val attachment = _pendingAttachment.value
        val userText = rawText.trim()
        if (userText.isEmpty() && attachment == null) return

        smartJob?.cancel()
        _smartError.value = null
        _pendingAttachment.value = null

        val displayUserText = userText.ifEmpty {
            if (attachment?.isImage == true) "कृपया इस फ़ोटो को समझाइए।" else "कृपया इस दस्तावेज़ का सारांश बताइए।"
        }
        val historySnapshot = _smartMessages.value
        val userMsg = UiMessage(
            id = UUID.randomUUID().toString(),
            role = "user",
            text = displayUserText,
            mode = AssistantMode.SMART,
            attachmentLabel = attachment?.displayName
        )
        val placeholderId = UUID.randomUUID().toString()
        val modelPlaceholder = UiMessage(
            id = placeholderId,
            role = "model",
            text = "",
            mode = AssistantMode.SMART,
            isStreaming = true
        )
        _smartMessages.value = historySnapshot + userMsg + modelPlaceholder
        _isSmartStreaming.value = true

        persistMessageIfSignedIn(
            existingConvId = smartConversationId,
            mode = AssistantMode.SMART,
            role = "user",
            text = displayUserText,
            titleHint = displayUserText.take(45),
            sources = emptyList(),
            hasAttachment = attachment != null,
            onConvIdAssigned = { smartConversationId = it }
        )

        smartJob = viewModelScope.launch {
            try {
                val result = aiRepository.sendMessageStreaming(
                    userText = userText,
                    history = historySnapshot,
                    mode = AssistantMode.SMART,
                    language = settings.value.language,
                    deepReasoning = _deepReasoningEnabled.value,
                    enableGoogleSearch = _searchEnabled.value,
                    attachment = attachment,
                    onChunk = { partial ->
                        updateMessageById(_smartMessages, placeholderId) {
                            it.copy(text = partial, isStreaming = true)
                        }
                    }
                )
                if (result.text.isNotBlank()) {
                    updateMessageById(_smartMessages, placeholderId) {
                        it.copy(text = result.text, sources = result.sources, isStreaming = false)
                    }
                    persistMessageIfSignedIn(
                        existingConvId = smartConversationId,
                        mode = AssistantMode.SMART,
                        role = "model",
                        text = result.text,
                        titleHint = displayUserText.take(45),
                        sources = result.sources,
                        hasAttachment = false,
                        onConvIdAssigned = { smartConversationId = it }
                    )
                } else {
                    removeMessageById(_smartMessages, placeholderId)
                    _smartError.value = "सारा से खाली उत्तर मिला। कृपया फिर कोशिश करें।"
                }
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Smart AI request timed out", e)
                removeMessageById(_smartMessages, placeholderId)
                _smartError.value = "जवाब आने में बहुत समय लगा। कृपया फिर से प्रयास करें।"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Smart AI generation failed: ${e.cause?.message ?: e.message}")
                removeMessageById(_smartMessages, placeholderId)
                _smartError.value = NetworkUtils.userFacingNetworkMessage(e)
                    ?: e.localizedMessage
                    ?: "जवाब लाने में समस्या आई।"
            } finally {
                _isSmartStreaming.value = false
            }
        }
    }

    // --- Kids Teacher Mode Actions ---
    fun startKidsActivity(activity: KidsActivity) {
        _activeKidsActivity.value = activity
        kidsConversationId = null
        _kidsMessages.value = emptyList()
        _kidsError.value = null
        sendKidsMessage(activity.starterPrompt, isActivityStart = true)
    }

    fun clearKidsChat() {
        kidsJob?.cancel()
        _activeKidsActivity.value = null
        _kidsMessages.value = emptyList()
        _kidsError.value = null
        _isKidsStreaming.value = false
        kidsConversationId = null
    }

    fun sendKidsMessage(rawText: String, isActivityStart: Boolean = false) {
        val userText = rawText.trim()
        if (userText.isEmpty()) return

        kidsJob?.cancel()
        _kidsError.value = null
        val historySnapshot = _kidsMessages.value

        val userMsg = UiMessage(
            id = UUID.randomUUID().toString(),
            role = "user",
            text = if (isActivityStart) {
                _activeKidsActivity.value?.titleHi ?: userText
            } else userText,
            mode = AssistantMode.KIDS
        )
        val placeholderId = UUID.randomUUID().toString()
        val modelPlaceholder = UiMessage(
            id = placeholderId,
            role = "model",
            text = "",
            mode = AssistantMode.KIDS,
            isStreaming = true
        )
        _kidsMessages.value = historySnapshot + userMsg + modelPlaceholder
        _isKidsStreaming.value = true

        if (!isActivityStart) {
            viewModelScope.launch {
                settingsStore.addKidsStar(1)
                _currentUser.value?.let { user ->
                    historyRepo?.upsertUserProfile(
                        settings.value.copy(kidsStars = settings.value.kidsStars + 1),
                        user.displayName
                    )
                }
            }
        }

        val titleHint = _activeKidsActivity.value?.titleHi ?: userText.take(40)
        persistMessageIfSignedIn(
            existingConvId = kidsConversationId,
            mode = AssistantMode.KIDS,
            role = "user",
            text = userMsg.text,
            titleHint = titleHint,
            sources = emptyList(),
            hasAttachment = false,
            onConvIdAssigned = { kidsConversationId = it }
        )

        kidsJob = viewModelScope.launch {
            try {
                val result = aiRepository.sendMessageStreaming(
                    userText = userText,
                    history = historySnapshot,
                    mode = AssistantMode.KIDS,
                    language = settings.value.language,
                    deepReasoning = false,
                    enableGoogleSearch = false,
                    attachment = null,
                    onChunk = { partial ->
                        updateMessageById(_kidsMessages, placeholderId) {
                            it.copy(text = partial, isStreaming = true)
                        }
                    }
                )
                if (result.text.isNotBlank()) {
                    updateMessageById(_kidsMessages, placeholderId) {
                        it.copy(text = result.text, isStreaming = false)
                    }
                    persistMessageIfSignedIn(
                        existingConvId = kidsConversationId,
                        mode = AssistantMode.KIDS,
                        role = "model",
                        text = result.text,
                        titleHint = titleHint,
                        sources = emptyList(),
                        hasAttachment = false,
                        onConvIdAssigned = { kidsConversationId = it }
                    )
                } else {
                    removeMessageById(_kidsMessages, placeholderId)
                    _kidsError.value = "सारा दीदी से उत्तर नहीं मिला। फिर से कोशिश करें!"
                }
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Kids Teacher timed out", e)
                removeMessageById(_kidsMessages, placeholderId)
                _kidsError.value = "नेटवर्क धीमा है। एक बार फिर कोशिश करें!"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Kids Teacher failed: ${e.cause?.message ?: e.message}")
                removeMessageById(_kidsMessages, placeholderId)
                _kidsError.value = NetworkUtils.userFacingNetworkMessage(e)
                    ?: e.localizedMessage
                    ?: "कुछ गड़बड़ हो गई।"
            } finally {
                _isKidsStreaming.value = false
            }
        }
    }

    // --- History Actions ---
    fun loadConversation(conversation: Conversation, onLoaded: (AssistantMode) -> Unit) {
        val uid = _currentUser.value?.uid ?: return
        val repo = historyRepo ?: return
        viewModelScope.launch {
            repo.observeMessages(uid, conversation.id)
                .catch { e ->
                    if (e is CancellationException) throw e
                    Log.e(TAG, "Failed loading conversation messages", e)
                }
                .collect { records ->
                    val mode = AssistantMode.fromKey(conversation.mode)
                    val uiMsgs = records.map { rec ->
                        UiMessage(
                            id = rec.id,
                            role = rec.role,
                            text = rec.text,
                            mode = mode,
                            sources = rec.sources,
                            attachmentLabel = if (rec.hasAttachment) "फ़ाइल/फ़ोटो" else null,
                            isStreaming = false
                        )
                    }
                    when (mode) {
                        AssistantMode.SMART -> {
                            smartConversationId = conversation.id
                            _smartMessages.value = uiMsgs
                        }
                        AssistantMode.KIDS -> {
                            kidsConversationId = conversation.id
                            _kidsMessages.value = uiMsgs
                        }
                        AssistantMode.VOICE -> {
                            voiceConversationId = conversation.id
                            _voiceMode.value = AssistantMode.VOICE
                            _voiceTranscripts.value = uiMsgs
                        }
                    }
                    onLoaded(mode)
                    // Only load once on open
                    return@collect
                }
        }
    }

    fun deleteConversation(conversationId: String) {
        val repo = historyRepo ?: return
        viewModelScope.launch {
            repo.deleteConversation(conversationId)
            if (smartConversationId == conversationId) smartConversationId = null
            if (kidsConversationId == conversationId) kidsConversationId = null
            if (voiceConversationId == conversationId) voiceConversationId = null
        }
    }

    private fun persistMessageIfSignedIn(
        existingConvId: String?,
        mode: AssistantMode,
        role: String,
        text: String,
        titleHint: String,
        sources: List<String>,
        hasAttachment: Boolean,
        onConvIdAssigned: (String) -> Unit
    ) {
        if (_currentUser.value == null) return
        val repo = historyRepo ?: return
        viewModelScope.launch {
            val convId = existingConvId ?: repo.createConversation(
                title = titleHint.ifBlank { mode.labelHi },
                mode = mode,
                preview = text.take(120)
            ).getOrNull()?.also { onConvIdAssigned(it) } ?: return@launch

            repo.appendMessage(
                conversationId = convId,
                role = role,
                text = text,
                mode = mode,
                sources = sources,
                hasAttachment = hasAttachment
            )
        }
    }

    private fun updateMessageById(
        state: MutableStateFlow<List<UiMessage>>,
        id: String,
        transform: (UiMessage) -> UiMessage
    ) {
        state.value = state.value.map { msg -> if (msg.id == id) transform(msg) else msg }
    }

    private fun removeMessageById(state: MutableStateFlow<List<UiMessage>>, id: String) {
        state.value = state.value.filterNot { it.id == id }
    }

    override fun onCleared() {
        super.onCleared()
        voiceManager.stopSession()
        stopHistoryListener()
        try {
            Firebase.auth.removeAuthStateListener(authStateListener)
        } catch (_: Exception) {
        }
    }
}
