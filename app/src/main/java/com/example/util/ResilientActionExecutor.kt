package com.example.util

import android.content.Context
import android.content.SharedPreferences
import com.example.data.BharatConstants
import com.example.firebase.MitrFirebase
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.functions.FirebaseFunctionsException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.tasks.await
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/**
 * Typed domain and infrastructure error codes mapped to fully localized,
 * user-friendly messages (never exposing raw SDK errors or forbidden prompts).
 */
enum class AppErrorCode {
    NETWORK_OFFLINE,
    TEMPORARY_UNAVAILABLE,
    PERMISSION_DENIED,
    WORKER_ALREADY_BUSY,
    PHONE_NOT_AVAILABLE,
    CONTACT_REVEAL_NOT_AUTHORIZED,
    HIRE_ALREADY_RESPONDED,
    VALIDATION_ERROR,
    RATE_LIMITED,
    PAYMENT_PENDING,
    PAYMENT_NO_INTERNET,
    SERVICE_ENDPOINT_MISSING,
    UNKNOWN
}

class AppDomainException(
    val code: AppErrorCode,
    message: String = code.name,
    cause: Throwable? = null
) : Exception(message, cause)

/**
 * Executes network / Firestore / Cloud Function actions with:
 * 1. Silent auth token refresh on expired token / UNAUTHENTICATED / PERMISSION_DENIED errors.
 * 2. Silent exponential backoff retries on transient network or service hiccups.
 * 3. Deterministic idempotency helpers so double-taps and retries never create duplicates.
 */
object ResilientActionExecutor {

    private const val TAG = "ResilientActionExecutor"

    /**
     * Generates a deterministic idempotency key for a contractor hiring a specific worker
     * for a given work date / job slot so rapid double-taps or offline retries map to one request.
     */
    fun hireIdempotencyKey(
        contractorUid: String,
        workerId: String,
        startDate: String,
        jobTitle: String
    ): String {
        val cleanContractor = contractorUid.trim()
        val cleanWorker = workerId.trim()
        val cleanDate = startDate.trim().ifBlank { BharatConstants.todayIsoDate() }
        val cleanTitle = jobTitle.trim().lowercase().take(40)
        return "hire:$cleanContractor:$cleanWorker:$cleanDate:$cleanTitle"
    }

    /**
     * Converts any idempotency key into a safe deterministic Firestore document ID.
     */
    fun deterministicDocId(prefix: String, idempotencyKey: String): String {
        val hash = BharatConstants.sha256Hex(idempotencyKey).take(24)
        return "${prefix}_$hash"
    }

    fun isAuthTokenError(error: Throwable): Boolean {
        val chain = generateSequence(error) { it.cause }.toList()
        return chain.any { t ->
            when (t) {
                is FirebaseAuthException -> true
                is FirebaseFunctionsException ->
                    t.code == FirebaseFunctionsException.Code.UNAUTHENTICATED ||
                        t.code == FirebaseFunctionsException.Code.PERMISSION_DENIED
                is FirebaseFirestoreException ->
                    t.code == FirebaseFirestoreException.Code.UNAUTHENTICATED ||
                        t.code == FirebaseFirestoreException.Code.PERMISSION_DENIED
                else -> {
                    val msg = t.message?.lowercase().orEmpty()
                    msg.contains("unauthenticated") ||
                        msg.contains("token expired") ||
                        msg.contains("id token has expired") ||
                        msg.contains("invalid auth")
                }
            }
        }
    }

