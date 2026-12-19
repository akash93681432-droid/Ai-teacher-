package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.FrontHand
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.School
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.SupportAgent
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.R
import com.example.ai.LiveVoiceState
import com.example.data.AppLanguage
import com.example.data.AssistantMode
import com.example.data.SaraVoice
import com.example.data.UiMessage
import com.example.ui.components.AnimatedVoiceWaveform
import com.example.ui.components.ChatMessageBubble
import com.example.ui.components.SaraAvatarOrb
import com.example.ui.theme.KidsCoral
import com.example.ui.theme.KidsSunny

@Composable
fun VoiceScreen(
    voiceState: LiveVoiceState,
    amplitude: Float,
    isMuted: Boolean,
    voiceMode: AssistantMode,
    language: AppLanguage,
    selectedVoice: SaraVoice,
    transcripts: List<UiMessage>,
    onModeChange: (AssistantMode) -> Unit,
    onStartVoice: () -> Unit,
    onStopVoice: () -> Unit,
    onToggleMute: () -> Unit,
    onInterrupt: () -> Unit,
    onQuickPrompt: (String) -> Unit,
    onClearTranscripts: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var showPermissionNotice by remember { mutableStateOf(false) }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            showPermissionNotice = false
            onStartVoice()
        } else {
            showPermissionNotice = true
        }
    }

    val isKids = voiceMode == AssistantMode.KIDS
    val isLive = voiceState is LiveVoiceState.Listening ||
        voiceState is LiveVoiceState.Speaking ||
        voiceState is LiveVoiceState.Connecting ||
        voiceState is LiveVoiceState.Reconnecting ||
        voiceState is LiveVoiceState.Interrupted

    val listState = rememberLazyListState()
    LaunchedEffect(transcripts.size, transcripts.lastOrNull()?.text) {
        if (transcripts.isNotEmpty()) {
            listState.animateScrollToItem(transcripts.lastIndex)
        }
    }

    val bgBrush = Brush.verticalGradient(
        colors = if (isKids) {
            listOf(
                KidsSunny.copy(alpha = 0.14f),
                MaterialTheme.colorScheme.background,
                KidsCoral.copy(alpha = 0.08f)
            )
        } else {
            listOf(
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f),
                MaterialTheme.colorScheme.background,
                MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.18f)
            )
        }
    )

    val statusText = when (voiceState) {
        is LiveVoiceState.Idle -> stringResource(R.string.voice_status_idle)
        is LiveVoiceState.Connecting -> stringResource(R.string.voice_status_connecting)
        is LiveVoiceState.Listening -> if (isMuted) stringResource(R.string.voice_status_muted) else stringResource(R.string.voice_status_listening)
        is LiveVoiceState.Speaking -> stringResource(R.string.voice_status_speaking)
        is LiveVoiceState.Interrupted -> stringResource(R.string.voice_status_interrupted)
        is LiveVoiceState.Reconnecting -> "फिर से जुड़ रहे हैं (${voiceState.attempt})…"
        is LiveVoiceState.Error -> voiceState.message
    }

    val quickPrompts = if (isKids) {
        listOf(
            "मुझे कहानी सुनाओ",
            "ABCD सिखाओ",
            "1 से 10 गिनती",
            "मज़ेदार सवाल पूछो"
        )
    } else {
        listOf(
            "नमस्ते सारा, कैसी हो?",
            "आज विज्ञान की रोचक बात बताओ",
            "अंग्रेज़ी बोलने की प्रैक्टिस कराओ",
            "Hinglish में AI समझाओ"
        )
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(bgBrush)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 680.dp)
                .align(Alignment.TopCenter)
                .padding(horizontal = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(modifier = Modifier.height(10.dp))

            // Header row: Brand + Mode switcher
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = if (isKids) "सारा दीदी" else "SARA AI",
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        color = if (isKids) KidsCoral else MaterialTheme.colorScheme.onBackground
                    )
                    Text(
                        text = "${language.labelHi} • ${if (isKids) "Leda" else selectedVoice.apiName} Live",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (transcripts.isNotEmpty()) {
                    IconButton(
                        onClick = onClearTranscripts,
                        modifier = Modifier.testTag("voice_clear_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = "ट्रांसक्रिप्ट साफ़ करें",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Main two-mode toggle: Personal Assistant vs Kids Teacher
            SingleChoiceSegmentedButtonRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("voice_mode_toggle")
            ) {
                SegmentedButton(
                    selected = !isKids,
                    onClick = { onModeChange(AssistantMode.VOICE) },
                    shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                    icon = {
                        Icon(
                            imageVector = Icons.Rounded.SupportAgent,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    label = { Text("पर्सनल असिस्टेंट") }
                )
                SegmentedButton(
                    selected = isKids,
                    onClick = { onModeChange(AssistantMode.KIDS) },
                    shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                    icon = {
                        Icon(
                            imageVector = Icons.Rounded.School,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    label = { Text("किड्स टीचर") }
                )
            }

            if (isKids) {
                Spacer(modifier = Modifier.height(8.dp))
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = KidsSunny.copy(alpha = 0.22f)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.VerifiedUser,
                            contentDescription = null,
                            tint = Color(0xFFB45309),
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.child_safety_badge),
                            style = MaterialTheme.typography.labelMedium,
                            color = Color(0xFF92400E)
                        )
                    }
                }
            }

            // Adaptive center area so bottom mic controls NEVER clip on short/compact screens
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                val isCompactHeight = maxHeight < 360.dp
                val orbSize = when {
                    transcripts.isNotEmpty() && isCompactHeight -> 72.dp
                    transcripts.isNotEmpty() -> 104.dp
                    isCompactHeight -> 96.dp
                    else -> 152.dp
                }

                Column(
                    modifier = Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    SaraAvatarOrb(
                        mode = voiceMode,
                        voiceState = voiceState,
                        amplitude = amplitude,
                        size = orbSize
                    )

                    Spacer(modifier = Modifier.height(if (isCompactHeight) 2.dp else 6.dp))

                    AnimatedVoiceWaveform(
                        voiceState = voiceState,
                        amplitude = amplitude,
                        isKidsMode = isKids,
                        modifier = Modifier
                            .padding(horizontal = 8.dp)
                            .height(if (isCompactHeight) 34.dp else 48.dp)
                    )

                    Spacer(modifier = Modifier.height(if (isCompactHeight) 4.dp else 8.dp))

                    // Status pill
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = if (voiceState is LiveVoiceState.Error) {
                            MaterialTheme.colorScheme.errorContainer
                        } else {
                            MaterialTheme.colorScheme.surface.copy(alpha = 0.85f)
                        },
                        tonalElevation = 2.dp
                    ) {
                        Text(
                            text = statusText,
                            style = MaterialTheme.typography.labelLarge,
                            color = if (voiceState is LiveVoiceState.Error) {
                                MaterialTheme.colorScheme.onErrorContainer
                            } else if (voiceState is LiveVoiceState.Speaking) {
                                MaterialTheme.colorScheme.tertiary
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                        )
                    }

                    // Permission denied inline card
                    AnimatedVisibility(visible = showPermissionNotice, enter = fadeIn(), exit = fadeOut()) {
                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.errorContainer,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 8.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = stringResource(R.string.permission_mic_message),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    modifier = Modifier.weight(1f)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Button(
                                    onClick = { micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO) },
                                    modifier = Modifier.testTag("grant_mic_permission_button")
                                ) {
                                    Text(stringResource(R.string.permission_grant))
                                }
                            }
                        }
                    }

                    if (transcripts.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(6.dp))
                        LazyColumn(
                            state = listState,
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            contentPadding = PaddingValues(vertical = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(transcripts, key = { it.id }) { msg ->
                                ChatMessageBubble(message = msg)
                            }
                        }
                    } else if (!isCompactHeight) {
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = if (isKids) {
                                "नमस्ते प्यारे बच्चे! मैं सारा दीदी हूँ। चलो बोलकर कहानी, ABCD और गिनती सीखें!"
                            } else {
                                "नमस्ते! मैं सारा हूँ। हिंदी, English या Hinglish में मुझसे सीधे बात करें।"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(horizontal = 16.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            // Quick voice starters
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                quickPrompts.forEach { prompt ->
                    SuggestionChip(
                        onClick = {
                            val hasMic = ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.RECORD_AUDIO
                            ) == PackageManager.PERMISSION_GRANTED
                            if (hasMic) {
                                onQuickPrompt(prompt)
                            } else {
                                micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            }
                        },
                        label = { Text(prompt, style = MaterialTheme.typography.labelMedium) }
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Bottom primary voice controls: Mute | Big Mic/Stop | Interrupt / Reconnect
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 16.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Mute / Unmute
                FilledTonalIconButton(
                    onClick = onToggleMute,
                    enabled = isLive,
                    modifier = Modifier
                        .size(56.dp)
                        .testTag("voice_mute_button"),
                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                        containerColor = if (isMuted) {
                            MaterialTheme.colorScheme.errorContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant
                        }
                    )
                ) {
                    Icon(
                        imageVector = if (isMuted) Icons.Rounded.MicOff else Icons.Rounded.Mic,
                        contentDescription = if (isMuted) "अनम्यूट करें" else "म्यूट करें",
                        modifier = Modifier.size(24.dp)
                    )
                }

                Spacer(modifier = Modifier.width(24.dp))

                // Main Start / Stop Live Voice Orb Button
                Button(
                    onClick = {
                        if (isLive) {
                            onStopVoice()
                        } else {
                            val hasMic = ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.RECORD_AUDIO
                            ) == PackageManager.PERMISSION_GRANTED
                            if (hasMic) {
                                onStartVoice()
                            } else {
                                micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            }
                        }
                    },
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = when {
                            isLive -> MaterialTheme.colorScheme.error
                            isKids -> KidsCoral
                            else -> MaterialTheme.colorScheme.primary
                        }
                    ),
                    elevation = ButtonDefaults.buttonElevation(defaultElevation = 8.dp),
                    modifier = Modifier
                        .size(76.dp)
                        .testTag("voice_mic_primary_button"),
                    contentPadding = PaddingValues(0.dp)
                ) {
                    Icon(
                        imageVector = if (isLive) Icons.Rounded.Stop else Icons.Rounded.Mic,
                        contentDescription = if (isLive) {
                            stringResource(R.string.mic_button_stop)
                        } else {
                            stringResource(R.string.mic_button_start)
                        },
                        modifier = Modifier.size(34.dp)
                    )
                }

                Spacer(modifier = Modifier.width(24.dp))

                // Interrupt button while Sara speaks OR Reconnect on error
                if (voiceState is LiveVoiceState.Error) {
                    FilledTonalButton(
                        onClick = {
                            val hasMic = ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.RECORD_AUDIO
                            ) == PackageManager.PERMISSION_GRANTED
                            if (hasMic) onStartVoice() else micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        },
                        shape = CircleShape,
                        modifier = Modifier
                            .height(56.dp)
                            .testTag("voice_reconnect_button")
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(20.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("जोड़ें", style = MaterialTheme.typography.labelMedium)
                    }
                } else {
                    FilledTonalIconButton(
                        onClick = onInterrupt,
                        enabled = voiceState is LiveVoiceState.Speaking,
                        modifier = Modifier
                            .size(56.dp)
                            .testTag("voice_interrupt_button"),
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = if (voiceState is LiveVoiceState.Speaking) {
                                MaterialTheme.colorScheme.secondaryContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
                            }
                        )
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.FrontHand,
                            contentDescription = stringResource(R.string.interrupt_button),
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
            }
        }
    }
}
