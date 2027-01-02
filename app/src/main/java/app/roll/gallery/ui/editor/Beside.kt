package app.roll.gallery.ui.editor

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp

/**
 * Whether the editors put their controls beside the picture rather than under it: on a phone held
 * sideways, where under it they'd leave the picture no height to speak of.
 */
@Composable
internal fun controlsBeside(): Boolean = LocalConfiguration.current.let { it.screenWidthDp > it.screenHeightDp && it.screenHeightDp < 600 }

/** How wide the controls are when they're beside the picture. */
internal val CONTROLS_WIDTH = 380.dp
