package com.example.sync.webdav

import android.content.Context
import android.content.SharedPreferences
import com.example.data.EncryptedSecretStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.URI
import java.security.SecureRandom
import java.util.Locale

data class WebDavConfig(
    val serverUrl: String = "",
    val remoteRoot: String = DEFAULT_REMOTE_ROOT,
    val username: String = "",
    val password: String = "",
    val enabled: Boolean = false,
    val syncHistory: Boolean = true,
    val syncFavorites: Boolean = true,
    val syncAnnotations: Boolean = true,
    val autoSyncOnStart: Boolean = true,
    val deviceId: String = "",
    val historySnapshotInitialized: Boolean = false,
    val lastHistorySyncAt: Long = 0L,
    val lastFavoritesSyncAt: Long = 0L,
    val lastAnnotationsSyncAt: Long = 0L,
    val lastBackupAt: Long = 0L,
    val lastError: String? = null,
) {
    val isConfigured: Boolean
        get() = serverUrl.trim().isNotEmpty()

    val hasAnySyncContent: Boolean
        get() = syncHistory || syncFavorites || syncAnnotations

    val hostLabel: String?
        get() = runCatching { URI.create(serverUrl.trim()).host?.takeIf { it.isNotBlank() } }.getOrNull()

    val normalizedRemoteRoot: String
        get() = OkHttpWebDavClient.normalizeRemotePath(remoteRoot.ifBlank { DEFAULT_REMOTE_ROOT })

    companion object {
        const val DEFAULT_REMOTE_ROOT = "/cialloSync"
    }
}

enum class WebDavSyncStatus {
    UNCONFIGURED,
    DISABLED,
    CONTENT_REQUIRED,
    ENABLED,
    SYNCING,
    CONNECTION_ERROR,
}

internal interface WebDavSecretBackend {
    fun read(key: String): String?
    fun write(key: String, value: String): Boolean
    fun remove(key: String)
}

internal class EncryptedWebDavSecretBackend(context: Context) : WebDavSecretBackend {
    private val store = EncryptedSecretStore(context.applicationContext)

    override fun read(key: String): String? = store.read(key)

    override fun write(key: String, value: String): Boolean =
        runCatching { store.write(key, value); true }.getOrDefault(false)

    override fun remove(key: String) {
        store.remove(key)
    }
}

/**
 * Persistent WebDAV configuration store.
 * Passwords / app authorization codes stay exclusively in [EncryptedSecretStore] and are never
 * written to plaintext SharedPreferences or exported in backups.
 */
