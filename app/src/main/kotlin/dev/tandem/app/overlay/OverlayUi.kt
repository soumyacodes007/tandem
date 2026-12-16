package dev.tandem.app.overlay

import android.os.SystemClock
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.tandem.agent.Px
import dev.tandem.agent.Status
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

private val Panel = Color(0xF20B1220)
private val Raised = Color(0xFF1E293B)
private val Ink = Color(0xFFF8FAFC)
private val Dim = Color(0xFF94A3B8)
private val Sky = Color(0xFF38BDF8)
private val Green = Color(0xFF22C55E)
private val Red = Color(0xFFEF4444)
private val Mint = Color(0xFF34D399)

/** The status pill, its caption, and the countdown card when a risky step waits. */
@Composable
internal fun Pill(state: OverlayState, actions: OverlayActions) {
    val status by state.status.collectAsState()
    val listening by state.listening.collectAsState()
    val heard by state.heard.collectAsState()
    val message by state.message.collectAsState()
    val confirm by state.confirm.collectAsState()
    val level by state.level.collectAsState()

    val visible = confirm != null || listening || status != Status.Idle
    AnimatedVisibility(visible, enter = fadeIn(), exit = fadeOut()) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.widthIn(max = 420.dp)) {
            val request = confirm
            if (request != null) {
                Countdown(request)
            } else {
                StatusRow(status, listening, heard, level, actions)
                val caption = message
                val repeatsStatus = (status as? Status.Finished)?.summary == caption
                if (caption != null && !repeatsStatus && (status is Status.Finished || status is Status.Acting || status is Status.Thinking)) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        caption,
                        color = Ink,
                        fontSize = 14.sp,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.clip(RoundedCornerShape(12.dp)).background(Panel).padding(horizontal = 14.dp, vertical = 8.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun StatusRow(status: Status, listening: Boolean, heard: String, level: Float, actions: OverlayActions) {
    val (dot, text) = when (status) {
        Status.Idle -> (if (listening) Mint else Sky) to (if (heard.isNotEmpty()) "“$heard”" else "Listening…")
        is Status.Listening -> Mint to (if (status.heard.isBlank()) "Listening…" else "“${status.heard}”")
        Status.Thinking -> Sky to "Thinking…"
        is Status.Acting -> Sky to status.what
        is Status.Finished -> Green to status.summary
        is Status.Stopped -> Dim to status.reason
        is Status.Failed -> Red to status.message
    }
    val running = status is Status.Thinking || status is Status.Acting
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.clip(RoundedCornerShape(24.dp)).background(Panel).padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
    ) {
        Box(Modifier.size((10 + 6 * level).dp).clip(CircleShape).background(dot))
        Text(
            text,
            color = Ink,
            fontSize = 14.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 260.dp),
        )
        if (running) Chip("Stop", Red, actions::stop)
        Chip(if (listening) "Mic on" else "Mic", if (listening) Mint else Raised, actions::toggleListening)
        if (!running && !listening) Chip("✕", Raised, actions::dismiss)
    }
}

@Composable
private fun Chip(label: String, color: Color, onClick: () -> Unit) {
    Text(
        label,
        color = if (color == Mint) Color(0xFF052E1C) else Ink,
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.clip(RoundedCornerShape(18.dp)).background(color).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 7.dp),
    )
}

@Composable
private fun Countdown(request: ConfirmRequest) {
    val progress = remember(request) { Animatable(1f) }
    LaunchedEffect(request) {
        val total = request.seconds * 1000
        val elapsed = (SystemClock.uptimeMillis() - request.startedAt).toInt().coerceIn(0, total)
        progress.snapTo(1f - elapsed / total.toFloat())
        progress.animateTo(0f, tween(durationMillis = total - elapsed, easing = LinearEasing))
    }
    Column(
        modifier = Modifier.clip(RoundedCornerShape(18.dp)).background(Panel).padding(14.dp).widthIn(min = 260.dp, max = 380.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(request.text, color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        Text("Continuing in a moment unless you cancel", color = Dim, fontSize = 12.sp)
        Box(Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)).background(Raised)) {
            Box(Modifier.fillMaxWidth(progress.value).height(3.dp).background(Sky))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(1f)) { WideButton("Cancel", Red) { request.answer.complete(false) } }
            Box(Modifier.weight(1f)) { WideButton("Do it now", Raised) { request.answer.complete(true) } }
        }
    }
}

@Composable
private fun WideButton(label: String, color: Color, onClick: () -> Unit) {
    Text(
        label,
        color = Ink,
        fontSize = 14.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(color).clickable(onClick = onClick).padding(vertical = 10.dp),
        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
    )
}

private class Ring(val at: Px) {
    val t = Animatable(0f)
}

/** A ring that grows and fades where the agent touches. */
@Composable
internal fun TouchRings(touches: Flow<Px>) {
    val rings = remember { mutableStateListOf<Ring>() }
    var origin by remember { mutableStateOf(Offset.Zero) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(touches) {
        touches.collect { at ->
            val ring = Ring(at)
            rings += ring
            scope.launch {
                ring.t.animateTo(1f, tween(650))
                rings -= ring
            }
        }
    }
    Canvas(Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionOnScreen() }) {
        for (ring in rings) {
            val t = ring.t.value
            val center = Offset(ring.at.x - origin.x, ring.at.y - origin.y)
            drawCircle(Sky.copy(alpha = 0.35f * (1 - t)), radius = 18.dp.toPx() + 22.dp.toPx() * t, center = center)
            drawCircle(Sky.copy(alpha = 1 - t), radius = 14.dp.toPx() + 26.dp.toPx() * t, center = center, style = Stroke(3.dp.toPx()))
        }
    }
}
