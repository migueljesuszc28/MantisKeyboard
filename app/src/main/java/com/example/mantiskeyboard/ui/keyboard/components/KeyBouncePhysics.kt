package com.example.mantiskeyboard.ui.keyboard.components

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Física de resorte ligera y determinista para la animación de rebote de teclas.
 * Evita los fallos de `minimumVisibleChange` por defecto de `SpringAnimation` y garantiza
 * rebote visible incluso en pulsaciones ultrarrápidas (sub-vsync).
 */
internal object KeyBouncePhysics {
    const val SCALE_REST = 1.0f
    const val SCALE_PRESSED = 0.85f

    /** Compresión inicial inmediata al tocar para respuesta visual en el mismo frame (0 lag). */
    const val INSTANT_PRESS_SCALE = 0.92f
    const val INSTANT_PRESS_VELOCITY = -3.8f

    /** Compresión mínima garantizada al soltar rápido antes del primer tick de vsync. */
    const val QUICK_TAP_MIN_RELEASE_THRESHOLD = 0.89f
    const val QUICK_TAP_RELEASE_SCALE = 0.865f
    const val QUICK_TAP_RELEASE_VELOCITY = -1.4f

    const val PRESS_STIFFNESS = 3400f
    const val PRESS_DAMPING_RATIO = 0.85f

    const val RELEASE_STIFFNESS = 2500f
    const val RELEASE_DAMPING_RATIO = 0.50f

    const val VALUE_THRESHOLD = 0.0015f
    const val VELOCITY_THRESHOLD = 0.05f
    const val MAX_DT_SECONDS = 0.032f
    const val MIN_DT_SECONDS = 0.001f
    const val MAX_SUBSTEP_SECONDS = 0.004f

    private val PRESS_DAMPING_COEFF = 2f * PRESS_DAMPING_RATIO * sqrt(PRESS_STIFFNESS)
    private val RELEASE_DAMPING_COEFF = 2f * RELEASE_DAMPING_RATIO * sqrt(RELEASE_STIFFNESS)

    fun startPress(key: KeyboardLayoutEngine.Key) {
        key.targetScale = SCALE_PRESSED
        if (key.currentScale > INSTANT_PRESS_SCALE) {
            key.currentScale = INSTANT_PRESS_SCALE
        }
        key.scaleVelocity = min(key.scaleVelocity, INSTANT_PRESS_VELOCITY)
    }

    fun startRelease(key: KeyboardLayoutEngine.Key) {
        key.targetScale = SCALE_REST
        if (key.currentScale > QUICK_TAP_MIN_RELEASE_THRESHOLD) {
            key.currentScale = QUICK_TAP_RELEASE_SCALE
            key.scaleVelocity = QUICK_TAP_RELEASE_VELOCITY
        }
    }

    fun resetImmediate(key: KeyboardLayoutEngine.Key) {
        key.targetScale = SCALE_REST
        key.currentScale = SCALE_REST
        key.scaleVelocity = 0f
    }

    /**
     * Avanza la simulación de resorte de [key] un paso [dtSeconds].
     * @return `true` si la animación alcanzó equilibrio y terminó; `false` si debe continuar.
     */
    fun step(key: KeyboardLayoutEngine.Key, dtSeconds: Float): Boolean {
        val target = key.targetScale
        val dt = dtSeconds.coerceIn(MIN_DT_SECONDS, MAX_DT_SECONDS)
        val subSteps = ceil(dt / MAX_SUBSTEP_SECONDS).toInt().coerceIn(1, 8)
        val subDt = dt / subSteps

        val isReleasing = target >= SCALE_REST - 0.01f
        val stiffness = if (isReleasing) RELEASE_STIFFNESS else PRESS_STIFFNESS
        val dampingCoeff = if (isReleasing) RELEASE_DAMPING_COEFF else PRESS_DAMPING_COEFF

        var scale = key.currentScale
        var velocity = key.scaleVelocity

        var s = 0
        while (s < subSteps) {
            val displacement = scale - target
            val accel = -stiffness * displacement - dampingCoeff * velocity
            velocity += accel * subDt
            scale += velocity * subDt
            s++
        }

        if (abs(scale - target) < VALUE_THRESHOLD && abs(velocity) < VELOCITY_THRESHOLD) {
            key.currentScale = target
            key.scaleVelocity = 0f
            return true
        }

        key.currentScale = scale.coerceIn(0.75f, 1.12f)
        key.scaleVelocity = velocity
        return false
    }
}
