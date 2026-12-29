package com.example.ui.reader

import androidx.compose.runtime.*
import com.example.R
import com.example.data.SpeechSource
import com.example.i18n.readerStringResource
import com.example.i18n.tr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Keep search, results and retry state local to one manager and speech provider.
 * The visible choice remains usable (including auto) even when discovery fails. */
@Composable
internal fun VoiceSourceDialog(
    owner: Any,
    provider: SpeechSource,
    selectedId: String,
    edgeDefaults: List<VoiceRow>,
    load: suspend (SpeechSource) -> List<VoiceRow>,
    onPick: (SpeechSource, String) -> Unit,
    onDismiss: () -> Unit,
    recent: List<String> = emptyList(),
    onPreview: ((SpeechSource, String) -> kotlinx.coroutines.Job)? = null,
    previewAudible: kotlinx.coroutines.flow.StateFlow<Boolean>? = null,
) = key(owner, provider) {
    val edge = provider == SpeechSource.Edge
    var attempt by remember { mutableIntStateOf(0) }
    var result by remember { mutableStateOf<List<VoiceRow>?>(null) }
    val loader by rememberUpdatedState(load)
    LaunchedEffect(attempt) {
        result = null
        val rows = try {
            loader(provider)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            emptyList()
        }
        currentCoroutineContext().ensureActive()
        result = rows
    }
    val rows = remember(result, edgeDefaults, recent) {
        val fallback = if (edge) edgeDefaults else emptyList()
        (fallback + result.orEmpty()).distinctBy { it.id }.sortedBy { row ->
            recent.indexOf(row.id).takeIf { it >= 0 } ?: Int.MAX_VALUE
        }
    }
    VoicePickerDialog(
        title = tr("选择音色"),
        rows = rows,
        selectedId = selectedId,
        loading = result == null,
        error = if (result?.isEmpty() != true) null else if (edge) tr("在线音色列表加载失败")
            else readerStringResource(R.string.voice_system_failure),
        onRetry = { attempt++ },
        retryLabel = if (edge) tr("重试在线音色") else readerStringResource(R.string.voice_system_retry),
        autoLabel = tr("自动匹配"),
        onPick = { onPick(provider, it) },
        onDismiss = onDismiss,
        recent = recent,
        previewAudible = previewAudible,
        onPreview = onPreview?.let { preview -> { id -> preview(provider, id) } },
    )
}
