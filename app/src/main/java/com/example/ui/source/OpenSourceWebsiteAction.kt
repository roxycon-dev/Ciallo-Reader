package com.example.ui.source

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import com.example.i18n.tr
import com.example.source.SourceWebsiteAction
import com.example.source.impl.AliceSwOfficialMetadata
import com.example.source.impl.isOfficialIxdzsSearch
import com.example.source.zlibrary.isSelectedZLibrarySearch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** The official page remains in the user's normal browser, outside the source transport. */
internal fun openSourceWebsiteAction(context: Context, action: SourceWebsiteAction) {
    val uri = Uri.parse(action.officialHttpsUrl)
    val mangaDex = uri.scheme == "https" && uri.host == "mangadex.org" && (uri.port == -1 || uri.port == 443) &&
        uri.userInfo.isNullOrEmpty()
    val search = action.officialHttpsUrl.toHttpUrlOrNull()
    if (!mangaDex && !AliceSwOfficialMetadata.isBrowserDestination(action.officialHttpsUrl) &&
        (search == null || (!isOfficialIxdzsSearch(search) && !isSelectedZLibrarySearch(context, search)))) return
    runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, uri).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        })
    }.onFailure {
        Toast.makeText(context, tr("无法打开浏览器"), Toast.LENGTH_SHORT).show()
    }
}
