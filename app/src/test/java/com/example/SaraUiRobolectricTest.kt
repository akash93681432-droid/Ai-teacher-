package com.example

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.example.ai.LiveVoiceState
import com.example.data.AppLanguage
import com.example.data.AssistantMode
import com.example.data.DEFAULT_KIDS_ACTIVITIES
import com.example.data.SaraVoice
import com.example.ui.screens.KidsTeacherScreen
import com.example.ui.screens.SmartChatScreen
import com.example.ui.screens.VoiceScreen
import com.example.ui.theme.SaraAiTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SaraUiRobolectricTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun `app name matches SARA AI`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("SARA AI", context.getString(R.string.app_name))
    }

    @Test
    fun `voice screen shows core controls and switches mode`() {
        var selectedMode = AssistantMode.VOICE
        composeTestRule.setContent {
            SaraAiTheme(themeMode = "light") {
                VoiceScreen(
                    voiceState = LiveVoiceState.Idle,
                    amplitude = 0f,
                    isMuted = false,
                    voiceMode = selectedMode,
                    language = AppLanguage.HINDI,
                    selectedVoice = SaraVoice.AOEDE,
                    transcripts = emptyList(),
                    onModeChange = { selectedMode = it },
                    onStartVoice = {},
                    onStopVoice = {},
                    onToggleMute = {},
                    onInterrupt = {},
                    onQuickPrompt = {},
                    onClearTranscripts = {}
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("voice_mode_toggle").assertIsDisplayed()
        composeTestRule.onNodeWithTag("voice_mic_primary_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("voice_mute_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("voice_interrupt_button").assertIsDisplayed()
    }

    @Test
    fun `smart chat screen toggles search and deep reasoning`() {
        var searchToggled = false
        var reasoningToggled = false
        composeTestRule.setContent {
            SaraAiTheme(themeMode = "dark") {
                SmartChatScreen(
                    messages = emptyList(),
                    isStreaming = false,
                    errorMessage = null,
                    searchEnabled = true,
                    deepReasoningEnabled = false,
                    pendingAttachment = null,
                    onToggleSearch = { searchToggled = true },
                    onToggleDeepReasoning = { reasoningToggled = true },
                    onAttachUri = {},
                    onAttachCameraBitmap = {},
                    onClearAttachment = {},
                    onSendMessage = {},
                    onClearChat = {}
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("smart_search_toggle").performClick()
        composeTestRule.onNodeWithTag("smart_reasoning_toggle").performClick()
        composeTestRule.onNodeWithTag("smart_attach_photo_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("smart_attach_camera_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("smart_attach_doc_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("smart_message_input").assertIsDisplayed()
        assertTrue(searchToggled)
        assertTrue(reasoningToggled)
    }

    @Test
    fun `kids teacher screen triggers activity selection`() {
        var clickedId: String? = null
        composeTestRule.setContent {
            SaraAiTheme(themeMode = "light") {
                KidsTeacherScreen(
                    kidsStars = 7,
                    messages = emptyList(),
                    isStreaming = false,
                    errorMessage = null,
                    activeActivity = null,
                    onStartActivity = { clickedId = it.id },
                    onStartVoiceTeacher = {},
                    onSendMessage = {},
                    onBackToHub = {}
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("kids_voice_teacher_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("kids_activity_${DEFAULT_KIDS_ACTIVITIES.first().id}").performClick()
        assertEquals("abcd", clickedId)
    }
}
