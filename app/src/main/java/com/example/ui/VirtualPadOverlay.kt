package com.example.ui

import android.view.MotionEvent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.nativebridge.LibretroNative
import com.example.ui.theme.PspCircle
import com.example.ui.theme.PspCross
import com.example.ui.theme.PspSquare
import com.example.ui.theme.PspTriangle
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.roundToInt
import kotlin.math.sqrt

// Authentic PPSSPP Android frosted-glass translucent styling
private val PpssppFillIdle = Color(0x22FFFFFF)
private val PpssppFillPressed = Color(0x78FFFFFF)
private val PpssppStrokeIdle = Color(0x88FFFFFF)
private val PpssppStrokePressed = Color(0xEEFFFFFF)
private val PpssppGlyphIdle = Color(0xDDFFFFFF)
private val PpssppGlyphPressed = Color(0xFF0E1420)

@Composable
fun VirtualPadOverlay(
    opacity: Float = 0.72f,
    scale: Float = 1.0f,
    hapticEnabled: Boolean = true,
    onButton: (Int, Boolean) -> Unit,
    onAnalog: (Int, Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val clampedOpacity = opacity.coerceIn(0.25f, 1.0f)
    val clampedScale = scale.coerceIn(0.75f, 1.25f)

    val faceSize = (54f * clampedScale).coerceAtLeast(48f).dp
    val dpadTotalSize = (146f * clampedScale).coerceAtLeast(124f).dp
    val analogSize = (104f * clampedScale).coerceAtLeast(86f).dp
    val shoulderWidth = (92f * clampedScale).coerceAtLeast(72f).dp
    val sideInset = 34.dp
    val bottomInset = 18.dp

    Box(
        modifier = modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(horizontal = sideInset, vertical = 10.dp)
            .alpha(clampedOpacity)
    ) {
        // Top-left: curved L1/L2 triggers + compact frosted SELECT pill
        Row(
            modifier = Modifier.align(Alignment.TopStart),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            PpssppShoulderButton(
                label = "L1",
                id = LibretroNative.BTN_L,
                width = (shoulderWidth * 0.78f).coerceAtLeast(58.dp),
                isLeft = true,
                hapticEnabled = hapticEnabled,
                onButton = onButton,
                modifier = Modifier.testTag("vpad_l")
            )
            PpssppShoulderButton(
                label = "L2",
                id = LibretroNative.BTN_L2,
                width = (shoulderWidth * 0.68f).coerceAtLeast(52.dp),
                isLeft = true,
                hapticEnabled = hapticEnabled,
                onButton = onButton,
                modifier = Modifier.testTag("vpad_l2")
            )
            PpssppPillButton(
                label = "SELECT",
                id = LibretroNative.BTN_SELECT,
                width = 64.dp,
                hapticEnabled = hapticEnabled,
                onButton = onButton,
                modifier = Modifier.testTag("vpad_select")
            )
        }

        // Top-right: compact frosted START pill + curved R2/R1 triggers
        Row(
            modifier = Modifier.align(Alignment.TopEnd),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            PpssppPillButton(
                label = "START",
                id = LibretroNative.BTN_START,
                width = 64.dp,
                hapticEnabled = hapticEnabled,
                onButton = onButton,
                modifier = Modifier.testTag("vpad_start")
            )
            PpssppShoulderButton(
                label = "R2",
                id = LibretroNative.BTN_R2,
                width = (shoulderWidth * 0.68f).coerceAtLeast(52.dp),
                isLeft = false,
                hapticEnabled = hapticEnabled,
                onButton = onButton,
                modifier = Modifier.testTag("vpad_r2")
            )
            PpssppShoulderButton(
                label = "R1",
                id = LibretroNative.BTN_R,
                width = (shoulderWidth * 0.78f).coerceAtLeast(58.dp),
                isLeft = false,
                hapticEnabled = hapticEnabled,
                onButton = onButton,
                modifier = Modifier.testTag("vpad_r")
            )
        }

        // Bottom-left (inset inward): Unified 8-way PPSSPP Cross D-Pad + frosted Analog Stick
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(bottom = bottomInset, start = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            PpssppCrossDpad(
                size = dpadTotalSize,
                hapticEnabled = hapticEnabled,
                onButton = onButton,
                modifier = Modifier.testTag("vpad_dpad")
            )
            PpssppAnalogStick(
                size = analogSize,
                onAnalog = onAnalog,
                modifier = Modifier.testTag("vpad_analog")
            )
        }

        // Bottom-right (inset inward): Authentic PPSSPP translucent circle face diamond
        Box(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(bottom = bottomInset + 6.dp, end = 4.dp)
                .size(faceSize * 2.95f)
        ) {
            PpssppFaceButton(
                label = "△",
                id = LibretroNative.BTN_TRIANGLE,
                size = faceSize,
                tint = PspTriangle,
                hapticEnabled = hapticEnabled,
                onButton = onButton,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .testTag("vpad_triangle")
            )
            PpssppFaceButton(
                label = "□",
                id = LibretroNative.BTN_SQUARE,
                size = faceSize,
                tint = PspSquare,
                hapticEnabled = hapticEnabled,
                onButton = onButton,
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .testTag("vpad_square")
            )
            PpssppFaceButton(
                label = "○",
                id = LibretroNative.BTN_CIRCLE,
                size = faceSize,
                tint = PspCircle,
                hapticEnabled = hapticEnabled,
                onButton = onButton,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .testTag("vpad_circle")
            )
            PpssppFaceButton(
                label = "✕",
                id = LibretroNative.BTN_CROSS,
                size = faceSize,
                tint = PspCross,
                hapticEnabled = hapticEnabled,
                onButton = onButton,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .testTag("vpad_cross")
            )
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun PpssppShoulderButton(
    label: String,
    id: Int,
    width: Dp,
    isLeft: Boolean,
    hapticEnabled: Boolean,
    onButton: (Int, Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    var pressed by remember { mutableStateOf(false) }
    var activePointerId by remember { mutableIntStateOf(MotionEvent.INVALID_POINTER_ID) }
    val haptics = LocalHapticFeedback.current
    val shape = if (isLeft) {
        RoundedCornerShape(topStart = 20.dp, topEnd = 10.dp, bottomStart = 8.dp, bottomEnd = 18.dp)
    } else {
        RoundedCornerShape(topStart = 10.dp, topEnd = 20.dp, bottomStart = 18.dp, bottomEnd = 8.dp)
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(width, 48.dp)
            .clip(shape)
            .background(if (pressed) PpssppFillPressed else PpssppFillIdle)
            .border(
                width = if (pressed) 2.dp else 1.5.dp,
                color = if (pressed) PpssppStrokePressed else PpssppStrokeIdle,
                shape = shape
            )
            .pointerInteropFilter { event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                        if (activePointerId == MotionEvent.INVALID_POINTER_ID) {
                            activePointerId = event.getPointerId(event.actionIndex)
                            pressed = true
                            onButton(id, true)
                            if (hapticEnabled) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                        if (event.getPointerId(event.actionIndex) == activePointerId) {
                            activePointerId = MotionEvent.INVALID_POINTER_ID
                            pressed = false
                            onButton(id, false)
                        }
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        if (activePointerId != MotionEvent.INVALID_POINTER_ID) {
                            activePointerId = MotionEvent.INVALID_POINTER_ID
                            pressed = false
                            onButton(id, false)
                        }
                    }
                }
                true
            }
    ) {
        Text(
            text = label,
            color = if (pressed) PpssppGlyphPressed else PpssppGlyphIdle,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold
        )
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun PpssppPillButton(
    label: String,
    id: Int,
    width: Dp,
    hapticEnabled: Boolean,
    onButton: (Int, Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    var pressed by remember { mutableStateOf(false) }
    var activePointerId by remember { mutableIntStateOf(MotionEvent.INVALID_POINTER_ID) }
    val haptics = LocalHapticFeedback.current

    // Outer 48.dp touch target wraps sleek PPSSPP capsule visual
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(width, 48.dp)
            .pointerInteropFilter { event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                        if (activePointerId == MotionEvent.INVALID_POINTER_ID) {
                            activePointerId = event.getPointerId(event.actionIndex)
                            pressed = true
                            onButton(id, true)
                            if (hapticEnabled) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                        if (event.getPointerId(event.actionIndex) == activePointerId) {
                            activePointerId = MotionEvent.INVALID_POINTER_ID
                            pressed = false
                            onButton(id, false)
                        }
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        if (activePointerId != MotionEvent.INVALID_POINTER_ID) {
                            activePointerId = MotionEvent.INVALID_POINTER_ID
                            pressed = false
                            onButton(id, false)
                        }
                    }
                }
                true
            }
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(width, 30.dp)
                .clip(RoundedCornerShape(50))
                .background(if (pressed) PpssppFillPressed else PpssppFillIdle)
                .border(
                    width = if (pressed) 1.8.dp else 1.25.dp,
                    color = if (pressed) PpssppStrokePressed else PpssppStrokeIdle,
                    shape = RoundedCornerShape(50)
                )
        ) {
            Text(
                text = label,
                color = if (pressed) PpssppGlyphPressed else PpssppGlyphIdle,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.6.sp
            )
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun PpssppFaceButton(
    label: String,
    id: Int,
    size: Dp,
    tint: Color,
    hapticEnabled: Boolean,
    onButton: (Int, Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    var pressed by remember { mutableStateOf(false) }
    var activePointerId by remember { mutableIntStateOf(MotionEvent.INVALID_POINTER_ID) }
    val haptics = LocalHapticFeedback.current

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(if (pressed) tint.copy(alpha = 0.68f) else PpssppFillIdle)
            .border(
                width = if (pressed) 2.2.dp else 1.6.dp,
                color = if (pressed) PpssppStrokePressed else PpssppStrokeIdle,
                shape = CircleShape
            )
            .pointerInteropFilter { event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                        if (activePointerId == MotionEvent.INVALID_POINTER_ID) {
                            activePointerId = event.getPointerId(event.actionIndex)
                            pressed = true
                            onButton(id, true)
                            if (hapticEnabled) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                        if (event.getPointerId(event.actionIndex) == activePointerId) {
                            activePointerId = MotionEvent.INVALID_POINTER_ID
                            pressed = false
                            onButton(id, false)
                        }
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        if (activePointerId != MotionEvent.INVALID_POINTER_ID) {
                            activePointerId = MotionEvent.INVALID_POINTER_ID
                            pressed = false
                            onButton(id, false)
                        }
                    }
                }
                true
            }
    ) {
        Text(
            text = label,
            color = if (pressed) PpssppStrokePressed else tint.copy(alpha = 0.92f),
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold
        )
    }
}

/**
 * Unified 8-way PPSSPP-style translucent directional pad.
 * Supports smooth thumb sliding between cardinal and diagonal directions with 0 recompositions
 * during inactive moves.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun PpssppCrossDpad(
    size: Dp,
    hapticEnabled: Boolean,
    onButton: (Int, Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val haptics = LocalHapticFeedback.current
    var activePointerId by remember { mutableIntStateOf(MotionEvent.INVALID_POINTER_ID) }
    var centerPx by remember { mutableFloatStateOf(0f) }

    var up by remember { mutableStateOf(false) }
    var down by remember { mutableStateOf(false) }
    var left by remember { mutableStateOf(false) }
    var right by remember { mutableStateOf(false) }

    fun applyState(newUp: Boolean, newDown: Boolean, newLeft: Boolean, newRight: Boolean) {
        val changed = (newUp != up) || (newDown != down) || (newLeft != left) || (newRight != right)
        if (!changed) return
        if (newUp != up) {
            up = newUp
            onButton(LibretroNative.BTN_UP, newUp)
        }
        if (newDown != down) {
            down = newDown
            onButton(LibretroNative.BTN_DOWN, newDown)
        }
        if (newLeft != left) {
            left = newLeft
            onButton(LibretroNative.BTN_LEFT, newLeft)
        }
        if (newRight != right) {
            right = newRight
            onButton(LibretroNative.BTN_RIGHT, newRight)
        }
        if (hapticEnabled && (newUp || newDown || newLeft || newRight)) {
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }

    fun updateFromTouch(x: Float, y: Float) {
        val c = if (centerPx > 0f) centerPx else return
        val dx = x - c
        val dy = y - c
        val dist = sqrt(dx * dx + dy * dy)
        if (dist < c * 0.22f) {
            applyState(false, false, false, false)
            return
        }
        // 8-way sector mapping matching authentic PPSSPP cross pad feel
        val angleDeg = atan2(dy.toDouble(), dx.toDouble()) * (180.0 / PI)
        val nRight = angleDeg >= -67.5 && angleDeg <= 67.5
        val nLeft = angleDeg >= 112.5 || angleDeg <= -112.5
        val nDown = angleDeg >= 22.5 && angleDeg <= 157.5
        val nUp = angleDeg <= -22.5 && angleDeg >= -157.5
        applyState(nUp, nDown, nLeft, nRight)
    }

    Box(
        modifier = modifier
            .size(size)
            .onSizeChanged { measured ->
                centerPx = minOf(measured.width, measured.height) / 2f
            }
            .pointerInteropFilter { ev ->
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                        if (activePointerId == MotionEvent.INVALID_POINTER_ID) {
                            val idx = ev.actionIndex
                            activePointerId = ev.getPointerId(idx)
                            updateFromTouch(ev.getX(idx), ev.getY(idx))
                        }
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val idx = ev.findPointerIndex(activePointerId)
                        if (idx >= 0) {
                            updateFromTouch(ev.getX(idx), ev.getY(idx))
                        }
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                        if (ev.getPointerId(ev.actionIndex) == activePointerId) {
                            activePointerId = MotionEvent.INVALID_POINTER_ID
                            applyState(false, false, false, false)
                        }
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        activePointerId = MotionEvent.INVALID_POINTER_ID
                        applyState(false, false, false, false)
                    }
                }
                true
            }
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = this.size.width
            val h = this.size.height
            val cx = w / 2f
            val cy = h / 2f
            val armThick = w * 0.34f
            val armLen = w * 0.35f
            val radius = CornerRadius(w * 0.06f, w * 0.06f)
            val stroke = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)

            // Up arm
            drawRoundRect(
                color = if (up) PpssppFillPressed else PpssppFillIdle,
                topLeft = Offset(cx - armThick / 2f, 2f),
                size = Size(armThick, armLen),
                cornerRadius = radius
            )
            drawRoundRect(
                color = if (up) PpssppStrokePressed else PpssppStrokeIdle,
                topLeft = Offset(cx - armThick / 2f, 2f),
                size = Size(armThick, armLen),
                cornerRadius = radius,
                style = stroke
            )

            // Down arm
            drawRoundRect(
                color = if (down) PpssppFillPressed else PpssppFillIdle,
                topLeft = Offset(cx - armThick / 2f, h - armLen - 2f),
                size = Size(armThick, armLen),
                cornerRadius = radius
            )
            drawRoundRect(
                color = if (down) PpssppStrokePressed else PpssppStrokeIdle,
                topLeft = Offset(cx - armThick / 2f, h - armLen - 2f),
                size = Size(armThick, armLen),
                cornerRadius = radius,
                style = stroke
            )

            // Left arm
            drawRoundRect(
                color = if (left) PpssppFillPressed else PpssppFillIdle,
                topLeft = Offset(2f, cy - armThick / 2f),
                size = Size(armLen, armThick),
                cornerRadius = radius
            )
            drawRoundRect(
                color = if (left) PpssppStrokePressed else PpssppStrokeIdle,
                topLeft = Offset(2f, cy - armThick / 2f),
                size = Size(armLen, armThick),
                cornerRadius = radius,
                style = stroke
            )

            // Right arm
            drawRoundRect(
                color = if (right) PpssppFillPressed else PpssppFillIdle,
                topLeft = Offset(w - armLen - 2f, cy - armThick / 2f),
                size = Size(armLen, armThick),
                cornerRadius = radius
            )
            drawRoundRect(
                color = if (right) PpssppStrokePressed else PpssppStrokeIdle,
                topLeft = Offset(w - armLen - 2f, cy - armThick / 2f),
                size = Size(armLen, armThick),
                cornerRadius = radius,
                style = stroke
            )

            // Subtle directional chevrons pointing toward each arm tip
            val chev = w * 0.055f
            val upPath = Path().apply {
                moveTo(cx, armLen * 0.30f)
                lineTo(cx - chev, armLen * 0.56f)
                lineTo(cx + chev, armLen * 0.56f)
                close()
            }
            val downPath = Path().apply {
                moveTo(cx, h - armLen * 0.30f)
                lineTo(cx - chev, h - armLen * 0.56f)
                lineTo(cx + chev, h - armLen * 0.56f)
                close()
            }
            val leftPath = Path().apply {
                moveTo(armLen * 0.30f, cy)
                lineTo(armLen * 0.56f, cy - chev)
                lineTo(armLen * 0.56f, cy + chev)
                close()
            }
            val rightPath = Path().apply {
                moveTo(w - armLen * 0.30f, cy)
                lineTo(w - armLen * 0.56f, cy - chev)
                lineTo(w - armLen * 0.56f, cy + chev)
                close()
            }
            drawPath(upPath, color = if (up) PpssppGlyphPressed else PpssppGlyphIdle)
            drawPath(downPath, color = if (down) PpssppGlyphPressed else PpssppGlyphIdle)
            drawPath(leftPath, color = if (left) PpssppGlyphPressed else PpssppGlyphIdle)
            drawPath(rightPath, color = if (right) PpssppGlyphPressed else PpssppGlyphIdle)

            // Minimalist center pivot ring
            drawCircle(
                color = PpssppStrokeIdle.copy(alpha = 0.45f),
                radius = w * 0.07f,
                center = Offset(cx, cy),
                style = Stroke(width = 1.2.dp.toPx())
            )
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun PpssppAnalogStick(
    size: Dp,
    onAnalog: (Int, Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    var centerPx by remember { mutableFloatStateOf(0f) }
    val knobX = remember { mutableFloatStateOf(0f) }
    val knobY = remember { mutableFloatStateOf(0f) }
    var activePointerId by remember { mutableIntStateOf(MotionEvent.INVALID_POINTER_ID) }
    val knobSize = size * 0.44f
    val maxTravelPx = with(density) { (size - knobSize).toPx() * 0.5f }.coerceAtLeast(16f)

    fun dispatchStick(rawX: Float, rawY: Float) {
        val cx = if (centerPx > 0f) centerPx else maxTravelPx * 1.5f
        val dx = rawX - cx
        val dy = rawY - cx
        val dist = sqrt(dx * dx + dy * dy).coerceAtLeast(0.001f)
        val clamped = dist.coerceAtMost(maxTravelPx)
        val nx = (dx / dist) * clamped
        val ny = (dy / dist) * clamped
        knobX.floatValue = nx
        knobY.floatValue = ny
        val normX = nx / maxTravelPx
        val normY = ny / maxTravelPx
        val ax = if (abs(normX) < 0.04f) 0 else (normX * 32767f).roundToInt().coerceIn(-32767, 32767)
        val ay = if (abs(normY) < 0.04f) 0 else (normY * 32767f).roundToInt().coerceIn(-32767, 32767)
        onAnalog(ax, ay)
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(PpssppFillIdle)
            .border(1.5.dp, PpssppStrokeIdle, CircleShape)
            .onSizeChanged { measured ->
                centerPx = minOf(measured.width, measured.height) / 2f
            }
            .pointerInteropFilter { ev ->
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                        if (activePointerId == MotionEvent.INVALID_POINTER_ID) {
                            val idx = ev.actionIndex
                            activePointerId = ev.getPointerId(idx)
                            dispatchStick(ev.getX(idx), ev.getY(idx))
                        }
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val idx = ev.findPointerIndex(activePointerId)
                        if (idx >= 0) {
                            dispatchStick(ev.getX(idx), ev.getY(idx))
                        }
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                        if (ev.getPointerId(ev.actionIndex) == activePointerId) {
                            activePointerId = MotionEvent.INVALID_POINTER_ID
                            knobX.floatValue = 0f
                            knobY.floatValue = 0f
                            onAnalog(0, 0)
                        }
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        activePointerId = MotionEvent.INVALID_POINTER_ID
                        knobX.floatValue = 0f
                        knobY.floatValue = 0f
                        onAnalog(0, 0)
                    }
                }
                true
            }
    ) {
        // Subtle authentic PPSSPP inner guide ring + tick marks
        Canvas(modifier = Modifier.fillMaxSize()) {
            val c = Offset(this.size.width / 2f, this.size.height / 2f)
            val r = this.size.minDimension * 0.32f
            drawCircle(
                color = PpssppStrokeIdle.copy(alpha = 0.25f),
                radius = r,
                center = c,
                style = Stroke(width = 1.dp.toPx())
            )
            val tickInner = this.size.minDimension * 0.42f
            val tickOuter = this.size.minDimension * 0.49f
            drawLine(PpssppStrokeIdle.copy(alpha = 0.35f), Offset(c.x, c.y - tickOuter), Offset(c.x, c.y - tickInner), strokeWidth = 1.2.dp.toPx())
            drawLine(PpssppStrokeIdle.copy(alpha = 0.35f), Offset(c.x, c.y + tickInner), Offset(c.x, c.y + tickOuter), strokeWidth = 1.2.dp.toPx())
            drawLine(PpssppStrokeIdle.copy(alpha = 0.35f), Offset(c.x - tickOuter, c.y), Offset(c.x - tickInner, c.y), strokeWidth = 1.2.dp.toPx())
            drawLine(PpssppStrokeIdle.copy(alpha = 0.35f), Offset(c.x + tickInner, c.y), Offset(c.x + tickOuter, c.y), strokeWidth = 1.2.dp.toPx())
        }
        // graphicsLayer updates on draw phase only -> 0 recompositions during drag
        Box(
            modifier = Modifier
                .graphicsLayer {
                    translationX = knobX.floatValue
                    translationY = knobY.floatValue
                }
                .size(knobSize)
                .clip(CircleShape)
                .background(Color(0x55FFFFFF))
                .border(1.8.dp, PpssppStrokePressed, CircleShape)
        )
    }
}
