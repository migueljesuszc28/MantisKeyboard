/*
 * Copyright 2026, compose-miuix-ui contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * the reference app InteractiveHighlight behavior, shared by Convx glass controls. The optional
 * radiusScale retains existing component-specific sizing; the default is the reference app's 1.2x.
 */
package com.example.mantiskeyboard.ui.component

import android.graphics.BlendMode as AndroidBlendMode
import android.graphics.Color as AndroidColor
import android.graphics.Matrix
import android.graphics.Paint as AndroidPaint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.util.fastFirstOrNull
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Draws a press-driven additive sheen. Drawing and gesture modifiers are separate so the
 * sheen can cover a recorded glass layer while its hit target remains on the moving indicator.
 */
class InteractiveHighlight(
    private val animationScope: CoroutineScope,
    private val position: (size: Size, offset: Offset) -> Offset = { _, offset -> offset },
    private val radiusScale: Float = 1.5f,
    // Overall lift and finger-spot strength. Menus (iOS 27) use a much brighter bloom.
    private val sheenAlpha: Float = 0.08f,
    private val spotAlpha: Float = 0.15f,
    /**
     * iOS 27 menus: letting go sends a soft glow ring out from the finger that fades as
     * it spreads (the "let go" pulse in the reference clip). Off for buttons.
     */
    private val releasePulse: Boolean = false,
    private val stopOnConsumed: Boolean = true,
    private val pressProgressAnimationSpec: AnimationSpec<Float> = spring(0.5f, 300f, 0.001f),
    private val pressDelayMillis: Long = 0L,
) {
    private val pulse = Animatable(1f)
    private var pulseCenter = Offset.Zero
    private val positionAnimationSpec = spring(0.5f, 300f, Offset.VisibilityThreshold)
    private val pressProgressAnimation = Animatable(0f, 0.001f)
    private val positionAnimation = Animatable(Offset.Zero, Offset.VectorConverter, Offset.VisibilityThreshold)
    private val liveDragOffset = mutableStateOf<Offset?>(null)
    private var startPosition = Offset.Zero
    private var useCenterSpot = false
    private var tapPulseJob: Job? = null
    private var pressDelayJob: Job? = null
    private var releaseJob: Job? = null

    private val shaderMatrix = Matrix()
    private val unitPulseShader = RadialGradient(
        0f,
        0f,
        1f,
        intArrayOf(
            AndroidColor.argb(89, 255, 255, 255),
            AndroidColor.WHITE,
            AndroidColor.argb(0, 255, 255, 255)
        ),
        floatArrayOf(0.0f, 0.6f, 1.0f),
        Shader.TileMode.CLAMP
    )
    private val pulsePaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
        style = AndroidPaint.Style.FILL
        shader = unitPulseShader
        applyAdditiveBlend(this)
    }
    private val unitSpotShader = RadialGradient(
        0f,
        0f,
        1f,
        intArrayOf(
            AndroidColor.WHITE,
            AndroidColor.WHITE,
            AndroidColor.argb(0, 255, 255, 255)
        ),
        floatArrayOf(0.0f, 0.5f, 1.0f),
        Shader.TileMode.CLAMP
    )
    private val spotPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
        style = AndroidPaint.Style.FILL
        shader = unitSpotShader
        applyAdditiveBlend(this)
    }
    private val sheenPaint = AndroidPaint().apply {
        style = AndroidPaint.Style.FILL
        color = AndroidColor.WHITE
        applyAdditiveBlend(this)
    }

    private fun applyAdditiveBlend(paint: AndroidPaint) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            paint.blendMode = AndroidBlendMode.PLUS
        } else {
            paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD)
        }
    }

    val pressProgress: Float get() = pressProgressAnimation.value
    val offset: Offset
        get() = if (useCenterSpot) {
            Offset.Zero
        } else {
            (liveDragOffset.value ?: positionAnimation.value) - startPosition
        }

    val modifier: Modifier = Modifier.drawWithContent {
        val r = pulse.value
        val showPulse = releasePulse && r < 1f
        val progress = pressProgressAnimation.value
        if (showPulse || progress > 0f) {
            drawIntoCanvas { canvas ->
                val nc = canvas.nativeCanvas
                if (showPulse) {
                    val base = (size.minDimension * radiusScale).coerceAtLeast(1f)
                    val ring = base * (0.5f + 1.3f * r)
                    val a = spotAlpha * 1.1f * (1f - r)
                    val cx = pulseCenter.x.coerceIn(0f, size.width)
                    val cy = pulseCenter.y.coerceIn(0f, size.height)
                    shaderMatrix.setScale(ring, ring)
                    shaderMatrix.postTranslate(cx, cy)
                    unitPulseShader.setLocalMatrix(shaderMatrix)
                    pulsePaint.alpha = (a.coerceIn(0f, 1f) * 255f).toInt()
                    nc.drawRect(0f, 0f, size.width, size.height, pulsePaint)
                }
                if (progress > 0f) {
                    // Plus blending lifts sampled luminance without replacing backdrop detail.
                    sheenPaint.alpha = ((sheenAlpha * progress).coerceIn(0f, 1f) * 255f).toInt()
                    nc.drawRect(0f, 0f, size.width, size.height, sheenPaint)

                    val pos = if (useCenterSpot) {
                        Offset(size.width * 0.5f, size.height * 0.5f)
                    } else {
                        position(size, liveDragOffset.value ?: positionAnimation.value)
                    }
                    val radius = (size.minDimension * radiusScale).coerceAtLeast(1f)
                    val cx = pos.x.coerceIn(0f, size.width)
                    val cy = pos.y.coerceIn(0f, size.height)
                    shaderMatrix.setScale(radius, radius)
                    shaderMatrix.postTranslate(cx, cy)
                    unitSpotShader.setLocalMatrix(shaderMatrix)
                    spotPaint.alpha = ((spotAlpha * progress).coerceIn(0f, 1f) * 255f).toInt()
                    nc.drawRect(0f, 0f, size.width, size.height, spotPaint)
                }
            }
        }
        drawContent()
    }

    val gestureModifier: Modifier = Modifier.pointerInput(animationScope, stopOnConsumed, pressDelayMillis) {
        inspectDragGestures(
            stopOnConsumed = stopOnConsumed,
            onDragStart = { down ->
                useCenterSpot = false
                tapPulseJob?.cancel()
                pressDelayJob?.cancel()
                releaseJob?.cancel()
                startPosition = down.position
                liveDragOffset.value = startPosition
                if (pressDelayMillis > 0L) {
                    pressDelayJob = animationScope.launch {
                        delay(pressDelayMillis)
                        pressProgressAnimation.animateTo(1f, pressProgressAnimationSpec)
                    }
                } else {
                    pressDelayJob = animationScope.launch {
                        pressProgressAnimation.animateTo(1f, pressProgressAnimationSpec)
                    }
                }
            },
            onDragEnd = {
                val quickTapBeforeDelay =
                    pressDelayMillis > 0L && pressDelayJob?.isActive == true && pressProgressAnimation.value < 0.01f
                pressDelayJob?.cancel()
                if (quickTapBeforeDelay) {
                    liveDragOffset.value = null
                    triggerTapPulse()
                } else {
                    release()
                }
            },
            onDragCancel = {
                pressDelayJob?.cancel()
                release()
            },
        ) { change, _ ->
            if (pressDelayMillis <= 0L || pressProgressAnimation.value > 0f) {
                liveDragOffset.value = change.position
            }
        }
    }

    /**
     * Dispara el brillo interactivo de forma programática (útil para vistas nativas como
     * `InlineContentView` cuyo toque llega vía `OnClickListener` y no por `pointerInput`).
     */
    fun triggerTapPulse() {
        useCenterSpot = true
        releaseJob?.cancel()
        tapPulseJob?.cancel()
        tapPulseJob = animationScope.launch {
            pressProgressAnimation.animateTo(1f, tween(durationMillis = 75, easing = FastOutSlowInEasing))
            pressProgressAnimation.animateTo(0f, pressProgressAnimationSpec)
        }
    }

    private fun release() {
        tapPulseJob?.cancel()
        val lastDrag = liveDragOffset.value
        val releasePos = lastDrag ?: positionAnimation.value
        if (!releasePulse && pressProgressAnimation.value == 0f && releasePos == startPosition) {
            if (lastDrag != null && positionAnimation.value != startPosition) {
                releaseJob?.cancel()
                releaseJob = animationScope.launch {
                    positionAnimation.snapTo(startPosition)
                    if (liveDragOffset.value == lastDrag) {
                        liveDragOffset.value = null
                    }
                }
            } else {
                liveDragOffset.value = null
            }
            return
        }
        releaseJob?.cancel()
        releaseJob = animationScope.launch {
            if (lastDrag != null) {
                positionAnimation.snapTo(lastDrag)
                if (liveDragOffset.value == lastDrag) {
                    liveDragOffset.value = null
                }
            }
            if (releasePulse) {
                pulseCenter = releasePos
                launch {
                    pulse.snapTo(0f)
                    pulse.animateTo(1f, tween(460, easing = FastOutSlowInEasing))
                }
            }
            launch { pressProgressAnimation.animateTo(0f, pressProgressAnimationSpec) }
            if (releasePos != startPosition) {
                launch { positionAnimation.animateTo(startPosition, positionAnimationSpec) }
            }
        }
    }
}

