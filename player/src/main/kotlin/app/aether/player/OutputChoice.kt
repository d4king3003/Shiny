package app.aether.player

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * «Dónde suena»: the output the listener picked for the music (an AudioDeviceInfo id), or null for whatever the phone
 * itself chooses. Kept for this run only: once that output goes (the headphones unplugged), it's back to the phone's.
 */
object OutputChoice {
    private val _chosen = MutableStateFlow<Int?>(null)
    val chosen: StateFlow<Int?> = _chosen.asStateFlow()

    fun choose(id: Int?) { _chosen.value = id }
}
