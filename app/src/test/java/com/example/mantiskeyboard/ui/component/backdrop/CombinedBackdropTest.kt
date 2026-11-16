package com.example.mantiskeyboard.ui.component.backdrop

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.unit.Density
import com.convx.music.ui.component.backdrop.Backdrop
import com.convx.music.ui.component.backdrop.backdrops.combineBackdrops
import com.convx.music.ui.component.backdrop.backdrops.emptyBackdrop
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class CombinedBackdropTest {

    private class FakeBackdrop(
        override var backdropGeometryVersion: Int?,
        var offset: Offset?,
        override val isCoordinatesDependent: Boolean = true,
    ) : Backdrop {
        override fun backdropOffsetIn(selfCoordinates: LayoutCoordinates?): Offset? = offset

        override fun DrawScope.drawBackdrop(
            density: Density,
            coordinates: LayoutCoordinates?,
            layerBlock: (GraphicsLayerScope.() -> Unit)?,
        ) = Unit
    }

    @Test
    fun combineBackdrops_unwrapsEmptyBackdrop() {
        val layer = FakeBackdrop(backdropGeometryVersion = 1, offset = Offset(4f, 8f))

        assertSame(layer, combineBackdrops(emptyBackdrop(), layer))
        assertSame(layer, combineBackdrops(layer, emptyBackdrop()))
        assertSame(emptyBackdrop(), combineBackdrops(emptyBackdrop(), emptyBackdrop()))
    }

    @Test
    fun combinedBackdrop_propagatesVersionAndChangesWhenEitherChildChanges() {
        val parent = FakeBackdrop(backdropGeometryVersion = 1, offset = Offset.Zero)
        val scroll = FakeBackdrop(backdropGeometryVersion = 2, offset = Offset.Zero)
        val combined = combineBackdrops(parent, scroll)

        val initialVersion = combined.backdropGeometryVersion
        assertEquals(31 * 1 + 2, initialVersion)

        parent.backdropGeometryVersion = 2
        assertNotEquals(initialVersion, combined.backdropGeometryVersion)

        val afterParentChange = combined.backdropGeometryVersion
        scroll.backdropGeometryVersion = 3
        assertNotEquals(afterParentChange, combined.backdropGeometryVersion)

        scroll.backdropGeometryVersion = null
        assertNull(combined.backdropGeometryVersion)
    }

    @Test
    fun combinedBackdrop_propagatesOffsetsAndHandlesNull() {
        val parent = FakeBackdrop(backdropGeometryVersion = 1, offset = Offset(10f, 20f))
        val scroll = FakeBackdrop(backdropGeometryVersion = 1, offset = Offset(3f, 4f))
        val combined = combineBackdrops(parent, scroll)

        val o1 = combined.backdropOffsetIn(null)
        assertEquals(33f, o1?.x ?: Float.NaN, 0.001f)
        assertEquals(64f, o1?.y ?: Float.NaN, 0.001f)

        scroll.offset = Offset(5f, 4f)
        assertNotEquals(o1, combined.backdropOffsetIn(null))

        parent.offset = null
        assertNull(combined.backdropOffsetIn(null))
    }

    @Test
    fun combinedBackdrop_implementsStructuralEquality() {
        val parent = FakeBackdrop(backdropGeometryVersion = 1, offset = Offset.Zero)
        val scroll = FakeBackdrop(backdropGeometryVersion = 2, offset = Offset.Zero)

        val a = combineBackdrops(parent, scroll)
        val b = combineBackdrops(parent, scroll)

        assertEquals(a, b)
        assertEquals(a.hashCode(), b.hashCode())
    }
}
