package com.lensdefine.reader.hud

sealed interface ReaderHudState {
    data object Disconnected : ReaderHudState
    data object Ready : ReaderHudState
    data object Capturing : ReaderHudState
    data object Processing : ReaderHudState
    data class Definition(
        val word: String,
        val partOfSpeech: String,
        val summary: String,
    ) : ReaderHudState

    data object ListeningVoiceFix : ReaderHudState
    data class Error(val message: String) : ReaderHudState
}

data class HudActions(
    val onDefine: () -> Unit,
    val onDone: () -> Unit,
    val onVoiceFix: () -> Unit,
    val onRetry: () -> Unit,
)
