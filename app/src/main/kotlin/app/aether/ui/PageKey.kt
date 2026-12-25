package app.aether.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * A page's own key in the top corner opposite the way back, drawn with it above everything on the page (so it is
 * glass over the page like the back key, never under the page's blur). Shown only while its page is on top.
 */
object PageKey {
    var owner by mutableStateOf<Long?>(null)
    var content by mutableStateOf<(@Composable () -> Unit)?>(null)
}