    fun isTransientNetworkError(error: Throwable): Boolean {
        val chain = generateSequence(error) { it.cause }.toList()
        return chain.any { t ->
            when (t) {
                is AppDomainException -> t.code == AppErrorCode.NETWORK_OFFLINE || t.code == AppErrorCode.TEMPORARY_UNAVAILABLE
                is FirebaseNetworkException -> true
                is UnknownHostException, is SocketTimeoutException, is IOException -> true
                is FirebaseFirestoreException ->
                    t.code == FirebaseFirestoreException.Code.UNAVAILABLE ||
                        t.code == FirebaseFirestoreException.Code.DEADLINE_EXCEEDED ||
                        t.code == FirebaseFirestoreException.Code.ABORTED ||
                        t.code == FirebaseFirestoreException.Code.RESOURCE_EXHAUSTED
                is FirebaseFunctionsException ->
                    t.code == FirebaseFunctionsException.Code.UNAVAILABLE ||
                        t.code == FirebaseFunctionsException.Code.DEADLINE_EXCEEDED ||
                        t.code == FirebaseFunctionsException.Code.ABORTED
                else -> {
                    val msg = t.message?.lowercase().orEmpty()
                    msg.contains("unable to resolve host") ||
                        msg.contains("failed to connect") ||
                        msg.contains("timeout") ||
                        msg.contains("network is unreachable") ||
                        msg.contains("no internet") ||
                        msg.contains("offline")
                }
            }
        }
    }

    fun classifyError(error: Throwable?): AppErrorCode {
        if (error == null) return AppErrorCode.UNKNOWN
        val chain = generateSequence(error) { it.cause }.toList()
        chain.filterIsInstance<AppDomainException>().firstOrNull()?.let { return it.code }

        val msg = chain.mapNotNull { it.message?.lowercase() }.joinToString(" ")
        if (msg.contains("no_internet_for_payment")) return AppErrorCode.PAYMENT_NO_INTERNET
        if (msg.contains("already_busy") || msg.contains("already busy") || msg.contains("already hired")) {
            return AppErrorCode.WORKER_ALREADY_BUSY
        }
        if (msg.contains("phone_not_available") || msg.contains("phone number is not on file")) {
            return AppErrorCode.PHONE_NOT_AVAILABLE
        }
        if (msg.contains("already_responded") || msg.contains("already responded")) {
            return AppErrorCode.HIRE_ALREADY_RESPONDED
        }
        if (msg.contains("too many") || msg.contains("rate limit")) {
            return AppErrorCode.RATE_LIMITED
        }

        // Inspect FirebaseFunctionsException BEFORE generic network matching so server-side
        // NOT_FOUND / INTERNAL / FAILED_PRECONDITION / UNAUTHENTICATED are never misclassified as offline.
        val fnErr = chain.filterIsInstance<FirebaseFunctionsException>().firstOrNull()
        if (fnErr != null) {
            if (fnErr.code == FirebaseFunctionsException.Code.NOT_FOUND) {
                AppLogger.w(TAG, "Cloud Function endpoint not found (falling back if available): ${fnErr.message}")
            } else {
                AppLogger.logException(TAG, "classifyFunctionsError", fnErr)
            }
            return when (fnErr.code) {
                FirebaseFunctionsException.Code.PERMISSION_DENIED,
                FirebaseFunctionsException.Code.UNAUTHENTICATED -> AppErrorCode.PERMISSION_DENIED
                FirebaseFunctionsException.Code.NOT_FOUND -> AppErrorCode.SERVICE_ENDPOINT_MISSING
                FirebaseFunctionsException.Code.UNAVAILABLE,
                FirebaseFunctionsException.Code.DEADLINE_EXCEEDED -> AppErrorCode.TEMPORARY_UNAVAILABLE
                FirebaseFunctionsException.Code.RESOURCE_EXHAUSTED -> AppErrorCode.RATE_LIMITED
                FirebaseFunctionsException.Code.FAILED_PRECONDITION -> AppErrorCode.VALIDATION_ERROR
                FirebaseFunctionsException.Code.INVALID_ARGUMENT -> AppErrorCode.VALIDATION_ERROR
                FirebaseFunctionsException.Code.INTERNAL -> AppErrorCode.UNKNOWN
                else -> AppErrorCode.UNKNOWN
            }
        }

        val fsErr = chain.filterIsInstance<FirebaseFirestoreException>().firstOrNull()
        if (fsErr != null) {
            AppLogger.logException(TAG, "classifyFirestoreError", fsErr)
            if (fsErr.code == FirebaseFirestoreException.Code.UNAVAILABLE ||
                fsErr.code == FirebaseFirestoreException.Code.DEADLINE_EXCEEDED
            ) {
                return AppErrorCode.TEMPORARY_UNAVAILABLE
            }
        }

        if (isTransientNetworkError(error)) return AppErrorCode.NETWORK_OFFLINE
        if (isAuthTokenError(error)) return AppErrorCode.PERMISSION_DENIED
        return AppErrorCode.UNKNOWN
    }