class WebDavConfigStore internal constructor(
    private val prefs: SharedPreferences,
    private val secrets: WebDavSecretBackend,
) {
    constructor(context: Context) : this(
        prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE),
        secrets = EncryptedWebDavSecretBackend(context.applicationContext),
    )

    private val _config = MutableStateFlow(readFromDisk())
    val config: StateFlow<WebDavConfig> = _config.asStateFlow()

    val current: WebDavConfig
        get() = _config.value

    fun ensureDeviceId(): String {
        val existing = current.deviceId
        if (existing.isNotBlank()) return existing
        val generated = generateDeviceId()
        update { it.copy(deviceId = generated) }
        return generated
    }

    fun update(transform: (WebDavConfig) -> WebDavConfig): Boolean {
        synchronized(lock) {
            val previous = _config.value
            val rawNext = transform(previous)
            val next = rawNext.copy(
                serverUrl = rawNext.serverUrl.trim(),
                remoteRoot = OkHttpWebDavClient.normalizeRemotePath(
                    rawNext.remoteRoot.ifBlank { WebDavConfig.DEFAULT_REMOTE_ROOT },
                ),
                username = rawNext.username.trim(),
            )
            if (next.password != previous.password) {
                if (next.password.isEmpty()) {
                    secrets.remove(KEY_PASSWORD)
                } else if (!secrets.write(KEY_PASSWORD, next.password)) {
                    return false
                }
            }
            prefs.edit()
                .putString(KEY_SERVER_URL, next.serverUrl)
                .putString(KEY_REMOTE_ROOT, next.remoteRoot)
                .putString(KEY_USERNAME, next.username)
                .putBoolean(KEY_ENABLED, next.enabled)
                .putBoolean(KEY_SYNC_HISTORY, next.syncHistory)
                .putBoolean(KEY_SYNC_FAVORITES, next.syncFavorites)
                .putBoolean(KEY_SYNC_ANNOTATIONS, next.syncAnnotations)
                .putBoolean(KEY_AUTO_SYNC_ON_START, next.autoSyncOnStart)
                .putString(KEY_DEVICE_ID, next.deviceId)
                .putBoolean(KEY_HISTORY_SNAPSHOT_INIT, next.historySnapshotInitialized)
                .putLong(KEY_LAST_HISTORY_SYNC, next.lastHistorySyncAt)
                .putLong(KEY_LAST_FAVORITES_SYNC, next.lastFavoritesSyncAt)
                .putLong(KEY_LAST_ANNOTATIONS_SYNC, next.lastAnnotationsSyncAt)
                .putLong(KEY_LAST_BACKUP_AT, next.lastBackupAt)
                .apply {
                    if (next.lastError == null) remove(KEY_LAST_ERROR)
                    else putString(KEY_LAST_ERROR, next.lastError)
                }
                .apply()
            _config.value = next
            return true
        }
    }

    fun clearServer() {
        synchronized(lock) {
            secrets.remove(KEY_PASSWORD)
            val deviceId = _config.value.deviceId
            val cleared = WebDavConfig(
                enabled = false,
                syncHistory = false,
                syncFavorites = false,
                syncAnnotations = false,
                autoSyncOnStart = true,
                deviceId = deviceId,
            )
            prefs.edit()
                .remove(KEY_SERVER_URL)
                .remove(KEY_REMOTE_ROOT)
                .remove(KEY_USERNAME)
                .putBoolean(KEY_ENABLED, false)
                .putBoolean(KEY_SYNC_HISTORY, false)
                .putBoolean(KEY_SYNC_FAVORITES, false)
                .putBoolean(KEY_SYNC_ANNOTATIONS, false)
                .putBoolean(KEY_HISTORY_SNAPSHOT_INIT, false)
                .remove(KEY_LAST_HISTORY_SYNC)
                .remove(KEY_LAST_FAVORITES_SYNC)
                .remove(KEY_LAST_ANNOTATIONS_SYNC)
                .remove(KEY_LAST_BACKUP_AT)
                .remove(KEY_LAST_ERROR)
                .apply()
            _config.value = cleared
        }
    }

    private fun readFromDisk(): WebDavConfig = WebDavConfig(
        serverUrl = prefs.getString(KEY_SERVER_URL, "").orEmpty(),
        remoteRoot = prefs.getString(KEY_REMOTE_ROOT, WebDavConfig.DEFAULT_REMOTE_ROOT)
            .orEmpty()
            .ifBlank { WebDavConfig.DEFAULT_REMOTE_ROOT },
        username = prefs.getString(KEY_USERNAME, "").orEmpty(),
        password = secrets.read(KEY_PASSWORD).orEmpty(),
        enabled = prefs.getBoolean(KEY_ENABLED, false),
        syncHistory = prefs.getBoolean(KEY_SYNC_HISTORY, false),
        syncFavorites = prefs.getBoolean(KEY_SYNC_FAVORITES, false),
        syncAnnotations = prefs.getBoolean(KEY_SYNC_ANNOTATIONS, false),
        autoSyncOnStart = prefs.getBoolean(KEY_AUTO_SYNC_ON_START, true),
        deviceId = prefs.getString(KEY_DEVICE_ID, "").orEmpty(),
        historySnapshotInitialized = prefs.getBoolean(KEY_HISTORY_SNAPSHOT_INIT, false),
        lastHistorySyncAt = prefs.getLong(KEY_LAST_HISTORY_SYNC, 0L),
        lastFavoritesSyncAt = prefs.getLong(KEY_LAST_FAVORITES_SYNC, 0L),
        lastAnnotationsSyncAt = prefs.getLong(KEY_LAST_ANNOTATIONS_SYNC, 0L),
        lastBackupAt = prefs.getLong(KEY_LAST_BACKUP_AT, 0L),
        lastError = prefs.getString(KEY_LAST_ERROR, null),
    )

    companion object {
        private const val PREFS_NAME = "webdav_sync_prefs"
        private const val KEY_SERVER_URL = "server_url"
        private const val KEY_REMOTE_ROOT = "remote_root"
        private const val KEY_USERNAME = "username"
        private const val KEY_PASSWORD = "webdav_server_password"
        private const val KEY_ENABLED = "enabled"
        private const val KEY_SYNC_HISTORY = "sync_history"
        private const val KEY_SYNC_FAVORITES = "sync_favorites"
        private const val KEY_SYNC_ANNOTATIONS = "sync_annotations"
        private const val KEY_AUTO_SYNC_ON_START = "auto_sync_on_start"
        private const val KEY_DEVICE_ID = "device_id"
        private const val KEY_HISTORY_SNAPSHOT_INIT = "history_snapshot_initialized"
        private const val KEY_LAST_HISTORY_SYNC = "last_history_sync_at"
        private const val KEY_LAST_FAVORITES_SYNC = "last_favorites_sync_at"
        private const val KEY_LAST_ANNOTATIONS_SYNC = "last_annotations_sync_at"
        private const val KEY_LAST_BACKUP_AT = "last_backup_at"
        private const val KEY_LAST_ERROR = "last_error"

        private val lock = Any()
        private val random = SecureRandom()

        fun validateServerUrl(raw: String): Boolean {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return false
            val uri = runCatching { URI.create(trimmed) }.getOrNull() ?: return false
            val scheme = uri.scheme?.lowercase(Locale.ROOT)
            return (scheme == "http" || scheme == "https") && !uri.host.isNullOrBlank()
        }

        fun deriveStatus(config: WebDavConfig, busy: Boolean): WebDavSyncStatus = when {
            busy -> WebDavSyncStatus.SYNCING
            !config.isConfigured -> WebDavSyncStatus.UNCONFIGURED
            !config.lastError.isNullOrBlank() && config.enabled -> WebDavSyncStatus.CONNECTION_ERROR
            !config.enabled -> WebDavSyncStatus.DISABLED
            !config.hasAnySyncContent -> WebDavSyncStatus.CONTENT_REQUIRED
            else -> WebDavSyncStatus.ENABLED
        }

        fun generateDeviceId(): String {
            val bytes = ByteArray(16)
            random.nextBytes(bytes)
            return bytes.joinToString("") { "%02x".format(it.toInt() and 0xff) }
        }
    }
}
