package com.example.comments

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class ProviderHealthRegistry(private val now: () -> Long = System::currentTimeMillis) {
    private data class Health(val failures: Int, val openUntil: Long = 0, val expiry: Job? = null)

    private val states = mutableMapOf<String, Health>()
    private val scope = CoroutineScope(Dispatchers.Default)
    private val open = MutableStateFlow<Set<String>>(emptySet())
    val openProviders = open.asStateFlow()

    @Synchronized
    fun isCircuitOpen(providerId: String): Boolean {
        val until = states[providerId]?.openUntil ?: return false
        if (until == 0L) return false
        if (now() < until) return true
        recordSuccess(providerId)
        return false
    }

    @Synchronized
    fun recordFailure(providerId: String) {
        if (isCircuitOpen(providerId)) return
        val failures = (states[providerId]?.failures ?: 0) + 1
        if (failures < 3) {
            states[providerId] = Health(failures)
            return
        }
        val until = now() + OPEN_MS
        val expiry = scope.launch {
            delay(OPEN_MS)
            isCircuitOpen(providerId)
        }
        states[providerId] = Health(failures, until, expiry)
        open.value = open.value + providerId
    }

    @Synchronized
    fun recordSuccess(providerId: String) {
        states.remove(providerId)?.expiry?.cancel()
        open.value = open.value - providerId
    }

    private companion object {
        const val OPEN_MS = 10 * 60_000L
    }
}
