package com.example.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ai.LiveVoiceState
import com.example.data.AssistantMode
import com.example.data.UiMessage
import com.example.ui.theme.KidsCoral
import com.example.ui.theme.KidsSunny
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

@Composable
fun SaraAvatarOrb(
    mode: AssistantMode,
    voiceState: LiveVoiceState,
    amplitude: Float,
    size: Dp = 176.dp,
    modifier: Modifier = Modifier
) {
    val isKids = mode == AssistantMode.KIDS
    val isActive = voiceState is LiveVoiceState.Listening ||
        voiceState is LiveVoiceState.Speaking ||
        voiceState is LiveVoiceState.Connecting ||
        voiceState is LiveVoiceState.Reconnecting

    val infiniteTransition = rememberInfiniteTransition(label = "sara_aura")
    val pulse by infiniteTransition.animateFloat(
        initialValue = 0.96f,
        targetValue = 1.08f,
        animationSpec = infiniteRepeatable(
            animation = tween(if (voiceState is LiveVoiceState.Speaking) 700 else 1800, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse"
    )
    val smoothAmp by animateFloatAsState(
        targetValue = amplitude.coerceIn(0f, 1f),
        animationSpec = spring(dampingRatio = 0.7f, stiffness = 320f),
        label = "amp"
    )

    val ringColors = when {
        voiceState is LiveVoiceState.Error -> listOf(
            MaterialTheme.colorScheme.error,
            MaterialTheme.colorScheme.error.copy(alpha = 0.4f)
        )
        isKids -> listOf(KidsSunny, KidsCoral, Color(0xFF38BDF8))
        voiceState is LiveVoiceState.Speaking -> listOf(
            MaterialTheme.colorScheme.tertiary,
            MaterialTheme.colorScheme.secondary,
            MaterialTheme.colorScheme.primary
        )
        else -> listOf(
            MaterialTheme.colorScheme.primary,
            MaterialTheme.colorScheme.tertiary,
            MaterialTheme.colorScheme.secondary
        )
    }

    val auraScale = if (isActive) pulse + smoothAmp * 0.14f else 1f
    val avatarRes = if (isKids) {
        R.drawable.img_sara_teacher_1797700443239
    } else {
        R.drawable.img_sara_avatar_1797700441510
    }
    val avatarDesc = if (isKids) {
        stringResource(R.string.sara_teacher_desc)
    } else {
        stringResource(R.string.sara_avatar_desc)
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier.size(size + 32.dp)
    ) {
        // Outer luminous radial glow halo
        Box(
            modifier = Modifier
                .fillMaxSize()
                .scale(auraScale)
                .clip(CircleShape)
                .background(
                    Brush.radialGradient(
                        colors = listOf(
                            ringColors.first().copy(alpha = if (isActive) 0.42f else 0.18f),
                            ringColors.getOrElse(1) { ringColors.first() }.copy(alpha = if (isActive) 0.18f else 0.06f),
                            Color.Transparent
                        )
                    )
                )
        )

        // Inner gradient ring around avatar
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(size + 12.dp)
                .scale(1f + smoothAmp * 0.05f)
                .clip(CircleShape)
                .border(
                    width = if (isActive) 3.5.dp else 2.dp,
                    brush = Brush.sweepGradient(ringColors),
                    shape = CircleShape
                )
                .padding(5.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surface)
        ) {
            Image(
                painter = painterResource(id = avatarRes),
                contentDescription = avatarDesc,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .clip(CircleShape)
            )
        }
    }
}

@Composable
fun AnimatedVoiceWaveform(
    voiceState: LiveVoiceState,
    amplitude: Float,
    isKidsMode: Boolean,
    modifier: Modifier = Modifier
) {
    val barCount = 28
    val infiniteTransition = rememberInfiniteTransition(label = "wave")
    val phase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = when (voiceState) {
                    is LiveVoiceState.Speaking -> 900
                    is LiveVoiceState.Listening -> 1500
                    is LiveVoiceState.Connecting, is LiveVoiceState.Reconnecting -> 1100
                    else -> 2800
                },
                easing = FastOutSlowInEasing
            ),
            repeatMode = RepeatMode.Restart
        ),
        label = "wave_phase"
    )
    val smoothAmp by animateFloatAsState(
        targetValue = when (voiceState) {
            is LiveVoiceState.Speaking -> amplitude.coerceAtLeast(0.45f)
            is LiveVoiceState.Listening -> amplitude.coerceAtLeast(0.16f)
            is LiveVoiceState.Connecting, is LiveVoiceState.Reconnecting -> 0.28f
            is LiveVoiceState.Interrupted -> 0.55f
            else -> 0.06f
        },
        animationSpec = spring(dampingRatio = 0.65f, stiffness = 260f),
        label = "smooth_wave_amp"
    )

    val startColor = if (isKidsMode) KidsCoral else MaterialTheme.colorScheme.primary
    val midColor = if (isKidsMode) KidsSunny else MaterialTheme.colorScheme.tertiary
    val endColor = if (isKidsMode) Color(0xFF38BDF8) else MaterialTheme.colorScheme.secondary

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(54.dp)
    ) {
        val totalWidth = size.width
        val maxHeight = size.height
        val slotWidth = totalWidth / barCount
        val barWidth = (slotWidth * 0.54f).coerceAtLeast(4f)
        val center = barCount / 2f

        val gradient = Brush.horizontalGradient(listOf(startColor, midColor, endColor))

        for (i in 0 until barCount) {
            val distFromCenter = abs(i - center) / center
            val envelope = (1f - distFromCenter * distFromCenter).coerceAtLeast(0.18f)
            val waveOffset = sin(phase + i * 0.48f) * 0.5f + 0.5f
            val secondaryWave = sin(phase * 1.4f - i * 0.27f) * 0.5f + 0.5f
            val combined = (waveOffset * 0.65f + secondaryWave * 0.35f)

            val barHeight = (maxHeight * (0.12f + smoothAmp * envelope * (0.35f + combined * 0.72f)))
                .coerceIn(6f, maxHeight)

            val left = i * slotWidth + (slotWidth - barWidth) / 2f
            val top = (maxHeight - barHeight) / 2f

            drawRoundRect(
                brush = gradient,
                topLeft = Offset(left, top),
                size = Size(barWidth, barHeight),
                cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f),
                alpha = (0.45f + envelope * 0.55f).coerceIn(0f, 1f)
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ChatMessageBubble(
    message: UiMessage,
    modifier: Modifier = Modifier
) {
    val isUser = message.role == "user"
    val isKids = message.mode == AssistantMode.KIDS
    val uriHandler = LocalUriHandler.current

    val containerColor = when {
        isUser && isKids -> KidsCoral
        isUser -> MaterialTheme.colorScheme.primary
        isKids -> MaterialTheme.colorScheme.secondaryContainer
        else -> MaterialTheme.colorScheme.surfaceVariant
    }
    val contentColor = when {
        isUser -> Color.White
        isKids -> MaterialTheme.colorScheme.onSecondaryContainer
        else -> MaterialTheme.colorScheme.onSurface
    }
    val shape = if (isUser) {
        RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 20.dp, bottomEnd = 6.dp)
    } else {
        RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 6.dp, bottomEnd = 20.dp)
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = if (isUser) Alignment.End else Alignment.Start
    ) {
        if (!isUser) {
            Text(
                text = if (isKids) "सारा दीदी ✨" else "सारा AI",
                style = MaterialTheme.typography.labelMedium,
                color = if (isKids) KidsCoral else MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(start = 6.dp, bottom = 4.dp)
            )
        }
        Surface(
            shape = shape,
            color = containerColor,
            tonalElevation = if (isUser) 2.dp else 1.dp,
            modifier = Modifier.widthIn(max = 320.dp)
        ) {
            Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                if (!message.attachmentLabel.isNullOrBlank()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .padding(bottom = 6.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color.Black.copy(alpha = 0.14f))
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AttachFile,
                            contentDescription = null,
                            tint = contentColor,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = message.attachmentLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = contentColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                val displayText = if (message.isStreaming && message.text.isEmpty()) {
                    if (isKids) "सोच रही हूँ… ✨" else "सारा लिख रही हैं…"
                } else if (message.isStreaming) {
                    "${message.text} ▍"
                } else {
                    message.text
                }
                Text(
                    text = displayText,
                    style = MaterialTheme.typography.bodyLarge,
                    color = contentColor
                )

                if (message.sources.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = stringResource(R.string.sources_label),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = contentColor.copy(alpha = 0.85f)
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        message.sources.take(5).forEach { raw ->
                            val parts = raw.split("|", limit = 2)
                            val title = parts[0].take(30)
                            val url = if (parts.size == 2) parts[1] else raw
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                                modifier = Modifier
                                    .clickable(enabled = url.startsWith("http")) {
                                        try { uriHandler.openUri(url) } catch (_: Exception) {}
                                    }
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                                ) {
                                    Text(
                                        text = title,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (url.startsWith("http")) {
                                        Spacer(modifier = Modifier.width(3.dp))
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                                            contentDescription = "स्रोत खोलें",
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(11.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
