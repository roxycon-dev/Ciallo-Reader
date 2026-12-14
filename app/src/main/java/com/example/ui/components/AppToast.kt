package com.example.ui.components

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.annotation.MainThread
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield

/**
 * One in-flight presentation per owner. Short receipts may coalesce, but copyable
 * failures jump the queue. Undo and retry use showAppSnackbar directly (their
 * result and timeout belong to the calling screen, never to this worker).
 */
internal class AppNoticeQueue(
    val host: SnackbarHostState,
    private val scope: CoroutineScope,
) {
    private data class Notice(val message: String, val kind: AppSnackKind, val long: Boolean)
    private val waiting = ArrayDeque<Notice>()
    private var current: Notice? = null
    private var worker: Job? = null
    private var closed = false

    @MainThread
    fun post(message: String, kind: AppSnackKind = AppSnackKind.TOAST, long: Boolean = false) {
        if (closed || message.isBlank()) return
        val next = Notice(message, kind, long || kind == AppSnackKind.ERROR)
        if (current == next || next in waiting) return
        if (waiting.size >= MAX_PENDING) {
            val index = waiting.indexOfFirst { it.kind != AppSnackKind.ERROR }
            if (index >= 0) waiting.removeAt(index)
            else if (kind == AppSnackKind.ERROR) waiting.removeFirst()
            else return
        }
        if (kind == AppSnackKind.ERROR) {
            val index = waiting.indexOfFirst { it.kind != AppSnackKind.ERROR }
            if (index < 0) waiting.addLast(next) else waiting.add(index, next)
            if (current?.kind == AppSnackKind.TOAST) {
                val shown = host.currentSnackbarData
                val visuals = shown?.visuals as? AppSnackbarVisuals
                if (visuals?.kind == AppSnackKind.TOAST && visuals.actionLabel == null) {
                    shown?.dismiss()
                }
            }
        } else waiting.addLast(next)
        if (worker?.isActive == true) return
        worker = scope.launch {
            try {
                while (waiting.isNotEmpty()) {
                    val item = waiting.removeFirst()
                    current = item
                    host.showAppSnackbar(
                        message = item.message,
                        kind = item.kind,
                        duration = if (item.long) SnackbarDuration.Long else SnackbarDuration.Short,
                    )
                    current = null
                    // Give a direct error/undo presenting on the same frame priority.
                    yield()
                }
            } finally {
                current = null
            }
        }
    }

    @MainThread
    fun close() {
        closed = true
        waiting.clear()
        worker?.cancel()
        worker = null
    }

    private companion object { const val MAX_PENDING = 3 }
}

/** Editor overlays and the transfer route own their feedback, never the Home stack. */
@Composable
internal fun rememberAppNoticeQueue(): AppNoticeQueue {
    val scope = rememberCoroutineScope()
    val queue = remember(scope) { AppNoticeQueue(SnackbarHostState(), scope) }
    DisposableEffect(queue) { onDispose { queue.close() } }
    return queue
}

@Composable
internal fun AppNoticeHost(queue: AppNoticeQueue, modifier: Modifier = Modifier) {
    SnackbarHost(queue.host, modifier) { data ->
        val visuals = data.visuals
        when ((visuals as? AppSnackbarVisuals)?.kind) {
            AppSnackKind.ERROR -> AppErrorSnackbar(
                visuals.message, visuals.actionLabel, data::performAction, data::dismiss,
            )
            else -> AppToastSnackbar(
                visuals.message, visuals.actionLabel, data::performAction, data::dismiss,
            )
        }
    }
}

/**
 * Legacy Toast-shaped entrance. Only started scaffold hosts are registered. A nested
 * source screen must restore the previous scaffold when it exits. No Context in
 * the registry and no global cancellation of a scaffold's current undo or error.
 */
object AppToast {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val hosts = linkedMapOf<SnackbarHostState, AppNoticeQueue>()

    @MainThread
    fun bind(target: SnackbarHostState) {
        if (target !in hosts) hosts[target] = AppNoticeQueue(target, scope)
    }

    @MainThread
    fun unbind(target: SnackbarHostState) {
        hosts.remove(target)?.close()
    }

    fun makeText(context: Context, text: CharSequence, duration: Int): AppToastMessage =
        AppToastMessage(context.applicationContext, text.toString(), duration == Toast.LENGTH_LONG)

    internal fun dispatch(context: Context, message: String, long: Boolean) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { dispatch(context, message, long) }
            return
        }
        val queue = hosts.values.lastOrNull()
        if (queue != null) queue.post(message = message, long = long)
        else runCatching {
            Toast.makeText(context, message, if (long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()
        }
    }
}

class AppToastMessage internal constructor(
    private val context: Context,
    private val message: String,
    private val long: Boolean,
) {
    fun show() {
        AppToast.dispatch(context, message, long)
    }
}

@Composable
fun BindAppToastHost(hostState: SnackbarHostState) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, hostState) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> AppToast.bind(hostState)
                Lifecycle.Event.ON_STOP, Lifecycle.Event.ON_DESTROY -> AppToast.unbind(hostState)
                else -> Unit
            }
        }
        // addObserver brings the observer up to the current lifecycle synchronously.
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            AppToast.unbind(hostState)
        }
    }
}
