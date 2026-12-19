package com.example

import com.example.ai.SaraPrompts
import com.example.data.AppLanguage
import com.example.data.AssistantMode
import com.example.data.DEFAULT_KIDS_ACTIVITIES
import com.example.data.SaraVoice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SaraUnitTest {

    @Test
    fun `language voice and mode fallbacks are safe`() {
        assertEquals(AppLanguage.HINDI, AppLanguage.fromCode("unknown"))
        assertEquals(AppLanguage.HINGLISH, AppLanguage.fromCode("hinglish"))
        assertEquals(AppLanguage.ENGLISH, AppLanguage.fromCode("en"))

        assertEquals(SaraVoice.AOEDE, SaraVoice.fromApiName("invalid"))
        assertEquals(SaraVoice.LEDA, SaraVoice.fromApiName("Leda"))

        assertEquals(AssistantMode.VOICE, AssistantMode.fromKey("invalid"))
        assertEquals(AssistantMode.KIDS, AssistantMode.fromKey("kids"))
        assertEquals(AssistantMode.SMART, AssistantMode.fromKey("smart"))
    }

    @Test
    fun `voice prompts enforce Hindi feminine persona and child safety`() {
        val personalHindi = SaraPrompts.voiceSystemPrompt(AssistantMode.VOICE, AppLanguage.HINDI)
        assertTrue(personalHindi.contains("SARA AI"))
        assertTrue(personalHindi.contains("Hindi"))
        assertTrue(personalHindi.contains("सुन रही हूँ"))

        val kidsPrompt = SaraPrompts.voiceSystemPrompt(AssistantMode.KIDS, AppLanguage.HINDI)
        assertTrue(kidsPrompt.contains("Sara Didi"))
        assertTrue(kidsPrompt.contains("CHILD SAFETY"))
        assertTrue(kidsPrompt.contains("ABCD"))
    }

    @Test
    fun `kids teacher includes all required learning subjects`() {
        val ids = DEFAULT_KIDS_ACTIVITIES.map { it.id }.toSet()
        assertTrue(ids.contains("abcd"))
        assertTrue(ids.contains("hindi"))
        assertTrue(ids.contains("math"))
        assertTrue(ids.contains("story"))
        assertTrue(ids.contains("gk"))
        assertTrue(ids.contains("quiz"))
    }

    @Test
    fun `smart chat prompts include reasoning and search guidance`() {
        val prompt = SaraPrompts.chatSystemPrompt(
            mode = AssistantMode.SMART,
            language = AppLanguage.HINGLISH,
            deepReasoning = true,
            searchEnabled = true
        )
        assertTrue(prompt.contains("Hinglish"))
        assertTrue(prompt.contains("step by step"))
        assertTrue(prompt.contains("Google Search"))
    }

    @Test
    fun `network utils classifies dns offline and auth errors properly`() {
        val dnsCause = RuntimeException("android_getaddrinfo failed: EAI_NODATA (No address associated with hostname)")
        val wrappedDns = RuntimeException("Something unexpected happened.", dnsCause)
        assertTrue(com.example.core.NetworkUtils.isDnsResolutionError(wrappedDns))
        assertTrue(com.example.core.NetworkUtils.isNetworkOrDnsError(wrappedDns))
        assertEquals(
            com.example.core.NetworkUtils.DNS_ERROR_MESSAGE_HI,
            com.example.core.NetworkUtils.userFacingNetworkMessage(wrappedDns)
        )

        val unknownHost = java.net.UnknownHostException("firebasevertexai.googleapis.com")
        assertTrue(com.example.core.NetworkUtils.isDnsResolutionError(unknownHost))
        assertEquals(
            com.example.core.NetworkUtils.DNS_ERROR_MESSAGE_HI,
            com.example.core.NetworkUtils.userFacingNetworkMessage(unknownHost)
        )

        val refused = java.net.ConnectException("Failed to connect")
        assertEquals(false, com.example.core.NetworkUtils.isDnsResolutionError(refused))
        assertTrue(com.example.core.NetworkUtils.isNetworkOrDnsError(refused))
        assertEquals(
            com.example.core.NetworkUtils.NETWORK_UNREACHABLE_MESSAGE_HI,
            com.example.core.NetworkUtils.userFacingNetworkMessage(refused)
        )

        val appCheckErr = RuntimeException("HTTP 403 App Check token invalid")
        assertTrue(com.example.core.NetworkUtils.isAuthOrAppCheckError(appCheckErr))
        assertEquals(null, com.example.core.NetworkUtils.userFacingNetworkMessage(appCheckErr))
    }
}
