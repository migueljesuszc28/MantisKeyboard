/*
 * Copyright 2026, compose-miuix-ui contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * the reference app InteractiveHighlight behavior, shared by Convx glass controls. The optional
 * radiusScale retains existing component-specific sizing; the default is the reference app's 1.2x.
 */
package com.example.mantiskeyboard.ui.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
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
) {
    private val pulse = Animatable(1f)
    private var pulseCenter = Offset.Zero
    private val positionAnimationSpec = spring(0.5f, 300f, Offset.VisibilityThreshold)
    private val pressProgressAnimation = Animatable(0f, 0.001f)
    private val positionAnimation = Animatable(Offset.Zero, Offset.VectorConverter, Offset.VisibilityThreshold)
    private var startPosition = Offset.Zero

    val pressProgress: Float get() = pressProgressAnimation.value
    val offset: Offset get() = positionAnimation.value - startPosition

    val modifier: Modifier = Modifier.drawWithContent {
        val r = pulse.value
        if (releasePulse && r < 1f) {
            val base = (size.minDimension * radiusScale).coerceAtLeast(1f)
            val ring = base * (0.5f + 1.3f * r)
            val a = spotAlpha * 1.1f * (1f - r)
            drawRect(
                brush = Brush.radialGradient(
                    colorStops = arrayOf(
                        0.0f to Color.White.copy(alpha = a * 0.35f),
                        0.6f to Color.White.copy(alpha = a),
                        1.0f to Color.White.copy(alpha = 0f),
                    ),
                    center = Offset(pulseCenter.x.coerceIn(0f, size.width), pulseCenter.y.coerceIn(0f, size.height)),
                    radius = ring,
                ),
                blendMode = BlendMode.Plus,
            )
        }
        val progress = pressProgressAnimation.value
        if (progress > 0f) {
            // Plus blending lifts sampled luminance without replacing backdrop detail.
            drawRect(
                color = Color.White.copy(alpha = sheenAlpha * progress),
                blendMode = BlendMode.Plus,
            )
            val pos = position(size, positionAnimation.value)
            val radius = (size.minDimension * radiusScale).coerceAtLeast(1f)
            val center = Offset(
                x = pos.x.coerceIn(0f, size.width),
                y = pos.y.coerceIn(0f, size.height),
            )
            val spotColor = Color.White.copy(alpha = spotAlpha * progress)
            drawRect(
                brush = Brush.radialGradient(
                    colorStops = arrayOf(
                        0.0f to spotColor,
                        0.5f to spotColor,
                        1.0f to Color.White.copy(alpha = 0f),
                    ),
                    center = center,
                    radius = radius,
                ),
                blendMode = BlendMode.Plus,
            )
        }
        drawContent()
    }

    val gestureModifier: Modifier = Modifier.pointerInput(animationScope, stopOnConsumed) {
        inspectDragGestures(
            stopOnConsumed = stopOnConsumed,
            onDragStart = { down ->
                startPosition = down.position
                animationScope.launch {
                    launch { pressProgressAnimation.animateTo(1f, pressProgressAnimationSpec) }
                    launch { positionAnimation.snapTo(startPosition) }
                }
            },
            onDragEnd = { release() },
            onDragCancel = { release() },
        ) { change, _ ->
            animationScope.launch { positionAnimation.snapTo(change.position) }
        }
    }

    private fun release() {
        if (releasePulse) {
            pulseCenter = positionAnimation.value
            animationScope.launch {
                pulse.snapTo(0f)
                pulse.animateTo(1f, tween(460, easing = FastOutSlowInEasing))
            }
        }
        animationScope.launch {
            launch { pressProgressAnimation.animateTo(0f, pressProgressAnimationSpec) }
            launch { positionAnimation.animateTo(startPosition, positionAnimationSpec) }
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
