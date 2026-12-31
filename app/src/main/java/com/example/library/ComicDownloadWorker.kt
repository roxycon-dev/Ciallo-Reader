package com.example.library

import com.example.i18n.tr

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import androidx.core.app.NotificationCompat
import androidx.work.*
import com.example.data.AppDatabase
import com.example.download.DownloadWorker
import com.example.source.SourceResult
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

class ComicDownloadWorker(context:Context,params:WorkerParameters):CoroutineWorker(context,params) {
    override suspend fun getForegroundInfo():ForegroundInfo {
        if (android.os.Build.VERSION.SDK_INT>=26) applicationContext.getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel("comic_downloads",com.example.i18n.tr("漫画下载"),NotificationManager.IMPORTANCE_LOW))
        val notification=NotificationCompat.Builder(applicationContext,"comic_downloads")
            .setSmallIcon(android.R.drawable.stat_sys_download).setContentTitle(com.example.i18n.tr("正在下载漫画章节")).setOngoing(true)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel,"暂停",WorkManager.getInstance(applicationContext).createCancelPendingIntent(id)).build()
        return if(android.os.Build.VERSION.SDK_INT>=29) ForegroundInfo(id.hashCode() and Int.MAX_VALUE,notification,ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else ForegroundInfo(id.hashCode() and Int.MAX_VALUE,notification)
    }
    override suspend fun doWork():Result=withContext(Dispatchers.IO) {
        val key=inputData.getString("task_id") ?: return@withContext Result.failure()
        DownloadWorker.withTaskLock(key) {
            val task=ComicDownloadManager.task(applicationContext,key) ?: return@withTaskLock Result.failure()
            if(task.status!=ComicDownloadStatus.DOWNLOADING) return@withTaskLock Result.success()
            try {
                try {
                    setForeground(getForegroundInfo())
                } catch (fgError: Exception) {
                    if (!(DownloadWorker.foregroundStartRestricted(fgError) &&
                            com.example.download.BackgroundTransferService.isForegroundActive)) {
                        throw fgError
                    }
                }
                slots.withPermit {
                    currentCoroutineContext().ensureActive()
                    if (ComicDownloadManager.task(applicationContext, key)?.status != ComicDownloadStatus.DOWNLOADING) return@withPermit
                    val dao=AppDatabase.getDatabase(applicationContext).bookDao()
                    val dir=ComicDownloadManager.directory(applicationContext,key)
                    val existing = dao.getBookByFilePath(dir.absolutePath)
                        ?: dao.downloadedComicChapters(task.book.sourceId, task.book.id)
                            .firstOrNull { it.comicChapterId == task.chapterId }
                    val book = existing ?: run {
                        val source=when (val resolution=ComicDownloadManager.source(applicationContext,task.book.sourceId)) {
                            is ComicDownloadSourceResolution.Available -> resolution.source
                            is ComicDownloadSourceResolution.PolicyHeld -> {
                                // No chapter request or WorkManager retry; only the already dispatched job is held.
                                withContext(NonCancellable) { ComicDownloadManager.holdForSourcePolicy(key) }
                                return@withPermit
                            }
                            ComicDownloadSourceResolution.Missing -> error(com.example.i18n.tr("书源未安装，请重新启用该书源后重试"))
                        }
                        val images=when(val result=source.getChapterImages(task.chapter.id)) {
                            is SourceResult.Success -> result.data
                            is SourceResult.Error -> throw result.exception
                        }
                        ComicLocalImporter.importChapter(applicationContext,dao,task.book,task.chapter,images,
                            headers=source.getChapterImageHeaders(task.chapter.id,images),targetDir=dir,
                            resolveImage={ source.resolveChapterImage(it) },resolveHeaders={ source.getResolvedHeaders(it) },concurrency=3,
                            coverHeaders={ source.getCoverHeaders(it) }, catalogIndex=task.catalogIndex,
                            pageCacheRevision=(source as? com.example.source.js.JsComicSource)?.downloadPageCacheRevision,
                            onProgress={ progress -> ComicDownloadManager.update(key,false) { it.copy(progress=progress) } }).getOrThrow()
                    }
                    var notice: String? = null
                    withContext(NonCancellable) {
                        com.example.data.LibraryStorage.publish(applicationContext, book) {
                            notice = tr("自定义目录暂不可写，已存入默认目录")
                        }
                        ComicDownloadManager.update(key) { it.copy(status=ComicDownloadStatus.SUCCESS,progress=1f,error=notice) }
                    }
                    ComicDownloadManager.message(notice ?: "已下载到书架：${task.book.title} · ${task.chapter.title}")
                }
                Result.success()
            } catch(e:CancellationException) {
                if (!DownloadWorker.shouldKeepPendingOnCancel(stopReason)) {
                    ComicDownloadManager.update(key) { it.copy(status=ComicDownloadStatus.PAUSED) }
                }
                throw e
            } catch(e:Exception) {
                val fgRestricted = DownloadWorker.foregroundStartRestricted(e)
                val retryableIo = e is java.io.IOException && e !is java.io.FileNotFoundException &&
                    e.message?.contains("ENOSPC", true) != true
                if ((fgRestricted || retryableIo) && runAttemptCount < 4) {
                    return@withTaskLock Result.retry()
                }
                ComicDownloadManager.update(key) { it.copy(status=if(fgRestricted) ComicDownloadStatus.PAUSED else ComicDownloadStatus.FAILED,error=DownloadWorker.failureMessage(e)) }
                ComicDownloadManager.message(DownloadWorker.failureMessage(e))
                Result.failure()
            }
        }
    }
    companion object { private val slots=Semaphore(2) }
}
