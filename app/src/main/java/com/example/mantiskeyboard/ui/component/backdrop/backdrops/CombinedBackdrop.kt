/*
 * Vendored from Kyant0/backdrop v2.0.0 (io.github.kyant0:backdrop)
 * https://github.com/Kyant0/backdrop — Copyright 2025 Kyant0, Apache License 2.0
 *
 * Vendored so the library ships as source with this app (binary AARs compiled
 * against older Compose broke at runtime) and to add a backdrop resolution
 * scale for cheaper effect rendering. KMP expect/actual declarations were
 * merged into this single Android source set. Package renamed accordingly.
 */
package com.convx.music.ui.component.backdrop.backdrops

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.unit.Density
import com.convx.music.ui.component.backdrop.Backdrop

@Composable
fun rememberCombinedBackdrop(
    backdrop1: Backdrop,
    backdrop2: Backdrop
): Backdrop {
    return remember(backdrop1, backdrop2) {
        combineBackdrops(backdrop1, backdrop2)
    }
}

internal fun combineBackdrops(
    backdrop1: Backdrop,
    backdrop2: Backdrop
): Backdrop = when {
    backdrop1 === emptyBackdrop() -> backdrop2
    backdrop2 === emptyBackdrop() -> backdrop1
    else -> Combined2Backdrops(backdrop1, backdrop2)
}

@Composable
fun rememberCombinedBackdrop(
    backdrop1: Backdrop,
    backdrop2: Backdrop,
    backdrop3: Backdrop
): Backdrop {
    return remember(backdrop1, backdrop2, backdrop3) {
        Combined3Backdrops(backdrop1, backdrop2, backdrop3)
    }
}

@Composable
fun rememberCombinedBackdrop(vararg backdrops: Backdrop): Backdrop {
    return remember(*backdrops) {
        CombinedBackdrops(*backdrops)
    }
}

@Immutable
private class Combined2Backdrops(
    val backdrop1: Backdrop,
    val backdrop2: Backdrop
) : Backdrop {

    override val isCoordinatesDependent: Boolean =
        backdrop1.isCoordinatesDependent || backdrop2.isCoordinatesDependent

    override val backdropGeometryVersion: Int?
        get() {
            val v1 = backdrop1.backdropGeometryVersion ?: return null
            val v2 = backdrop2.backdropGeometryVersion ?: return null
            return 31 * v1 + v2
        }

    override fun backdropOffsetIn(selfCoordinates: LayoutCoordinates?): Offset? {
        val o1 = backdrop1.backdropOffsetIn(selfCoordinates) ?: return null
        val o2 = backdrop2.backdropOffsetIn(selfCoordinates) ?: return null
        return Offset(o1.x * 3f + o2.x, o1.y * 3f + o2.y)
    }

    override fun DrawScope.drawBackdrop(
        density: Density,
        coordinates: LayoutCoordinates?,
        layerBlock: (GraphicsLayerScope.() -> Unit)?
    ) {
        with(backdrop1) { drawBackdrop(density, coordinates, layerBlock) }
        with(backdrop2) { drawBackdrop(density, coordinates, layerBlock) }
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is Combined2Backdrops) return false
        return backdrop1 == other.backdrop1 && backdrop2 == other.backdrop2
    }

    override fun hashCode(): Int = 31 * backdrop1.hashCode() + backdrop2.hashCode()
}

@Immutable
private class Combined3Backdrops(
    val backdrop1: Backdrop,
    val backdrop2: Backdrop,
    val backdrop3: Backdrop
) : Backdrop {

    override val isCoordinatesDependent: Boolean =
        backdrop1.isCoordinatesDependent ||
                backdrop2.isCoordinatesDependent ||
                backdrop3.isCoordinatesDependent

    override val backdropGeometryVersion: Int?
        get() {
            val v1 = backdrop1.backdropGeometryVersion ?: return null
            val v2 = backdrop2.backdropGeometryVersion ?: return null
            val v3 = backdrop3.backdropGeometryVersion ?: return null
            return (31 * v1 + v2) * 31 + v3
        }

    override fun backdropOffsetIn(selfCoordinates: LayoutCoordinates?): Offset? {
        val o1 = backdrop1.backdropOffsetIn(selfCoordinates) ?: return null
        val o2 = backdrop2.backdropOffsetIn(selfCoordinates) ?: return null
        val o3 = backdrop3.backdropOffsetIn(selfCoordinates) ?: return null
        return Offset(o1.x * 9f + o2.x * 3f + o3.x, o1.y * 9f + o2.y * 3f + o3.y)
    }

    override fun DrawScope.drawBackdrop(
        density: Density,
        coordinates: LayoutCoordinates?,
        layerBlock: (GraphicsLayerScope.() -> Unit)?
    ) {
        with(backdrop1) { drawBackdrop(density, coordinates, layerBlock) }
        with(backdrop2) { drawBackdrop(density, coordinates, layerBlock) }
        with(backdrop3) { drawBackdrop(density, coordinates, layerBlock) }
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is Combined3Backdrops) return false
        return backdrop1 == other.backdrop1 &&
            backdrop2 == other.backdrop2 &&
            backdrop3 == other.backdrop3
    }

    override fun hashCode(): Int {
        var result = backdrop1.hashCode()
        result = 31 * result + backdrop2.hashCode()
        result = 31 * result + backdrop3.hashCode()
        return result
    }
}

@Immutable
private class CombinedBackdrops(
    vararg val backdrops: Backdrop
) : Backdrop {

    override val isCoordinatesDependent: Boolean =
        backdrops.any { it.isCoordinatesDependent }

    override val backdropGeometryVersion: Int?
        get() {
            var hash = 17
            for (i in backdrops.indices) {
                val v = backdrops[i].backdropGeometryVersion ?: return null
                hash = 31 * hash + v
            }
            return hash
        }

    override fun backdropOffsetIn(selfCoordinates: LayoutCoordinates?): Offset? {
        var sx = 0f
        var sy = 0f
        for (i in backdrops.indices) {
            val o = backdrops[i].backdropOffsetIn(selfCoordinates) ?: return null
            sx = sx * 3f + o.x
            sy = sy * 3f + o.y
        }
        return Offset(sx, sy)
    }

    override fun DrawScope.drawBackdrop(
        density: Density,
        coordinates: LayoutCoordinates?,
        layerBlock: (GraphicsLayerScope.() -> Unit)?
    ) {
        backdrops.forEach { backdrop ->
            with(backdrop) { drawBackdrop(density, coordinates, layerBlock) }
        }
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CombinedBackdrops) return false
        return backdrops.contentEquals(other.backdrops)
    }

    override fun hashCode(): Int = backdrops.contentHashCode()
}
