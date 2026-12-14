package com.example.god

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.MainViewModel
import com.example.data.PublicationIndex
import com.example.data.favorite.ComicKey
import com.example.data.favorite.FavoriteEntity

/** Split exactly once. A work ID may itself contain the delimiter. */
internal fun rankingOnlineKey(raw: String): ComicKey? {
    val split = raw.indexOf("::")
    if (split < 1) return null
    return ComicKey(raw.substring(0, split), raw.substring(split + 2)).takeIf { it.valid }
}

internal data class GodRankingAccess(
    val privacy: Boolean,
    val index: PublicationIndex?,
    val unlocked: Set<Int>,
    val favoritesLocked: Boolean,
) {
    val ready get() = !privacy || index != null

    fun permits(moment: GodMomentEntity): Boolean {
        // Preserve existing public archives (including previously deleted works)
        // only when the user has disabled the protection feature.
        if (!privacy) return true
        val loaded = index ?: return false
        val raw = moment.bookId
        val online = rankingOnlineKey(raw)
        if (online != null) return loaded.allowsOnline(online.raw, unlocked, favoritesLocked)
        val local = raw.removePrefix("local_")
        val id = local.toIntOrNull()?.takeIf { it > 0 && it.toString() == local } ?: return false
        val comic = when (moment.contentType) {
            GodContentType.COMIC.code -> true
            GodContentType.NOVEL.code -> false
            else -> return false
        }
        return loaded.allowsLocal(id, comic, unlocked, favoritesLocked)
    }

    fun visible(moments: List<GodMomentEntity>): List<GodMomentEntity> = when {
        !privacy -> moments
        !ready -> emptyList()
        else -> moments.filter(::permits)
    }
}

@Composable
private fun rememberRankingAccess(model: MainViewModel, editing: Boolean = false): GodRankingAccess {
    val privacy by model.privacyModeEnabled.collectAsState()
    if (!privacy) return GodRankingAccess(false, null, emptySet(), false)
    val unlocked by model.unlockedCategoryIds.collectAsState()
    val protected by model.favoritesProtected.collectAsState()
    val verified by model.favoritesUnlocked.collectAsState()
    // Keep an active edit intact if an album picker temporarily covers its window.
    val source = model.publicationIndex
    val loaded = if (editing) source.collectAsState().value else source.collectAsStateWithLifecycle().value
    return GodRankingAccess(true, loaded?.takeIf { it === source.value }, unlocked, protected && !verified)
}

@Composable
internal fun visibleGodMoments(model: MainViewModel): List<GodMomentEntity> {
    val moments by model.godMoments.collectAsStateWithLifecycle()
    val access = rememberRankingAccess(model)
    return remember(moments, access) { access.visible(moments) }
}

/** Repeat the check synchronously on a delayed click, not just at composition. */
internal fun canUseGodMoment(model: MainViewModel, moment: GodMomentEntity): Boolean {
    if (!model.privacyModeEnabled.value) return true
    return GodRankingAccess(true, model.publicationIndex.value, model.unlockedCategoryIds.value,
        model.favoritesProtected.value && !model.favoritesUnlocked.value).permits(moment)
}

internal fun rankingFavorite(model: MainViewModel, key: ComicKey): FavoriteEntity? {
    if (model.privacyModeEnabled.value && model.favoritesProtected.value && !model.favoritesUnlocked.value)
        return null
    return model.favorites.value.singleOrNull { it.sourceId == key.sourceId && it.comicId == key.comicId }
}

/** A restored navigation entry cannot bypass the ranking check. Never mount a
 * pre-filled editor during loading or keep its sheet alive after a re-lock. */
@Composable
internal fun RankingEditor(model: MainViewModel, id: Long?, dismiss: () -> Unit) {
    val access = rememberRankingAccess(model, editing = true)
    if (!access.ready) return
    val all: List<GodMomentEntity>? by remember(model) { model.godRepository.observeAll() }
        .collectAsState(initial = null)
    val item = (all ?: return).singleOrNull { it.id == id && access.permits(it) }
    val close by rememberUpdatedState(dismiss)
    if (item == null) {
        LaunchedEffect(id) { close() }
        return
    }
    key(item.id, item.bookId, item.chapterId) {
        val binding = rememberGodEditBinding()
        var started by remember { mutableStateOf(false) }
        LaunchedEffect(binding) {
            if (canUseGodMoment(model, item)) {
                binding.openEdit(item)
                started = true
            } else close()
        }
        LaunchedEffect(binding.request) {
            if (started && binding.request == null) close()
        }
        BackHandler { binding.request = null }
        GodMomentEditHost(binding = binding, onSaved = {})
    }
}
