package app.mewseum

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import app.mewseum.core.design.daylight
import app.mewseum.core.design.twilight
import org.junit.Assert.assertTrue
import org.junit.Test

class DesignTest {
    @Test
    fun textColorsReachAaOnAllReadingSurfaces() {
        for (palette in listOf(daylight, twilight)) {
            val labels = listOf(palette.label, palette.secondaryLabel, palette.tertiaryLabel,
                palette.tint, palette.destructive)
            val surfaces = listOf(palette.systemBackground, palette.secondarySystemBackground, palette.groupedBackground)
            for (label in labels) for (surface in surfaces) {
                assertTrue("$label on $surface", contrast(label, surface) >= 4.5f)
            }
        }
    }

    private fun contrast(a: Color, b: Color): Float =
        (maxOf(a.luminance(), b.luminance()) + .05f) / (minOf(a.luminance(), b.luminance()) + .05f)
}
