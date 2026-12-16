package com.example.ui.cover

import android.widget.Toast
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.MainViewModel
import com.example.data.Book
import com.example.data.CategoryEntity
import com.example.data.CoverInfo
import com.example.data.CoverTarget
import com.example.data.CoverUndo
import com.example.data.DEFAULT_CATEGORY
import com.example.data.favorite.FavoriteEntity
import com.example.i18n.tr
import com.example.source.SourceManager
import com.example.ui.components.AppToast
import com.example.ui.components.AppToastSnackbar
import com.example.ui.components.LocalCatalogFlights
import com.example.ui.components.clearCoverFlights
import com.example.ui.components.showAppSnackbar
import com.example.ui.theme.LocalAppBottomInset
import com.example.ui.wenku.WenkuActionSheet
import com.example.ui.wenku.WenkuSymbol
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Open only from an explicit action. A detached preview must not resolve private app state. */
internal interface BookCoverEditor {
    fun canOpen(target: CoverTarget): Boolean = false
    fun canOpenOnline(sourceId: String, comicId: String): Boolean = false
    fun open(target: CoverTarget, source: CoverSource? = null) = Unit
    fun openFromShelf(target: CoverTarget, initialSpine: Boolean) = open(target)
    fun openOnline(sourceId: String, comicId: String, source: CoverSource) = Unit
}

internal val LocalBookCoverEditor = staticCompositionLocalOf<BookCoverEditor> { object : BookCoverEditor {} }

private class EditRequest(
    val target: CoverTarget?,
    val artwork: CoverSource?,
    val sourceId: String = "",
    val comicId: String = "",
    val initialSpine: Boolean = false,
)

internal data class EditorGrants(
    val enabled: Boolean, val groups: List<CategoryEntity>,
    val protected: Set<String>, val unlocked: Set<Int>, val favoritesLocked: Boolean,
) {
    fun canRead(book: Book): Boolean {
        if (!enabled) return true
        val name = when (book.category) {
            "", "全部", "未分类" -> if (groups.none { it.name == book.category }) DEFAULT_CATEGORY else book.category
            else -> book.category
        }
        val row = groups.singleOrNull { it.name == name } ?: return false
        return row.id > 0 && (row.id in unlocked || (!row.isProtected && name !in protected))
    }
}

/** A separate stable handle keeps unrelated reading progress out of NavHost recomposition. */
private class LiveEditor(
    val grants: State<EditorGrants>,
    val books: State<List<Book>>,
    val favorites: State<List<FavoriteEntity>>,
) : BookCoverEditor {
    var request by mutableStateOf<EditRequest?>(null)
    private val byId by derivedStateOf { books.value.associateBy { it.id } }

    override fun canOpen(target: CoverTarget): Boolean = when (target) {
        is CoverTarget.Shelf -> {
            val expected = target.book
            val live = byId[expected.id]
            live != null && live.sameRecord(expected) && grants.value.canRead(live)
        }
        is CoverTarget.Favorite -> !grants.value.favoritesLocked && favorites.value.any { live ->
            val expected = target.favorite
            live.sourceId == expected.sourceId && live.comicId == expected.comicId &&
                live.favoritedAt == expected.favoritedAt && live.categoryName == expected.categoryName
        }
    }

    fun canReadChapters(chapters: List<Book>): Boolean {
        if (chapters.isEmpty()) return true
        val current = byId
        return chapters.all { book ->
            val live = current[book.id]
            live != null && live.sameRecord(book) && grants.value.canRead(live)
        }
    }

    private fun Book.sameRecord(other: Book) = filePath == other.filePath && addedTime == other.addedTime &&
        category == other.category && contentType == other.contentType &&
        sourceId == other.sourceId && comicId == other.comicId

    override fun canOpenOnline(sourceId: String, comicId: String): Boolean {
        if (sourceId.isBlank() || comicId.isBlank()) return false
        return (!grants.value.favoritesLocked &&
            favorites.value.any { it.sourceId == sourceId && it.comicId == comicId }) ||
            books.value.any { it.isComic && it.sourceId == sourceId && it.comicId == comicId && grants.value.canRead(it) }
    }

    override fun open(target: CoverTarget, source: CoverSource?) {
        if (request == null && canOpen(target)) request = EditRequest(target, source)
    }

    override fun openFromShelf(target: CoverTarget, initialSpine: Boolean) {
        if (request == null && canOpen(target)) request = EditRequest(target, null, initialSpine = initialSpine)
    }

    override fun openOnline(sourceId: String, comicId: String, source: CoverSource) {
        if (request == null && canOpenOnline(sourceId, comicId)) request = EditRequest(null, source, sourceId, comicId)
    }
}