    suspend fun defaultRefreshFirebaseToken(): Boolean {
        return runCatching {
            val user = MitrFirebase.auth().currentUser ?: return@runCatching false
            user.getIdToken(true).await()
            true
        }.getOrDefault(false)
    }

    /**
     * Executes [block] with automatic silent auth token refresh (at most once)
     * and silent exponential backoff retry for transient network failures.
     */
    suspend fun <T> execute(
        actionName: String,
        maxNetworkRetries: Int = 3,
        baseDelayMs: Long = 350L,
        refreshAuthToken: suspend () -> Boolean = { defaultRefreshFirebaseToken() },
        delayFn: suspend (Long) -> Unit = { delay(it) },
        block: suspend () -> T
    ): T {
        var attempt = 0
        var authRefreshed = false

        while (true) {
            try {
                return block()
            } catch (err: Throwable) {
                if (err is kotlinx.coroutines.CancellationException) throw err

                // Non-retryable domain errors surface immediately.
                if (err is AppDomainException &&
                    err.code != AppErrorCode.NETWORK_OFFLINE &&
                    err.code != AppErrorCode.TEMPORARY_UNAVAILABLE
                ) {
                    throw err
                }

                // Silent token refresh on expired token / permission errors (once per call).
                if (!authRefreshed && isAuthTokenError(err)) {
                    authRefreshed = true
                    AppLogger.d(TAG, "$actionName hit auth error; refreshing ID token silently.")
                    val refreshed = runCatching { refreshAuthToken() }.getOrDefault(false)
                    if (refreshed) {
                        delayFn(120L)
                        continue
                    }
                }

                // Silent exponential backoff on transient network / service errors.
                if (attempt < maxNetworkRetries && isTransientNetworkError(err)) {
                    val backoffMs = (baseDelayMs * (1L shl attempt)).coerceAtMost(4_000L)
                    attempt++
                    AppLogger.d(TAG, "$actionName transient failure; silent retry #$attempt in ${backoffMs}ms")
                    delayFn(backoffMs)
                    continue
                }

                val isFunctionsNotFound = generateSequence(err) { it.cause }
                    .filterIsInstance<FirebaseFunctionsException>()
                    .any { it.code == FirebaseFunctionsException.Code.NOT_FOUND }
                if (isFunctionsNotFound) {
                    AppLogger.w(TAG, "[$actionName] Cloud Function endpoint not deployed (NOT_FOUND); falling back.")
                } else {
                    AppLogger.logException(TAG, actionName, err)
                }
                throw err
            }
        }
    }
}

enum class QueuedActionType {
    SEND_HIRE_REQUEST,
    RESPOND_HIRE_REQUEST,
    SEND_MANAGED_HIRE_REQUEST,
    RESPOND_MANAGED_HIRE_REQUEST,
    SEND_HIRE_MESSAGE;

    companion object {
        fun safeValueOf(raw: String): QueuedActionType? =
            entries.firstOrNull { it.name == raw }
    }
}

data class QueuedOfflineAction(
    val idempotencyKey: String,
    val type: QueuedActionType,
    val payloadJson: String,
    val createdAtMs: Long = System.currentTimeMillis(),
    val attempts: Int = 0
)

/**
 * Lightweight persistent offline queue for hire and response actions.
 * Deduplicates by [QueuedOfflineAction.idempotencyKey] and flushes automatically
 * when connectivity returns or when the app starts.
 */
