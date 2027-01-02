package app.roll.gallery.ui.components

import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.Snapshot

/**
 * Keeps a grid that's at its top there when something is added above its first item, as when
 * People is ready a moment after Collections opens. A grid otherwise keeps its first item in
 * place, and whatever was added is out of sight above it. [top] is what shows there: a change in
 * it is what may have added something. Call it before the grid that [state] belongs to.
 */
@Composable
fun StayAtTop(state: LazyGridState, vararg top: Any?) {
    remember(state, *top) {
        // Only looked at, or every scroll would run the whole screen again.
        Snapshot.withoutReadObservation {
            if (state.firstVisibleItemIndex == 0 && state.firstVisibleItemScrollOffset == 0) state.requestScrollToItem(0)
        }
    }
}
