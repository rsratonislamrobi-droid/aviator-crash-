package com.example.ui.game

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FlightTakeoff
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.formatMultiplier
import com.example.ui.theme.AviatorBgDeep
import com.example.ui.theme.AviatorBorder
import com.example.ui.theme.AviatorGreen
import com.example.ui.theme.AviatorRed
import com.example.ui.theme.AviatorRedBright
import com.example.ui.theme.DangerCrimson
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.TierGold
import com.example.ui.theme.TierPurple
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin

@Composable
fun AviatorFlightCanvas(
    arenaState: GameArenaUiState,
    modifier: Modifier = Modifier,
) {
    val infiniteTransition = rememberInfiniteTransition(label = "aviator_ambient")
    val ambientPhase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1600, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "ambient_phase",
    )
    val pulseGlow by infiniteTransition.animateFloat(
        initialValue = 0.7f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 850, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "pulse_glow",
    )

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(246.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(
                Brush.radialGradient(
                    colors = listOf(
                        Color(0xFF281144),
                        Color(0xFF150B29),
                        AviatorBgDeep,
                    ),
                )
            )
            .border(1.dp, AviatorBorder, RoundedCornerShape(20.dp)),
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawRadarGrid(
                phase = arenaState.phase,
                elapsedSec = arenaState.flightElapsedSec,
                ambientPhase = ambientPhase,
            )

            when (arenaState.phase) {
                FlightPhase.WAITING -> {
                    drawTakeoffRunway(ambientPhase)
                }
                FlightPhase.FLYING -> {
                    drawFlightCurveAndPlane(
                        elapsedSec = arenaState.flightElapsedSec,
                        multiplier = arenaState.currentMultiplier,
                        ambientPhase = ambientPhase,
                        pulseGlow = pulseGlow,
                        crashed = false,
                    )
                }
                FlightPhase.CRASHED -> {
                    drawFlightCurveAndPlane(
                        elapsedSec = arenaState.flightElapsedSec,
                        multiplier = arenaState.currentMultiplier,
                        ambientPhase = ambientPhase,
                        pulseGlow = 0.4f,
                        crashed = true,
                    )
                }
            }
        }

        // Top HUD: Round number & Provably-fair seed badge
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                color = AviatorBgDeep.copy(alpha = 0.72f),
                border = BorderStroke(1.dp, AviatorBorder),
                shape = RoundedCornerShape(999.dp),
            ) {
                Text(
                    text = "ROUND #${arenaState.roundNumber}",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }
            if (arenaState.currentSeedHash.isNotBlank()) {
                Surface(
                    color = AviatorBgDeep.copy(alpha = 0.72f),
                    border = BorderStroke(1.dp, AviatorBorder),
                    shape = RoundedCornerShape(999.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Default.Verified,
                            contentDescription = null,
                            tint = AviatorGreen,
                            modifier = Modifier.size(12.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = arenaState.currentSeedHash.take(8),
                            style = MaterialTheme.typography.labelSmall,
                            color = TextSecondary,
                        )
                    }
                }
            }
        }

        // Center Hero Multiplier / Takeoff Countdown / Crash Banner
        Column(
            modifier = Modifier
                .align(Alignment.Center)
                .padding(horizontal = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            when (arenaState.phase) {
                FlightPhase.WAITING -> {
                    Icon(
                        imageVector = Icons.Default.FlightTakeoff,
                        contentDescription = null,
                        tint = AviatorRed,
                        modifier = Modifier.size(36.dp),
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = stringResource(R.string.waiting_for_next_round),
                        style = MaterialTheme.typography.titleMedium,
                        color = TextPrimary,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(
                        progress = { (arenaState.countdownSeconds / 4.8).toFloat().coerceIn(0f, 1f) },
                        modifier = Modifier
                            .width(180.dp)
                            .height(6.dp)
                            .clip(RoundedCornerShape(999.dp)),
                        color = AviatorRed,
                        trackColor = AviatorBorder,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = String.format(java.util.Locale.US, "Takeoff in %.1fs", arenaState.countdownSeconds),
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary,
                    )
                }
                FlightPhase.FLYING -> {
                    val multColor = when {
                        arenaState.currentMultiplier >= 10.0 -> TierGold
                        arenaState.currentMultiplier >= 2.0 -> TierPurple
                        else -> TextPrimary
                    }
                    Text(
                        text = formatMultiplier(arenaState.currentMultiplier),
                        fontFamily = JetBrainsMonoFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 52.sp,
                        color = multColor,
                    )
                }
                FlightPhase.CRASHED -> {
                    Text(
                        text = stringResource(R.string.flew_away),
                        style = MaterialTheme.typography.titleMedium,
                        color = AviatorRedBright,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 2.sp,
                    )
                    Text(
                        text = formatMultiplier(arenaState.currentMultiplier),
                        fontFamily = JetBrainsMonoFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 50.sp,
                        color = DangerCrimson,
                    )
                }
            }
        }

        // Floating Win/Loss Notification Toast at bottom of canvas
        AnimatedVisibility(
            visible = arenaState.notification != null,
            enter = fadeIn() + slideInVertically { it / 2 },
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 12.dp, start = 16.dp, end = 16.dp),
        ) {
            arenaState.notification?.let { notif ->
                val bg = if (notif.isWin) AviatorGreen.copy(alpha = 0.94f) else DangerCrimson.copy(alpha = 0.92f)
                val fg = if (notif.isWin) AviatorBgDeep else TextPrimary
                Surface(
                    color = bg,
                    shape = RoundedCornerShape(12.dp),
                    shadowElevation = 6.dp,
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = notif.title,
                            style = MaterialTheme.typography.labelLarge,
                            color = fg,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = notif.subtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = fg,
                        )
                    }
                }
            }
        }
    }
}

