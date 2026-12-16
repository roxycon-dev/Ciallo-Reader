package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.data.Book
import com.example.data.CategoryEntity
import com.example.data.favorite.FavoriteItem
import com.example.source.SearchBook
import com.example.ui.wenku.wenkuColors
import kotlinx.coroutines.flow.StateFlow

/** Observe only access flags and category identities above the retained pane lifecycles.
 * A CREATED tab must not expose its last unlocked frame when dragged back into view. */
internal data class DockPrivacy(
    val enabled: Boolean,
    val names: Set<String>,
    val unlocked: Set<Int>,
    val favoritesProtected: Boolean,
    val favoritesUnlocked: Boolean,
    val shield: Boolean,
)

@Composable
internal fun rememberDockPrivacy(
    categories: List<CategoryEntity>,
    mode: StateFlow<Boolean>,
    protectedNames: StateFlow<Set<String>>,
    unlockedIds: StateFlow<Set<Int>>,
    favoritesProtection: StateFlow<Boolean>,
    favoritesAccess: StateFlow<Boolean>,
): DockPrivacy {
    val enabled by mode.collectAsState()
    val protected by protectedNames.collectAsState()
    val unlocked by unlockedIds.collectAsState()
    val favoritesProtected by favoritesProtection.collectAsState()
    val favoritesUnlocked by favoritesAccess.collectAsState()
    return remember(categories, enabled, protected, unlocked, favoritesProtected, favoritesUnlocked) {
        // Two Room collectors can deliver the same edit a frame apart. Fail closed
        // until both agree about removal, including during initial category loading.
        val names = protected + categories.filter { it.isProtected }.map { it.name }
        val accessible = categories.filter { it.id in unlocked }.mapTo(mutableSetOf()) { it.name }
        val locked = enabled && (categories.isEmpty() || names.any { it !in accessible } ||
            (favoritesProtected && !favoritesUnlocked))
        DockPrivacy(enabled, names, unlocked, favoritesProtected, favoritesUnlocked, locked)
    }
}

/** View-only projection: no writes to Book, Favorite, search, or image caches.
 * A preview may reuse local thumbnails but must never start a remote request. */
internal enum class DockCovers {
    LocalOnly, Normal;

    private fun allowed(value: String?): Boolean =
        this == Normal || value.isNullOrBlank() ||
            (value.startsWith("/") && !value.startsWith("//")) ||
            value.startsWith("file://") || value.startsWith("content://") ||
            value.startsWith("android.resource://")

    fun search(book: SearchBook): SearchBook =
        if (allowed(book.cover)) book else book.copy(cover = null)

    fun shelf(books: List<Book>): List<Book> =
        if (this == Normal || books.all { allowed(it.coverUri) && allowed(it.customCoverUri) }) books
        else books.map { book ->
            if (allowed(book.coverUri) && allowed(book.customCoverUri)) book
            else book.copy(
                coverUri = book.coverUri?.takeIf(::allowed),
                customCoverUri = book.customCoverUri?.takeIf(::allowed),
            )
        }

    fun favorites(items: List<FavoriteItem>): List<FavoriteItem> =
        if (this == Normal) items else items.map { item ->
            val entry = item.favorite
            if (allowed(entry.coverUrl) && allowed(entry.localThumbPath) && allowed(entry.customCoverPath)) item
            else item.copy(favorite = entry.copy(
                coverUrl = entry.coverUrl?.takeIf(::allowed),
                localThumbPath = entry.localThumbPath?.takeIf(::allowed),
                customCoverPath = entry.customCoverPath?.takeIf(::allowed),
            ))
        }

    fun records(covers: Map<Int, String>): Map<Int, String> =
        if (this == Normal) covers else covers.filterValues(::allowed)
}

internal val LocalDockCovers = compositionLocalOf { DockCovers.Normal }

/** Do not retain a private subtree under an opaque overlay: it could still expose a
 * popup, focus target, cache or accessibility node. The parent owns saveable state. */
@Composable
internal fun DockPaneGuard(
    selected: Boolean,
    privacy: DockPrivacy,
    label: String,
    content: @Composable () -> Unit,
) {
    if (selected || !privacy.shield) {
        // Hold back only new network work on a cold mount. Reversing a gesture
        // over a visited page must not replace decoded artwork by a placeholder.
        // Eviction on re-lock resets this flag along with the entire subtree.
        val visited = remember { mutableStateOf(selected) }
        if (selected && !visited.value) SideEffect { visited.value = true }
        val covers = if (selected || visited.value) DockCovers.Normal else DockCovers.LocalOnly
        CompositionLocalProvider(LocalDockCovers provides covers, content = content)
    } else {
        val colors = wenkuColors()
        Column(
            Modifier.fillMaxSize().background(colors.panel),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
        ) {
            Icon(Icons.Outlined.Lock, contentDescription = null, tint = colors.inkSecondary)
            Text(label, color = colors.ink)
        }
    }
}
