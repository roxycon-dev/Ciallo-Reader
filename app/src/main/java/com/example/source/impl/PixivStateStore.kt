package com.example.source.impl

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Runtime-only public follow / bookmark indicators, never credentials or bookmark details. */
internal object PixivStateStore {
    internal data class Session(val generation: Long, val ownerId: String?)

    private const val MAX_INDIVIDUAL_STATES = 512
    private val lock = Any()
    private var session = Session(0L, null)
    private val _sessions = MutableStateFlow(session)
    val sessions: StateFlow<Session> = _sessions.asStateFlow()
    private val _bookmarks = MutableStateFlow<Map<String, Boolean>>(emptyMap())
    val bookmarks: StateFlow<Map<String, Boolean>> = _bookmarks.asStateFlow()
    private val _follows = MutableStateFlow<Map<String, Boolean>>(emptyMap())
    val follows: StateFlow<Map<String, Boolean>> = _follows.asStateFlow()

    fun snapshot(): Session = synchronized(lock) { session }

    fun setSession(ownerId: String?, invalidate: Boolean = false) {
        synchronized(lock) {
            val owner = ownerId?.trim()?.takeIf { it.matches(Regex("\\d{1,20}")) }
            if (!invalidate && session.ownerId == owner) return
            session = Session(session.generation + 1, owner)
            _bookmarks.value = emptyMap()
            _follows.value = emptyMap()
            _sessions.value = session
        }
    }

    fun rememberBookmark(forSession: Session, id: String, bookmarked: Boolean?) =
        if (bookmarked == null) Unit else store(_bookmarks, forSession, id, bookmarked)

    fun rememberFollow(forSession: Session, id: String, following: Boolean?) =
        if (following == null) Unit else store(_follows, forSession, id, following)

    private fun store(
        flow: MutableStateFlow<Map<String, Boolean>>,
        forSession: Session,
        id: String,
        flag: Boolean,
    ) {
        synchronized(lock) {
            if (session != forSession || session.ownerId == null) return
            val copy = LinkedHashMap(flow.value)
            copy.remove(id)
            copy[id] = flag
            if (copy.size > MAX_INDIVIDUAL_STATES) copy.remove(copy.entries.first().key)
            flow.value = copy
        }
    }
}