private fun DrawScope.drawRadarGrid(
    phase: FlightPhase,
    elapsedSec: Double,
    ambientPhase: Float,
) {
    val gridColor = Color(0xFF392759).copy(alpha = 0.45f)
    val cols = 7
    val rows = 5
    val scrollOffset = if (phase == FlightPhase.FLYING) {
        ((elapsedSec * 60.0) % (size.width / cols)).toFloat()
    } else {
        (ambientPhase * 12f)
    }

    for (i in 0..cols + 1) {
        val x = (i * (size.width / cols)) - scrollOffset
        if (x in 0f..size.width) {
            drawLine(
                color = gridColor,
                start = Offset(x, 0f),
                end = Offset(x, size.height),
                strokeWidth = 1f,
            )
        }
    }
    for (j in 1 until rows) {
        val y = j * (size.height / rows)
        drawLine(
            color = gridColor,
            start = Offset(0f, y),
            end = Offset(size.width, y),
            strokeWidth = 1f,
        )
    }

    // Diagonal sunbeam rays from bottom-left origin
    val origin = Offset(0f, size.height)
    for (k in 1..4) {
        val angle = (k * 16f) * (Math.PI / 180.0)
        val endX = origin.x + (cos(angle) * size.width * 1.1).toFloat()
        val endY = origin.y - (sin(angle) * size.width * 1.1).toFloat()
        drawLine(
            color = TierPurple.copy(alpha = 0.08f),
            start = origin,
            end = Offset(endX, endY),
            strokeWidth = 28f,
        )
    }
}

private fun DrawScope.drawTakeoffRunway(ambientPhase: Float) {
    val startX = 24f
    val y = size.height - 24f
    drawLine(
        color = AviatorRed.copy(alpha = 0.45f),
        start = Offset(startX, y),
        end = Offset(size.width - 24f, y),
        strokeWidth = 2f,
    )
    val bobY = y - 16f + sin(ambientPhase * Math.PI * 2).toFloat() * 3f
    drawRedAirplane(
        center = Offset(58f, bobY),
        angleDeg = -8f,
        propSpin = ambientPhase,
        crashed = false,
    )
}