private suspend fun PointerInputScope.inspectDragGestures(
    stopOnConsumed: Boolean = true,
    onDragStart: (down: PointerInputChange) -> Unit = {},
    onDragEnd: (change: PointerInputChange) -> Unit = {},
    onDragCancel: () -> Unit = {},
    onDrag: (change: PointerInputChange, dragAmount: Offset) -> Unit
) {
    awaitEachGesture {
        val initialDown = awaitFirstDown(false, PointerEventPass.Initial)

        val down = if (stopOnConsumed) awaitFirstDown(false) else initialDown
        val drag = initialDown

        onDragStart(down)
        onDrag(drag, Offset.Zero)
        val upEvent =
            drag(
                pointerId = drag.id,
                pass = if (stopOnConsumed) PointerEventPass.Main else PointerEventPass.Initial,
                stopOnConsumed = stopOnConsumed,
                onDrag = { onDrag(it, it.positionChange()) }
            )
        if (upEvent == null) {
            onDragCancel()
        } else {
            onDragEnd(upEvent)
        }
    }
}

private suspend inline fun AwaitPointerEventScope.drag(
    pointerId: PointerId,
    pass: PointerEventPass,
    stopOnConsumed: Boolean,
    onDrag: (PointerInputChange) -> Unit
): PointerInputChange? {
    val isPointerUp = currentEvent.changes.fastFirstOrNull { it.id == pointerId }?.pressed != true
    if (isPointerUp) {
        return null
    }
    var pointer = pointerId
    while (true) {
        val change = awaitDragOrUp(pointer, pass) ?: return null
        if (stopOnConsumed && change.isConsumed) {
            return null
        }
        if (change.changedToUpIgnoreConsumed() || !change.pressed) {
            return change
        }
        onDrag(change)
        pointer = change.id
    }
}

private suspend inline fun AwaitPointerEventScope.awaitDragOrUp(
    pointerId: PointerId,
    pass: PointerEventPass
): PointerInputChange? {
    var pointer = pointerId
    while (true) {
        val event = awaitPointerEvent(pass)
        val dragEvent = event.changes.fastFirstOrNull { it.id == pointer } ?: return null
        if (dragEvent.changedToUpIgnoreConsumed() || !dragEvent.pressed) {
            val otherDown = event.changes.fastFirstOrNull { it.pressed }
            if (otherDown == null) {
                return dragEvent
            } else {
                pointer = otherDown.id
            }
        } else {
            val hasDragged = dragEvent.previousPosition != dragEvent.position
            if (hasDragged) {
                return dragEvent
            }
        }
    }
}
