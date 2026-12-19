package com.example.data

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

enum class AppLanguage(val code: String, val labelHi: String, val labelNative: String) {
    HINDI("hi", "हिन्दी", "हिन्दी"),
    HINGLISH("hinglish", "Hinglish", "Hinglish"),
    ENGLISH("en", "English", "English");

    companion object {
        fun fromCode(raw: String?): AppLanguage =
            entries.firstOrNull { it.code == raw } ?: HINDI
    }
}

enum class SaraVoice(val apiName: String, val displayLabel: String, val descriptionHi: String) {
    AOEDE("Aoede", "Aoede (सारा क्लासिक)", "मृदु, स्वाभाविक और प्यारी हिन्दी आवाज़"),
    KORE("Kore", "Kore (सारा शार्प)", "स्पष्ट, ऊर्जावान और आत्मविश्वासी आवाज़"),
    LEDA("Leda", "Leda (सारा टीचर)", "धीमी, मधुर और बच्चों के लिए कोमल आवाज़"),
    ZEPHYR("Zephyr", "Zephyr (सारा दोस्ताना)", "हल्की, खुशमिज़ाज और दोस्ताना आवाज़");

    companion object {
        fun fromApiName(raw: String?): SaraVoice =
            entries.firstOrNull { it.apiName == raw } ?: AOEDE
    }
}

enum class AssistantMode(val key: String, val labelHi: String, val labelEn: String) {
    VOICE("voice", "पर्सनल असिस्टेंट", "Personal Assistant"),
    SMART("smart", "स्मार्ट AI", "Smart AI"),
    KIDS("kids", "किड्स टीचर", "Kids Teacher");

    companion object {
        fun fromKey(raw: String?): AssistantMode =
            entries.firstOrNull { it.key == raw } ?: VOICE
    }
}

@Keep
@IgnoreExtraProperties
data class UserProfile(
    @DocumentId val id: String = "",
    val userId: String = "",
    val displayName: String = "दोस्त",
    val language: String = "hi",
    val voiceName: String = "Aoede",
    val themeMode: String = "system",
    val kidsStars: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class Conversation(
    @DocumentId val id: String = "",
    val userId: String = "",
    val title: String = "नई बातचीत",
    val mode: String = "smart",
    val preview: String = "",
    val messageCount: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class ChatMessageRecord(
    @DocumentId val id: String = "",
    val userId: String = "",
    val role: String = "user",
    val text: String = "",
    val mode: String = "smart",
    val sources: List<String> = emptyList(),
    val hasAttachment: Boolean = false,
    @ServerTimestamp val createdAt: Timestamp? = null
)

/**
 * In-memory UI message model used across Voice, Smart AI, and Kids Teacher screens.
 */
data class UiMessage(
    val id: String,
    val role: String,
    val text: String,
    val mode: AssistantMode,
    val sources: List<String> = emptyList(),
    val attachmentLabel: String? = null,
    val isStreaming: Boolean = false,
    val timestampMs: Long = System.currentTimeMillis()
)

data class AppSettings(
    val language: AppLanguage = AppLanguage.HINDI,
    val voice: SaraVoice = SaraVoice.AOEDE,
    val themeMode: String = "system",
    val kidsStars: Int = 0
)

data class KidsActivity(
    val id: String,
    val titleHi: String,
    val subtitleHi: String,
    val badge: String,
    val starterPrompt: String,
    val voiceGreeting: String
)

val DEFAULT_KIDS_ACTIVITIES = listOf(
    KidsActivity(
        id = "abcd",
        titleHi = "ABCD सीखें",
        subtitleHi = "मज़ेदार अक्षर और शब्द खेल",
        badge = "A–Z",
        starterPrompt = "सारा दीदी, मुझे आज खेल-खेल में ABCD के पहले 5 अक्षर (A से E) आसान हिंदी और अंग्रेज़ी उदाहरणों के साथ सिखाइए और अंत में एक प्यारा सवाल पूछिए!",
        voiceGreeting = "Kids Teacher ABCD lesson: greet the child cheerfully in simple Hindi and teach letters A, B, C with fun examples, then ask a playful question."
    ),
    KidsActivity(
        id = "hindi",
        titleHi = "क ख ग / हिंदी",
        subtitleHi = "स्वर, व्यंजन और प्यारी कविताएँ",
        badge = "अ–ज्ञ",
        starterPrompt = "सारा दीदी, मुझे हिंदी के स्वर (अ, आ, इ, ई, उ, ऊ) आसान शब्दों और एक छोटी मज़ेदार कविता के साथ सिखाइए!",
        voiceGreeting = "Kids Teacher Hindi lesson: teach అ/अ, आ, इ with cute Indian everyday examples and a short rhythmic line."
    ),
    KidsActivity(
        id = "math",
        titleHi = "गिनती & गणित",
        subtitleHi = "1 से 20 गिनती और आसान जोड़",
        badge = "123",
        starterPrompt = "सारा दीदी, मुझे आम, सेब और तारों की मदद से 1 से 10 गिनती और 2 आसान जोड़ के सवाल सिखाइए!",
        voiceGreeting = "Kids Teacher counting and math game: count 1 to 10 joyfully with apples and stars, then ask a super easy addition question."
    ),
    KidsActivity(
        id = "story",
        titleHi = "मज़ेदार कहानियाँ",
        subtitleHi = "सीख देने वाली प्यारी कहानियाँ",
        badge = "कथा",
        starterPrompt = "सारा दीदी, मुझे एक छोटी, बहुत प्यारी और अच्छी सीख देने वाली कहानी हिंदी में सुनाइए और अंत में पूछिए कि मुझे कहानी से क्या सीख मिली!",
        voiceGreeting = "Kids Teacher storytelling: tell a short heartwarming moral story for young kids in simple Hindi with playful expressions."
    ),
    KidsActivity(
        id = "gk",
        titleHi = "सामान्य ज्ञान",
        subtitleHi = "जानवर, रंग, फल और ग्रह",
        badge = "GK",
        starterPrompt = "सारा दीदी, मुझे हमारे सौर मंडल के ग्रहों, इंद्रधनुष के रंगों और राष्ट्रीय प्रतीकों के बारे में 5 रोचक बातें छोटे बच्चे जैसी सरल भाषा में बताइए!",
        voiceGreeting = "Kids Teacher general knowledge: share 3 fun kid-friendly facts about India, animals, and colors in simple Hindi, then ask one quiz question."
    ),
    KidsActivity(
        id = "quiz",
        titleHi = "क्विज़ खेलें",
        subtitleHi = "सही जवाब पर जीतें चमकीले तारे!",
        badge = "★",
        starterPrompt = "सारा दीदी, चलो मज़ेदार क्विज़ खेलते हैं! मुझसे एक समय में एक बहुत आसान सवाल पूछिए (ABCD, हिंदी, गिनती या जानवर पर) और मुझे 3 विकल्प दीजिए। जब मैं जवाब दूँ तो प्यार से शाबाशी दीजिए!",
        voiceGreeting = "Kids Teacher quiz game: start a super encouraging quiz for a small child in simple Hindi. Ask just ONE easy multiple choice question."
    )
)