class OfflineActionQueue(
    private val storage: QueueStorage
) {
    interface QueueStorage {
        fun readRaw(): String
        fun writeRaw(raw: String)
    }

    class PrefsQueueStorage(context: Context) : QueueStorage {
        private val prefs: SharedPreferences =
            context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

        override fun readRaw(): String = prefs.getString(KEY_QUEUE, "[]") ?: "[]"

        override fun writeRaw(raw: String) {
            prefs.edit().putString(KEY_QUEUE, raw).apply()
        }

        companion object {
            private const val PREFS_NAME = "lac_offline_action_queue"
            private const val KEY_QUEUE = "queued_actions_v1"
        }
    }

    class InMemoryQueueStorage : QueueStorage {
        private var raw: String = "[]"
        override fun readRaw(): String = raw
        override fun writeRaw(raw: String) {
            this.raw = raw
        }
    }

    private val lock = Any()
    private val _pendingCount = MutableStateFlow(loadLocked().size)
    val pendingCount: StateFlow<Int> = _pendingCount.asStateFlow()

    fun enqueue(action: QueuedOfflineAction): Boolean {
        synchronized(lock) {
            val current = loadLocked().toMutableList()
            if (current.any { it.idempotencyKey == action.idempotencyKey }) {
                return false
            }
            current.add(action)
            saveLocked(current)
            _pendingCount.value = current.size
            return true
        }
    }

    fun peekAll(): List<QueuedOfflineAction> = synchronized(lock) { loadLocked() }

    fun remove(idempotencyKey: String) {
        synchronized(lock) {
            val updated = loadLocked().filterNot { it.idempotencyKey == idempotencyKey }
            saveLocked(updated)
            _pendingCount.value = updated.size
        }
    }

    fun clear() {
        synchronized(lock) {
            saveLocked(emptyList())
            _pendingCount.value = 0
        }
    }

    /**
     * Replays queued actions in FIFO order.
     * - Successful or non-retryable domain failures are removed from the queue.
     * - Transient failures stay queued (up to [maxTotalAttempts]) for the next reconnect.
     */
    suspend fun flush(
        maxTotalAttempts: Int = 8,
        executor: suspend (QueuedOfflineAction) -> Result<Unit>
    ): Int {
        val snapshot = peekAll()
        if (snapshot.isEmpty()) return 0
        var completed = 0
        for (action in snapshot) {
            val result = runCatching { executor(action) }.getOrElse { Result.failure(it) }
            if (result.isSuccess) {
                remove(action.idempotencyKey)
                completed++
            } else {
                val err = result.exceptionOrNull()
                val retryable = err != null && ResilientActionExecutor.isTransientNetworkError(err)
                val nextAttempts = action.attempts + 1
                if (!retryable || nextAttempts >= maxTotalAttempts) {
                    remove(action.idempotencyKey)
                } else {
                    updateAttempt(action.idempotencyKey, nextAttempts)
                    break // Stop flushing until network stabilizes
                }
            }
        }
        return completed
    }

    private fun updateAttempt(idempotencyKey: String, attempts: Int) {
        synchronized(lock) {
            val updated = loadLocked().map {
                if (it.idempotencyKey == idempotencyKey) it.copy(attempts = attempts) else it
            }
            saveLocked(updated)
        }
    }

    private fun loadLocked(): List<QueuedOfflineAction> {
        val raw = runCatching { storage.readRaw() }.getOrDefault("[]")
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val key = obj.optString("idempotencyKey")
                    val type = QueuedActionType.safeValueOf(obj.optString("type")) ?: continue
                    val payload = obj.optString("payloadJson")
                    if (key.isBlank()) continue
                    add(
                        QueuedOfflineAction(
                            idempotencyKey = key,
                            type = type,
                            payloadJson = payload,
                            createdAtMs = obj.optLong("createdAtMs", 0L),
                            attempts = obj.optInt("attempts", 0)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun saveLocked(items: List<QueuedOfflineAction>) {
        val arr = JSONArray()
        items.forEach { item ->
            arr.put(
                JSONObject().apply {
                    put("idempotencyKey", item.idempotencyKey)
                    put("type", item.type.name)
                    put("payloadJson", item.payloadJson)
                    put("createdAtMs", item.createdAtMs)
                    put("attempts", item.attempts)
                }
            )
        }
        runCatching { storage.writeRaw(arr.toString()) }
    }
}
