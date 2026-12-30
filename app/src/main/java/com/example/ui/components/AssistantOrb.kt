package com.example.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.domain.model.OrbVisualState
import com.example.ui.theme.VivaThemeDefaults
import kotlin.math.PI
import kotlin.math.sin

@Composable
fun AssistantOrbSection(
    state: OrbVisualState,
    rmsDb: Float,
    reducedMotion: Boolean,
    statusMessage: String?,
    onStopVoice: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val semantic = VivaThemeDefaults.semantic
    val primaryColor = MaterialTheme.colorScheme.primary
    val accentColor = when (state) {
        OrbVisualState.IDLE -> primaryColor
        OrbVisualState.LISTENING -> primaryColor
        OrbVisualState.SPEAKING -> semantic.success
        OrbVisualState.PROCESSING, OrbVisualState.REQUESTING_PERMISSION -> semantic.warning
        OrbVisualState.DENIED, OrbVisualState.UNAVAILABLE, OrbVisualState.ERROR -> semantic.error
    }

    val statusText = when (state) {
        OrbVisualState.IDLE -> null
        OrbVisualState.REQUESTING_PERMISSION -> "Waiting for mic permission…"
        OrbVisualState.LISTENING -> statusMessage ?: stringResource(R.string.voice_listening)
        OrbVisualState.PROCESSING -> statusMessage ?: stringResource(R.string.voice_processing)
        OrbVisualState.SPEAKING -> statusMessage ?: stringResource(R.string.voice_speaking)
        OrbVisualState.DENIED -> statusMessage ?: stringResource(R.string.voice_permission_needed)
        OrbVisualState.UNAVAILABLE -> statusMessage ?: stringResource(R.string.voice_unavailable)
        OrbVisualState.ERROR -> statusMessage ?: "Voice recognition error"
    }

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        AssistantOrbCanvas(
            state = state,
            accentColor = accentColor,
            rmsDb = rmsDb,
            reducedMotion = reducedMotion,
            size = 168.dp,
        )

        Spacer(modifier = Modifier.height(24.dp))

        if (statusText == null) {
            Text(
                text = stringResource(R.string.home_greeting),
                style = MaterialTheme.typography.displaySmall,
                color = MaterialTheme.colorScheme.onBackground,
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = stringResource(R.string.home_subtitle),
                style = MaterialTheme.typography.labelMedium,
                color = semantic.textSecondary,
                textAlign = TextAlign.Center,
            )
        } else {
            Text(
                text = statusText,
                style = MaterialTheme.typography.titleMedium,
                color = if (state == OrbVisualState.LISTENING) accentColor else MaterialTheme.colorScheme.onBackground,
                textAlign = TextAlign.Center,
            )
            if (state == OrbVisualState.LISTENING || state == OrbVisualState.SPEAKING) {
                Spacer(modifier = Modifier.height(14.dp))
                VoiceWaveformStrip(
                    color = accentColor,
                    rmsDb = rmsDb,
                    reducedMotion = reducedMotion,
                )
                Spacer(modifier = Modifier.height(18.dp))
                FilledTonalButton(
                    onClick = onStopVoice,
                    modifier = Modifier.testTag("stop_voice_button"),
                    shape = RoundedCornerShape(24.dp),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = MaterialTheme.colorScheme.onBackground,
                    ),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Stop,
                        contentDescription = stringResource(R.string.cd_stop_voice),
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.voice_stop),
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
        }
    }
}

