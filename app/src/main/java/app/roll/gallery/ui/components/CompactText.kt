package app.roll.gallery.ui.components

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density

/** How much the phone's text size setting can enlarge text that has no room to grow. */
private const val MOST_ENLARGED = 1.3f

/**
 * A one-word label in a place of fixed width, such as a bottom tab or one of the editor's sets of
 * tools. It grows with the phone's text size only so far, because past that a single word breaks in
 * two ("Adjus-t"). Each stands by an icon or among a few others, and screen readers read it as ever.
 */
@Composable
fun CompactText(text: String) {
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, density.fontScale.coerceAtMost(MOST_ENLARGED))) {
        Text(text, maxLines = 1, softWrap = false)
    }
}