@Composable
internal fun BookCoverHost(
    model: MainViewModel,
    sources: SourceManager,
    content: @Composable () -> Unit,
) {
    val books = model.allBooks.collectAsStateWithLifecycle()
    val favorites = model.favorites.collectAsStateWithLifecycle()
    val groups = model.allCategories.collectAsState()
    val protected = model.protectedCategoryNames.collectAsState()
    val unlocked = model.unlockedCategoryIds.collectAsState()
    val privacy = model.privacyModeEnabled.collectAsState()
    val favLock = model.favoritesProtected.collectAsState()
    val favOpen = model.favoritesUnlocked.collectAsState()
    val editor = remember(model) {
        LiveEditor(derivedStateOf {
            EditorGrants(privacy.value, groups.value, protected.value, unlocked.value,
                privacy.value && favLock.value && !favOpen.value)
        }, books, favorites)
    }
    CompositionLocalProvider(LocalBookCoverEditor provides editor) {
        content()
        CoverDialogs(editor, model, sources)
    }
}

@Composable
private fun CoverDialogs(editor: LiveEditor, model: MainViewModel, sources: SourceManager) {
    val host = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val flights = LocalCatalogFlights.current
    fun notice(text: String) = AppToast.makeText(context, text, Toast.LENGTH_SHORT).show()
    fun offerUndo(token: CoverUndo) {
        scope.launch {
            host.currentSnackbarData?.dismiss()
            val action = withTimeoutOrNull(4_000L) {
                host.showAppSnackbar(tr("已恢复默认封面"), actionLabel = tr("撤销"), duration = SnackbarDuration.Indefinite)
            }
            if (action == SnackbarResult.ActionPerformed) {
                val restored = try {
                    model.customCovers.undo(token)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) { false }
                if (restored) clearCoverFlights(flights) else notice(tr("封面已变更，无法撤销"))
            }
        }
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        SnackbarHost(host, Modifier.padding(bottom = LocalAppBottomInset.current)) { data ->
            AppToastSnackbar(
                data.visuals.message, data.visuals.actionLabel,
                onActionClick = { data.performAction() }, onDismissClick = { data.dismiss() },
            )
        }
    }

    val request = editor.request ?: return
    key(request) {
        EditRequestDialog(editor, model, sources, request, ::notice, ::offerUndo)
    }
}

@Composable
private fun EditRequestDialog(
    editor: LiveEditor,
    model: MainViewModel,
    sources: SourceManager,
    request: EditRequest,
    notice: (String) -> Unit,
    onUndo: (CoverUndo) -> Unit,
) {
    val flights = LocalCatalogFlights.current
    val dismiss = { if (editor.request === request) editor.request = null }
    // Never re-use a previously unlocked target, artwork or gallery result after a lock.
    val access = remember { editor.grants.value }
    if (access != editor.grants.value) {
        SideEffect { dismiss() }
        return
    }
    var selected by remember { mutableStateOf(request.target) }
    var candidates by remember { mutableStateOf<List<CoverTarget>>(emptyList()) }
    var info by remember { mutableStateOf<CoverInfo?>(null) }
    val target = selected
    LaunchedEffect(target) {
        try {
            if (target == null) {
                val live = model.customCovers.resolveOnline(request.sourceId, request.comicId).filter(editor::canOpen)
                when (live.size) {
                    0 -> dismiss()
                    1 -> selected = live.single()
                    else -> candidates = live
                }
            } else {
                info = model.customCovers.inspect(target)
                if (info == null) dismiss()
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            notice(tr("无法打开封面，请重试"))
            dismiss()
        }
    }
    if (target == null && candidates.isNotEmpty()) {
        val visible = candidates.filter(editor::canOpen)
        if (visible.isEmpty()) {
            SideEffect { dismiss() }
        } else {
            WenkuActionSheet(tr("选择封面应用位置"), onDismiss = dismiss) {
                visible.forEach { item ->
                    val text = when (item) {
                        is CoverTarget.Favorite -> tr("我喜欢的")
                        is CoverTarget.Shelf -> tr("我的书架") + " · " + item.book.category
                    }
                    val symbol = if (item is CoverTarget.Favorite) WenkuSymbol.FavoriteHeart else WenkuSymbol.Book
                    CoverPillButton(text, symbol) {
                        if (selected == null && editor.canOpen(item)) selected = item
                    }
                }
            }
        }
    }
    val current = info ?: return
    if (!editor.canOpen(current.target) || !editor.canReadChapters(current.chapters)) {
        SideEffect { dismiss() }
        return
    }
    BookCoverSheet(
        info = current, sources = sources, initialSource = request.artwork,
        initialSpine = request.initialSpine, onDismiss = dismiss,
        onSave = { jpeg, sourceBook ->
            check(editor.request === request && access == editor.grants.value && editor.canOpen(current.target))
            check(sourceBook == null || editor.canReadChapters(listOf(sourceBook)))
            model.customCovers.save(current.target, jpeg, sourceBook = sourceBook)
            clearCoverFlights(flights)
            dismiss()
            notice(tr("封面已更新"))
        },
        onReset = {
            check(editor.request === request && access == editor.grants.value && editor.canOpen(current.target))
            val token = model.customCovers.reset(current.target)
            clearCoverFlights(flights)
            dismiss()
            onUndo(token)
        },
    )
}