@Composable
fun AssistantOrbCanvas(
    state: OrbVisualState,
    accentColor: Color,
    rmsDb: Float,
    reducedMotion: Boolean,
    size: Dp,
    modifier: Modifier = Modifier,
) {
    val orbCd = stringResource(R.string.cd_assistant_orb)
    val transition = rememberInfiniteTransition(label = "viva_orb")
    val pulse by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = when (state) {
                    OrbVisualState.LISTENING -> 1400
                    OrbVisualState.SPEAKING -> 1100
                    OrbVisualState.PROCESSING -> 900
                    else -> 3200
                },
                easing = FastOutSlowInEasing,
            ),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "orb_pulse",
    )
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2800, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "orb_phase",
    )

    val effectivePulse = if (reducedMotion) 0.35f else pulse
    val rmsBoost = if (state == OrbVisualState.LISTENING) (rmsDb / 12f).coerceIn(0f, 1f) else 0f

    Box(
        modifier = modifier
            .size(size)
            .semantics { contentDescription = orbCd },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(this.size.width / 2f, this.size.height / 2f)
            val maxRadius = this.size.minDimension / 2f
            val coreRadius = maxRadius * (0.38f + effectivePulse * 0.04f + rmsBoost * 0.08f)

            // Outer ambient glow
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        accentColor.copy(alpha = 0.24f + rmsBoost * 0.14f),
                        accentColor.copy(alpha = 0.06f),
                        Color.Transparent,
                    ),
                    center = center,
                    radius = maxRadius,
                ),
                radius = maxRadius,
                center = center,
            )

            // Concentric acoustic rings
            val ringCount = when (state) {
                OrbVisualState.LISTENING, OrbVisualState.SPEAKING -> 3
                else -> 2
            }
            for (i in 0 until ringCount) {
                val baseFraction = 0.56f + i * 0.16f
                val waveOffset = if (reducedMotion) {
                    0f
                } else {
                    sin(phase + i * 1.15f) * when (state) {
                        OrbVisualState.LISTENING -> 0.055f + rmsBoost * 0.04f
                        OrbVisualState.SPEAKING -> 0.045f
                        else -> 0.02f
                    }
                }
                val r = maxRadius * (baseFraction + waveOffset).coerceIn(0.42f, 0.96f)
                val alpha = (0.48f - i * 0.13f).coerceAtLeast(0.12f)
                drawCircle(
                    color = accentColor.copy(alpha = alpha),
                    radius = r,
                    center = center,
                    style = Stroke(width = if (i == 0) 2.2.dp.toPx() else 1.2.dp.toPx()),
                )
            }

            // Inner deep core sphere
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        accentColor.copy(alpha = 0.92f),
                        accentColor.copy(alpha = 0.35f),
                        Color(0xFF0F1B33),
                    ),
                    center = Offset(center.x - coreRadius * 0.22f, center.y - coreRadius * 0.25f),
                    radius = coreRadius * 1.35f,
                ),
                radius = coreRadius,
                center = center,
            )

            // Subtle crisp ring around core
            drawCircle(
                color = Color.White.copy(alpha = 0.45f),
                radius = coreRadius * 0.98f,
                center = center,
                style = Stroke(width = 1.dp.toPx()),
            )
        }
    }
}

@Composable
private fun VoiceWaveformStrip(
    color: Color,
    rmsDb: Float,
    reducedMotion: Boolean,
    modifier: Modifier = Modifier,
) {
    val transition = rememberInfiniteTransition(label = "waveform")
    val wavePhase by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "wave_phase",
    )

    val bars = 11
    Row(
        modifier = modifier.height(28.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Canvas(modifier = Modifier.size(width = 110.dp, height = 28.dp)) {
            val barWidth = 4.dp.toPx()
            val gap = (size.width - barWidth * bars) / (bars - 1)
            val ampFactor = (0.45f + (rmsDb / 12f) * 0.55f).coerceIn(0.45f, 1f)
            for (i in 0 until bars) {
                val centerWeight = 1f - kotlin.math.abs(i - bars / 2f) / (bars / 2f)
                val motion = if (reducedMotion) 0.55f else ((sin(wavePhase + i * 0.65f) + 1f) / 2f)
                val barHeight = (size.height * (0.22f + motion * 0.78f * centerWeight * ampFactor))
                    .coerceAtLeast(5.dp.toPx())
                val x = i * (barWidth + gap)
                val y = (size.height - barHeight) / 2f
                drawRoundRect(
                    color = color.copy(alpha = 0.45f + 0.5f * centerWeight),
                    topLeft = Offset(x, y),
                    size = Size(barWidth, barHeight),
                    cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f),
                )
            }
        }
    }
}
