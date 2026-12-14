package com.example.ui.components

import com.example.ui.wenku.EditorialCover
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.library.GenericCoverLoader
import com.example.library.ZLibraryCoverLoader

/** Statistics share the library's image cache, cookies and source-specific Referer. */
@Composable
internal fun ReadingRecordCover(
    cover: Any, sourceId: String?, headers: Map<String, String>,
    contentDescription: String?, modifier: Modifier,
    fallbackAuthor: String = "", fallbackTag: String = "BOOK",
) {
    val context = LocalContext.current
    val request = remember(context, cover, headers) {
        ImageRequest.Builder(context).data(cover).apply {
            headers.forEach { (name, value) -> addHeader(name, value) }
        }.build()
    }
    var failed by remember(request) { mutableStateOf(false) }
    if (failed) {
        Box(modifier) { EditorialCover(contentDescription.orEmpty(), fallbackAuthor, fallbackTag) }
        return
    }
    AsyncImage(model = request,
        onError = { failed = true },
        imageLoader = if (sourceId == "zlibrary") ZLibraryCoverLoader.get(context) else GenericCoverLoader.get(context),
        contentDescription = contentDescription, contentScale = ContentScale.Crop, modifier = modifier)
}
