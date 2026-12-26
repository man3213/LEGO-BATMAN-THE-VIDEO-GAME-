package com.example.ui

import android.view.MotionEvent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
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
import com.example.ui.theme.Ds2Circle
import com.example.ui.theme.Ds2Cross
import com.example.ui.theme.Ds2Square
import com.example.ui.theme.Ds2Triangle
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.roundToInt
import kotlin.math.sqrt

// Translucent DualShock 2 (PS2) frosted-glass virtual controller styling
private val Ds2FillIdle = Color(0x22FFFFFF)
private val Ds2FillPressed = Color(0x78FFFFFF)
private val Ds2StrokeIdle = Color(0x88FFFFFF)
private val Ds2StrokePressed = Color(0xEEFFFFFF)
private val Ds2GlyphIdle = Color(0xDDFFFFFF)
private val Ds2GlyphPressed = Color(0xFF0E1420)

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
    val dpadTotalSize = (144f * clampedScale).coerceAtLeast(122f).dp
    val analogSize = (102f * clampedScale).coerceAtLeast(86f).dp
    val shoulderWidth = (82f * clampedScale).coerceAtLeast(66f).dp
    val sideInset = 18.dp
    val bottomInset = 14.dp

    Box(
        modifier = modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(horizontal = sideInset, vertical = 4.dp)
            .alpha(clampedOpacity)
    ) {
        // Top-left: compact L1/L2 triggers + SELECT pill tucked cleanly clear of HUD portraits
        Row(
            modifier = Modifier.align(Alignment.TopStart),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Ds2ShoulderButton(
                label = "L1",
                id = LibretroNative.BTN_L,
                width = (shoulderWidth * 0.76f).coerceAtLeast(52.dp),
                isLeft = true,
                hapticEnabled = hapticEnabled,
                onButton = onButton,
                modifier = Modifier.testTag("vpad_l")
            )
            Ds2ShoulderButton(
                label = "L2",
                id = LibretroNative.BTN_L2,
                width = (shoulderWidth * 0.66f).coerceAtLeast(48.dp),
                isLeft = true,
                hapticEnabled = hapticEnabled,
                onButton = onButton,
                modifier = Modifier.testTag("vpad_l2")
            )
            Ds2PillButton(
                label = "SELECT",
                id = LibretroNative.BTN_SELECT,
                width = 58.dp,
                hapticEnabled = hapticEnabled,
                onButton = onButton,
                modifier = Modifier.testTag("vpad_select")
            )
        }

        // Top-right: compact START pill + R2/R1 triggers tucked cleanly clear of HUD portraits
        Row(
            modifier = Modifier.align(Alignment.TopEnd),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Ds2PillButton(
                label = "START",
                id = LibretroNative.BTN_START,
                width = 58.dp,
                hapticEnabled = hapticEnabled,
                onButton = onButton,
                modifier = Modifier.testTag("vpad_start")
            )
            Ds2ShoulderButton(
                label = "R2",
                id = LibretroNative.BTN_R2,
                width = (shoulderWidth * 0.66f).coerceAtLeast(48.dp),
                isLeft = false,
                hapticEnabled = hapticEnabled,
                onButton = onButton,
                modifier = Modifier.testTag("vpad_r2")
            )
            Ds2ShoulderButton(
                label = "R1",
                id = LibretroNative.BTN_R,
                width = (shoulderWidth * 0.76f).coerceAtLeast(52.dp),
                isLeft = false,
                hapticEnabled = hapticEnabled,
                onButton = onButton,
                modifier = Modifier.testTag("vpad_r")
            )
        }

        // Bottom-left: 8-way DualShock 2 Cross D-Pad + Left Analog Stick
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(bottom = bottomInset, start = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Ds2CrossDpad(
                size = dpadTotalSize,
                hapticEnabled = hapticEnabled,
                onButton = onButton,
                modifier = Modifier.testTag("vpad_dpad")
            )
            Ds2AnalogStick(
                size = analogSize,
                onAnalog = onAnalog,
                modifier = Modifier.testTag("vpad_analog")
            )
        }

        // Bottom-right: DualShock 2 face button diamond (Triangle / Square / Circle / Cross)
        Box(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(bottom = bottomInset + 6.dp, end = 4.dp)
                .size(faceSize * 2.95f)
        ) {
            Ds2FaceButton(
                label = "△",
                id = LibretroNative.BTN_TRIANGLE,
                size = faceSize,
                tint = Ds2Triangle,
                hapticEnabled = hapticEnabled,
                onButton = onButton,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .testTag("vpad_triangle")
            )
            Ds2FaceButton(
                label = "□",
                id = LibretroNative.BTN_SQUARE,
                size = faceSize,
                tint = Ds2Square,
                hapticEnabled = hapticEnabled,
                onButton = onButton,
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .testTag("vpad_square")
            )
            Ds2FaceButton(
                label = "○",
                id = LibretroNative.BTN_CIRCLE,
                size = faceSize,
                tint = Ds2Circle,
                hapticEnabled = hapticEnabled,
                onButton = onButton,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .testTag("vpad_circle")
            )
            Ds2FaceButton(
                label = "✕",
                id = LibretroNative.BTN_CROSS,
                size = faceSize,
                tint = Ds2Cross,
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
private fun Ds2ShoulderButton(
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
        RoundedCornerShape(topStart = 18.dp, topEnd = 9.dp, bottomStart = 7.dp, bottomEnd = 16.dp)
    } else {
        RoundedCornerShape(topStart = 9.dp, topEnd = 18.dp, bottomStart = 16.dp, bottomEnd = 7.dp)
    }

    // Reserve full 48.dp touch target vertically while rendering a sleek compact trigger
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
                .size(width, 36.dp)
                .clip(shape)
                .background(if (pressed) Ds2FillPressed else Ds2FillIdle)
                .border(
                    width = if (pressed) 2.dp else 1.4.dp,
                    color = if (pressed) Ds2StrokePressed else Ds2StrokeIdle,
                    shape = shape
                )
        ) {
            Text(
                text = label,
                color = if (pressed) Ds2GlyphPressed else Ds2GlyphIdle,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun Ds2PillButton(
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
                .size(width, 28.dp)
                .clip(RoundedCornerShape(50))
                .background(if (pressed) Ds2FillPressed else Ds2FillIdle)
                .border(
                    width = if (pressed) 1.8.dp else 1.25.dp,
                    color = if (pressed) Ds2StrokePressed else Ds2StrokeIdle,
                    shape = RoundedCornerShape(50)
                )
        ) {
            Text(
                text = label,
                color = if (pressed) Ds2GlyphPressed else Ds2GlyphIdle,
                fontSize = 9.5.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.5.sp
            )
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun Ds2FaceButton(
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
            .background(if (pressed) tint.copy(alpha = 0.68f) else Ds2FillIdle)
            .border(
                width = if (pressed) 2.2.dp else 1.6.dp,
                color = if (pressed) Ds2StrokePressed else Ds2StrokeIdle,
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
            color = if (pressed) Ds2StrokePressed else tint.copy(alpha = 0.92f),
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold
        )
    }
}

/**
 * Unified 8-way DualShock 2 directional pad with smooth diagonal sliding.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun Ds2CrossDpad(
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
                color = if (up) Ds2FillPressed else Ds2FillIdle,
                topLeft = Offset(cx - armThick / 2f, 2f),
                size = Size(armThick, armLen),
                cornerRadius = radius
            )
            drawRoundRect(
                color = if (up) Ds2StrokePressed else Ds2StrokeIdle,
                topLeft = Offset(cx - armThick / 2f, 2f),
                size = Size(armThick, armLen),
                cornerRadius = radius,
                style = stroke
            )

            // Down arm
            drawRoundRect(
                color = if (down) Ds2FillPressed else Ds2FillIdle,
                topLeft = Offset(cx - armThick / 2f, h - armLen - 2f),
                size = Size(armThick, armLen),
                cornerRadius = radius
            )
            drawRoundRect(
                color = if (down) Ds2StrokePressed else Ds2StrokeIdle,
                topLeft = Offset(cx - armThick / 2f, h - armLen - 2f),
                size = Size(armThick, armLen),
                cornerRadius = radius,
                style = stroke
            )

            // Left arm
            drawRoundRect(
                color = if (left) Ds2FillPressed else Ds2FillIdle,
                topLeft = Offset(2f, cy - armThick / 2f),
                size = Size(armLen, armThick),
                cornerRadius = radius
            )
            drawRoundRect(
                color = if (left) Ds2StrokePressed else Ds2StrokeIdle,
                topLeft = Offset(2f, cy - armThick / 2f),
                size = Size(armLen, armThick),
                cornerRadius = radius,
                style = stroke
            )

            // Right arm
            drawRoundRect(
                color = if (right) Ds2FillPressed else Ds2FillIdle,
                topLeft = Offset(w - armLen - 2f, cy - armThick / 2f),
                size = Size(armLen, armThick),
                cornerRadius = radius
            )
            drawRoundRect(
                color = if (right) Ds2StrokePressed else Ds2StrokeIdle,
                topLeft = Offset(w - armLen - 2f, cy - armThick / 2f),
                size = Size(armLen, armThick),
                cornerRadius = radius,
                style = stroke
            )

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
            drawPath(upPath, color = if (up) Ds2GlyphPressed else Ds2GlyphIdle)
            drawPath(downPath, color = if (down) Ds2GlyphPressed else Ds2GlyphIdle)
            drawPath(leftPath, color = if (left) Ds2GlyphPressed else Ds2GlyphIdle)
            drawPath(rightPath, color = if (right) Ds2GlyphPressed else Ds2GlyphIdle)

            drawCircle(
                color = Ds2StrokeIdle.copy(alpha = 0.45f),
                radius = w * 0.07f,
                center = Offset(cx, cy),
                style = Stroke(width = 1.2.dp.toPx())
            )
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun Ds2AnalogStick(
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
            .background(Ds2FillIdle)
            .border(1.5.dp, Ds2StrokeIdle, CircleShape)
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
        Canvas(modifier = Modifier.fillMaxSize()) {
            val c = Offset(this.size.width / 2f, this.size.height / 2f)
            val r = this.size.minDimension * 0.32f
            drawCircle(
                color = Ds2StrokeIdle.copy(alpha = 0.25f),
                radius = r,
                center = c,
                style = Stroke(width = 1.dp.toPx())
            )
            val tickInner = this.size.minDimension * 0.42f
            val tickOuter = this.size.minDimension * 0.49f
            drawLine(Ds2StrokeIdle.copy(alpha = 0.35f), Offset(c.x, c.y - tickOuter), Offset(c.x, c.y - tickInner), strokeWidth = 1.2.dp.toPx())
            drawLine(Ds2StrokeIdle.copy(alpha = 0.35f), Offset(c.x, c.y + tickInner), Offset(c.x, c.y + tickOuter), strokeWidth = 1.2.dp.toPx())
            drawLine(Ds2StrokeIdle.copy(alpha = 0.35f), Offset(c.x - tickOuter, c.y), Offset(c.x - tickInner, c.y), strokeWidth = 1.2.dp.toPx())
            drawLine(Ds2StrokeIdle.copy(alpha = 0.35f), Offset(c.x + tickInner, c.y), Offset(c.x + tickOuter, c.y), strokeWidth = 1.2.dp.toPx())
        }
        Box(
            modifier = Modifier
                .graphicsLayer {
                    translationX = knobX.floatValue
                    translationY = knobY.floatValue
                }
                .size(knobSize)
                .clip(CircleShape)
                .background(Color(0x55FFFFFF))
                .border(1.8.dp, Ds2StrokePressed, CircleShape)
        )
    }
}
