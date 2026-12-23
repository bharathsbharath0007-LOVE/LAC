package com.example.data

import com.example.firebase.MitrFirebase
import com.example.util.AppLogger
import com.example.util.MitrAnalytics
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject

enum class OperationType(val value: String) {
    CREATE("create"),
    UPDATE("update"),
    DELETE("delete"),
    LIST("list"),
    GET("get"),
    WRITE("write"),
}

/**
 * Standardized structured JSON Firestore error logger (zero PII logged to Crashlytics/Analytics).
 */
fun handleFirestoreError(
    exception: Throwable,
    operationType: OperationType,
    path: String?
): String {
    val causes = generateSequence(exception) { it.cause }
    val rootError = causes.firstOrNull { it is FirebaseFirestoreException }
        ?: causes.firstOrNull { it !is CancellationException }
        ?: exception

    val currentUser = runCatching { MitrFirebase.auth().currentUser }.getOrNull()
    val providerInfo = JSONArray().apply {
        currentUser?.providerData?.forEach { info ->
            put(JSONObject().put("providerId", info.providerId))
        }
    }
    val authInfoJson = JSONObject().apply {
        put("hasUser", currentUser != null)
        put("providerInfo", providerInfo)
    }

    val errorInfoJson = JSONObject().apply {
        put("error", MitrAnalytics.scrubPiiText(rootError.message ?: rootError.toString()))
        put("operationType", operationType.value)
        put("path", path)
        put("authInfo", authInfoJson)
    }

    val jsonString = errorInfoJson.toString()
    AppLogger.e("FirestoreError", jsonString, rootError)
    MitrAnalytics.recordNonFatal("FirestoreError:${operationType.value}", rootError)
    return jsonString
}

fun unwrapFirestoreException(error: Throwable): FirebaseFirestoreException? =
    generateSequence(error) { it.cause }
        .filterIsInstance<FirebaseFirestoreException>()
        .firstOrNull()

fun handleBackendError(
    exception: Throwable,
    operationType: OperationType,
    path: String?
): String = handleFirestoreError(exception, operationType, path)

fun unwrapFirestoreError(error: Throwable): FirebaseFirestoreException? = unwrapFirestoreException(error)
