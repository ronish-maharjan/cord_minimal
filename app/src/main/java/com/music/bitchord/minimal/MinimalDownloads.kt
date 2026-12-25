package com.music.bitchord.minimal

import android.net.Uri
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

object MinimalDownloads {
    sealed interface State {
        data class Downloading(val progress: Float?) : State
        data class Done(val uri: Uri) : State
        data class Failed(val message: String) : State
    }

    val states = MutableStateFlow<Map<String, State>>(emptyMap())

    fun update(videoId: String, state: State) {
        states.update { it + (videoId to state) }
    }

    fun clear(videoId: String) {
        states.update { it - videoId }
    }
}
