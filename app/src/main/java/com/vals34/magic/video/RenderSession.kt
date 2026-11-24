package com.vals34.magic.video

import com.vals34.magic.overlay.Slot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/**
 * État partagé du pré-rendu (service de premier plan + WorkManager + UI).
 */
object RenderSession {
    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()

    @Volatile
    var lastOutput: File? = null
        private set

    fun update(next: State) {
        _state.value = next
        if (next is State.Success) lastOutput = next.output
    }

    sealed class State {
        data object Idle : State()
        data class Running(val progress: Float) : State()
        data class Success(val output: File) : State()
        data class Failed(val message: String) : State()
    }

    data class Request(
        val source: File,
        val output: File,
        val slots: List<Slot>,
    )
}