private fun DrawScope.drawFlightCurveAndPlane(
    elapsedSec: Double,
    multiplier: Double,
    ambientPhase: Float,
    pulseGlow: Float,
    crashed: Boolean,
) {
    val padLeft = 20f
    val padRight = 56f
    val padTop = 36f
    val padBottom = 22f

    // Normalized flight progress 0..1 that glides smoothly across canvas and floats near top-right on long flights
    val baseProgress = min(1.0, elapsedSec / 7.5).toFloat()
    val cruiseBob = if (elapsedSec > 7.5 && !crashed) {
        sin((elapsedSec - 7.5) * 2.4).toFloat() * 12f
    } else 0f

    val startX = padLeft
    val startY = size.height - padBottom

    val endX = if (crashed) {
        startX + (size.width - padLeft - padRight) * baseProgress + 90f
    } else {
        startX + (size.width - padLeft - padRight) * baseProgress
    }
    val targetHeight = (size.height - padTop - padBottom) *
        (0.22f + 0.68f * (1f - exp((-multiplier + 1.0).toFloat() * 0.45f)))
    val endY = (startY - targetHeight + cruiseBob).coerceIn(padTop, startY - 12f)

    if (!crashed) {
        val ctrlX = startX + (endX - startX) * 0.58f
        val ctrlY = startY - (startY - endY) * 0.16f

        val fillPath = Path().apply {
            moveTo(startX, startY)
            quadraticTo(ctrlX, ctrlY, endX, endY)
            lineTo(endX, startY)
            close()
        }
        drawPath(
            path = fillPath,
            brush = Brush.verticalGradient(
                colors = listOf(
                    AviatorRed.copy(alpha = 0.42f * pulseGlow),
                    AviatorRed.copy(alpha = 0.04f),
                ),
                startY = endY,
                endY = startY,
            ),
        )

        val curvePath = Path().apply {
            moveTo(startX, startY)
            quadraticTo(ctrlX, ctrlY, endX, endY)
        }
        // Outer glow stroke
        drawPath(
            path = curvePath,
            color = AviatorRedBright.copy(alpha = 0.35f * pulseGlow),
            style = Stroke(width = 11f, cap = StrokeCap.Round),
        )
        // Core crisp crimson stroke
        drawPath(
            path = curvePath,
            color = AviatorRedBright,
            style = Stroke(width = 4.5f, cap = StrokeCap.Round),
        )

        val tangentAngleRad = atan2((endY - ctrlY).toDouble(), (endX - ctrlX).toDouble())
        val angleDeg = Math.toDegrees(tangentAngleRad).toFloat().coerceIn(-38f, -8f)
        drawRedAirplane(
            center = Offset(endX, endY),
            angleDeg = angleDeg,
            propSpin = ambientPhase,
            crashed = false,
        )
    } else {
        // Draw fading crash particles at last known apex
        val apexX = (startX + (size.width - padLeft - padRight) * baseProgress).coerceAtMost(size.width - 36f)
        for (i in 0 until 8) {
            val angle = (i * 45.0) * Math.PI / 180.0
            val dist = 16f + (ambientPhase * 34f)
            drawCircle(
                color = AviatorRedBright.copy(alpha = (1f - ambientPhase) * 0.7f),
                radius = 4f,
                center = Offset(
                    apexX + (cos(angle) * dist).toFloat(),
                    endY + (sin(angle) * dist).toFloat(),
                ),
            )
        }
    }
}

private fun DrawScope.drawRedAirplane(
    center: Offset,
    angleDeg: Float,
    propSpin: Float,
    crashed: Boolean,
) {
    if (crashed) return
    rotate(degrees = angleDeg, pivot = center) {
        // Thruster exhaust flame
        drawCircle(
            color = Color(0xFFFFB703).copy(alpha = 0.75f),
            radius = 7f,
            center = Offset(center.x - 28f, center.y + 1f),
        )
        drawCircle(
            color = AviatorRedBright.copy(alpha = 0.55f),
            radius = 12f,
            center = Offset(center.x - 32f, center.y + 1f),
        )

        // Fuselage
        val bodyPath = Path().apply {
            moveTo(center.x + 26f, center.y)
            lineTo(center.x + 6f, center.y - 7f)
            lineTo(center.x - 22f, center.y - 5f)
            lineTo(center.x - 28f, center.y - 16f) // tail fin
            lineTo(center.x - 19f, center.y - 16f)
            lineTo(center.x - 14f, center.y - 4f)
            lineTo(center.x - 26f, center.y + 4f)
            lineTo(center.x + 8f, center.y + 6f)
            close()
        }
        drawPath(bodyPath, color = AviatorRed)

        // Cockpit canopy
        val canopy = Path().apply {
            moveTo(center.x + 12f, center.y - 5f)
            lineTo(center.x + 4f, center.y - 11f)
            lineTo(center.x - 6f, center.y - 10f)
            lineTo(center.x - 8f, center.y - 4f)
            close()
        }
        drawPath(canopy, color = Color(0xFFBAE6FD))

        // Main sweeping wing
        val wing = Path().apply {
            moveTo(center.x + 6f, center.y + 1f)
            lineTo(center.x - 12f, center.y + 14f)
            lineTo(center.x - 19f, center.y + 12f)
            lineTo(center.x - 6f, center.y + 1f)
            close()
        }
        drawPath(wing, color = Color(0xFFB80D27))

        // Spinning propeller blur
        val propHalf = 10f + sin(propSpin * Math.PI * 6).toFloat() * 4f
        drawLine(
            color = TextPrimary.copy(alpha = 0.85f),
            start = Offset(center.x + 27f, center.y - propHalf),
            end = Offset(center.x + 27f, center.y + propHalf),
            strokeWidth = 3f,
            cap = StrokeCap.Round,
        )
    }
}
