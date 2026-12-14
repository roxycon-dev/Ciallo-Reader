package com.example.ui.reader

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import com.example.data.TtsManager

/** Only the user's explicit mini-player navigation sets this one-shot flag.
 * Store no book title, speech content, or paragraph in the navigation state. */
internal const val JUMP_TO_LISTENING = "jumpToActiveListening"
internal val LocalListeningJump = staticCompositionLocalOf<SavedStateHandle?> { null }

internal fun listeningJumpIndex(chapter: String, keys: List<String>?, count: Int): Int? {
    val index = if (keys != null) keys.indexOf(chapter) else chapter.toIntOrNull()
    return index?.takeIf { it in 0 until count }
}

private data class ListeningSpot(val chapterKey: String, val index: Int, val paragraph: Int)

/**
 * Wait for actual pagination/restoration. A paused reader and one with auto-follow
 * off must still land on the heard paragraph after an explicit tap. The next
 * ordinary book open keeps following the user's saved reading position.
 */
@Composable
internal fun PendingListeningJump(
    manager: TtsManager,
    bookKey: String,
    chapterKeys: List<String>?,
    chapterCount: Int,
    currentChapter: Int,
    ready: Boolean,
    onChapter: suspend (Int) -> Unit,
    onParagraph: suspend (Int) -> Unit,
) {
    val handle = LocalListeningJump.current ?: return
    var pending by remember(handle, bookKey) { mutableStateOf<ListeningSpot?>(null) }
    if (pending == null && handle.get<Boolean>(JUMP_TO_LISTENING) != true) return
    LaunchedEffect(handle, bookKey, chapterKeys, chapterCount, currentChapter, ready) {
        val state = manager.state.value
        val chapter = state.chapter?.takeIf { it.bookKey == bookKey }
        val target = pending ?: run {
            if (chapterCount <= 0) return@LaunchedEffect
            // Remove BEFORE dispatch. A failed/slow B must never pull a user who
            // returned to A or picked C back to B. Only this in-memory spot survives.
            if (handle.remove<Boolean>(JUMP_TO_LISTENING) != true) return@LaunchedEffect
            val key = chapter?.chapterKey ?: return@LaunchedEffect
            val index = listeningJumpIndex(key, chapterKeys, chapterCount) ?: return@LaunchedEffect
            val spot = ListeningSpot(key, index, state.paragraph)
            pending = spot
            if (currentChapter != index) {
                onChapter(index)
                return@LaunchedEffect
            }
            spot
        }
        if (target.index != currentChapter || chapter?.chapterKey != target.chapterKey ||
            listeningJumpIndex(target.chapterKey, chapterKeys, chapterCount) != target.index) {
            pending = null
            return@LaunchedEffect
        }
        if (ready) {
            try {
                onParagraph(target.paragraph)
            } finally {
                pending = null
            }
        }
    }
}
