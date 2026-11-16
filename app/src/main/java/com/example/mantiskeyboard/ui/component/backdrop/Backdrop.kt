/*
 * Vendored from Kyant0/backdrop v2.0.0 (io.github.kyant0:backdrop)
 * https://github.com/Kyant0/backdrop — Copyright 2025 Kyant0, Apache License 2.0
 *
 * Vendored so the library ships as source with this app (binary AARs compiled
 * against older Compose broke at runtime) and to add a backdrop resolution
 * scale for cheaper effect rendering. KMP expect/actual declarations were
 * merged into this single Android source set. Package renamed accordingly.
 */
package com.convx.music.ui.component.backdrop

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.unit.Density

interface Backdrop {

    val isCoordinatesDependent: Boolean

    /**
     * Versión de geometría usada por [DrawBackdropModifier] para omitir re-grabaciones
     * cuando no cambian ni el origen ni el desplazamiento del muestreador. Si devuelve `null`
     * se re-graba en cada dibujo (p. ej. [CanvasBackdrop]).
     */
    val backdropGeometryVersion: Int? get() = null

    /**
     * Desplazamiento efectivo de [selfCoordinates] dentro del espacio de coordenadas de este
     * backdrop, usado para detectar movimiento relativo entre el cristal y sus fuentes.
     */
    fun backdropOffsetIn(selfCoordinates: LayoutCoordinates?): Offset? = null

    /**
     * `true` si [rect] cae dentro de una región declarada estática por la fuente.
     */
    fun isBackdropRegionStatic(rect: Rect): Boolean = false

    fun DrawScope.drawBackdrop(
        density: Density,
        coordinates: LayoutCoordinates?,
        layerBlock: (GraphicsLayerScope.() -> Unit)? = null
    )
}
