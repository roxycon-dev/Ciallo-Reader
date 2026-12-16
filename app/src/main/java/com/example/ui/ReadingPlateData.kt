package com.example.ui

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.core.content.FileProvider
import com.example.data.Book
import com.example.data.CategoryEntity
import com.example.data.ReadingRecord
import com.example.ui.components.dateStrOf
import com.example.MainViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import java.io.File
import java.util.Calendar

/** No account, source, book identifier, title, path or browsing history in the default artwork. */
internal data class ReadingPlate(
    val period: Int,
    val firstDay: String,
    val lastDay: String,
    val mondayOffset: Int,
    val daily: List<Long>,
    val streak: Int,
    val english: Boolean,
) {
    val seconds = daily.sum()
    val daysRead = daily.count { it > 0 }
    val dailyAverage = seconds / daily.size.coerceAtLeast(1)
    val dates = firstDay.replace('-', '.') + "  /  " + lastDay.replace('-', '.')
    val duration = durationOf(seconds)
    val summary = if (english) {
        val days = if (daysRead == 1) "1 reading day" else "$daysRead reading days"
        "$days   ·   ${durationOf(dailyAverage)} daily   ·   $streak-day streak"
    } else {
        "阅读 $daysRead 天   ·   日均 ${durationOf(dailyAverage)}   ·   连续 $streak 天"
    }

    private fun durationOf(seconds: Long): String {
        val hours = seconds / 3600
        val minutes = seconds / 60 % 60
        return when {
            hours > 0 -> if (english) "${hours}h ${minutes}m" else "${hours}小时${minutes}分钟"
            minutes > 0 -> if (english) "$minutes min" else "${minutes}分钟"
            else -> if (english) "${seconds}s" else "${seconds}秒"
        }
    }
}

internal fun readingPlate(
    period: Int, totals: Map<String, Long>, from: Calendar, to: Calendar, streak: Int, english: Boolean,
): ReadingPlate {
    val first = dateStrOf(from)
    val last = dateStrOf(to)
    val cursor = from.clone() as Calendar
    val daily = buildList {
        // Local calendar days, not 86,400,000 ms: DST must not skip a day or duplicate one.
        while (size < 366) {
            val key = dateStrOf(cursor)
            if (key > last) break
            add((totals[key] ?: 0L).coerceAtLeast(0L))
            cursor.add(Calendar.DAY_OF_YEAR, 1)
        }
    }
    return ReadingPlate(
        period, first, last, (from.get(Calendar.DAY_OF_WEEK) + 5) % 7,
        daily, streak.coerceAtLeast(0), english,
    )
}

internal data class PlateCover(val bookId: Int, val title: String, val path: String?)

internal fun publicPlateCategories(categories: List<CategoryEntity>): Set<String> {
    val ids = categories.groupingBy { it.id }.eachCount()
    return categories.groupBy { it.name }.filterValues { group ->
        group.singleOrNull()?.let {
            it.id > 0 && ids[it.id] == 1 && !it.isProtected && it.name.isNotBlank()
        } == true
    }.keys
}

/**
 * Cold by design. Opening the preview, resuming it and handing off a PNG re-read
 * the database, never a lifecycle-paused UI snapshot. Keep the UI list only as
 * a second veto (e.g. an item pending deletion). A PIN unlock never opts a cover in.
 */
internal fun livePlateEligibility(model: MainViewModel, shown: List<Book>): Flow<Set<Int>> =
    combine(
        model.repository.allBooks, model.repository.allCategories,
        model.incognitoBrowsingEnabled, model.allBooks,
    ) { books, categories, incognito, visible ->
        if (incognito || categories.isEmpty()) return@combine emptySet<Int>()
        val groups = publicPlateCategories(categories)
        val prior = shown.groupBy { it.id }
        val kept = visible.mapTo(hashSetOf()) { it.id }
        val counts = books.groupingBy { it.id }.eachCount()
        buildSet {
            for (book in books) {
                val old = prior[book.id]?.singleOrNull() ?: continue
                if (book.id !in kept || counts[book.id] != 1 || book.category !in groups) continue
                if (old.category != book.category || old.title != book.title) continue
                if (old.effectiveCoverUri != null && old.effectiveCoverUri != book.effectiveCoverUri) continue
                add(book.id)
            }
        }
    }.distinctUntilChanged().catch { emit(emptySet()) }.flowOn(Dispatchers.Default)

/** Never guess by title, fall back to history, query a source or use an unlocked
 * protected category. A missing/ambiguous book or category is not a candidate. */
internal fun plateCoverChoices(
    plate: ReadingPlate, records: List<ReadingRecord>, books: List<Book>,
    categories: List<CategoryEntity>, incognito: Boolean,
): List<PlateCover> {
    if (incognito || categories.isEmpty() || books.isEmpty()) return emptyList()
    val allowed = publicPlateCategories(categories)
    val byId = books.groupBy { it.id }
    val seconds = mutableMapOf<Int, Long>()
    for (record in records) {
        if (record.durationSeconds <= 0L || record.dateStr !in plate.firstDay..plate.lastDay) continue
        val id = record.bookId?.takeIf { it > 0 } ?: continue
        val book = byId[id]?.singleOrNull() ?: continue
        if (book.category !in allowed || book.title.isBlank() || record.bookTitle != book.title) continue
        seconds[id] = (seconds[id] ?: 0L) + record.durationSeconds
    }
    return seconds.entries.sortedByDescending { it.value }.take(5).map { (id, _) ->
        val book = byId.getValue(id).single()
        PlateCover(id, book.title, book.effectiveCoverUri)
    }
}

/** Sharing is opt-in and scoped to a single, private, randomly named PNG. The
 * caller owns this lease until dismissal, revocation or expiration. No global grant. */
internal class ReadingPlateLease private constructor(
    private val app: Context, private val file: File, val uri: Uri,
) {
    fun chooser(title: String): Intent {
        val image = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newRawUri("Ciallo", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(image, title)
    }

    fun close() {
        try {
            app.revokeUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: SecurityException) {
            // Some ROMs already revoked the activity grant.
        } finally {
            file.delete()
        }
    }

    companion object {
        const val MAX_AGE_MS = 24 * 60 * 60 * 1000L

        fun imageUri(app: Context, file: File): Uri =
            FileProvider.getUriForFile(app, app.packageName + ".fileprovider", file)

        fun write(
            context: Context, bitmap: Bitmap,
            uriForFile: (Context, File) -> Uri = ::imageUri,
        ): ReadingPlateLease = stage(context, bitmap, uriForFile) {}

        fun stage(
            context: Context, bitmap: Bitmap,
            uriForFile: (Context, File) -> Uri,
            onStaged: (File) -> Unit,
        ): ReadingPlateLease {
            val app = context.applicationContext
            // BookShareHelper also sweeps this directory at next startup after process death.
            val dir = File(app.cacheDir, "share_temp")
            check(dir.isDirectory || dir.mkdirs())
            val file = File.createTempFile("Ciallo-plate-", ".png", dir)
            try {
                file.outputStream().buffered().use { output ->
                    onStaged(file)
                    check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
                }
                val uri = uriForFile(app, file)
                check(uri.scheme == "content" && uri.authority == app.packageName + ".fileprovider")
                return ReadingPlateLease(app, file, uri)
            } catch (failure: Throwable) {
                file.delete()
                throw failure
            }
        }
    }
}
