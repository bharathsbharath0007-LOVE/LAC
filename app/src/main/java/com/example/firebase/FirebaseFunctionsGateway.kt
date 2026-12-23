package com.example.firebase

import com.example.util.AppLogger
import com.example.util.MitrAnalytics
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/**
 * Trusted Firebase Cloud Functions client (`asia-south1`).
 * Handles server-side worker phone reveals, Lucky AI streaming,
 * and managed labourer profile claims.
 */
object FirebaseFunctionsGateway {

    private const val TAG = "FirebaseFunctions"
    private const val FUNCTIONS_BASE_URL = "https://asia-south1-tavorya.cloudfunctions.net"
    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

    private val streamHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    @Volatile
    private var revealFnUnavailableInSession: Boolean = false

    @Volatile
    private var claimFnUnavailableInSession: Boolean = false

    /**
     * Server-verified, rate-limited, and audit-logged worker phone reveal (`revealWorkerPhone`).
     * Automatically refreshes expired ID tokens silently and retries transient network errors.
     * Falls back quietly to rules-enforced Firestore lookup if the Cloud Function is not yet deployed.
     */
    suspend fun revealWorkerPhone(
        labourId: String,
        isManagedProfile: Boolean = false
    ): Result<RevealedWorkerContact> {
        if (revealFnUnavailableInSession) {
            return Result.failure(IllegalStateException("FUNCTION_NOT_DEPLOYED"))
        }
        return try {
            val contact = com.example.util.ResilientActionExecutor.execute(
                actionName = "revealWorkerPhone($labourId)",
                maxNetworkRetries = 2,
                baseDelayMs = 300L
            ) {
                val result = MitrFirebase.functions()
                    .getHttpsCallable("revealWorkerPhone")
                    .call(
                        mapOf(
                            "labourId" to labourId,
                            "isManagedProfile" to isManagedProfile
                        )
                    )
                    .await()

                @Suppress("UNCHECKED_CAST")
                val data = result.getData() as? Map<String, Any?> ?: emptyMap()
                val phone = (data["mobileNumber"] as? String).orEmpty().trim()
                val upiId = (data["upiId"] as? String).orEmpty().trim()
                val remainingHour = (data["revealsRemainingHour"] as? Number)?.toInt() ?: 0
                val remainingDay = (data["revealsRemainingDay"] as? Number)?.toInt() ?: 0
                if (phone.isBlank()) {
                    throw com.example.util.AppDomainException(
                        com.example.util.AppErrorCode.PHONE_NOT_AVAILABLE,
                        "PHONE_NOT_AVAILABLE"
                    )
                }
                MitrAnalytics.logEvent("worker_phone_revealed")
                RevealedWorkerContact(
                    labourId = labourId,
                    mobileNumber = phone,
                    upiId = upiId,
                    revealsRemainingHour = remainingHour,
                    revealsRemainingDay = remainingDay
                )
            }
            Result.success(contact)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val fnCode = (e as? com.google.firebase.functions.FirebaseFunctionsException)?.code
            if (fnCode == com.google.firebase.functions.FirebaseFunctionsException.Code.NOT_FOUND) {
                revealFnUnavailableInSession = true
                AppLogger.w(TAG, "revealWorkerPhone not deployed in this region; using Firestore fallback for this session.")
            } else {
                AppLogger.logException(TAG, "revealWorkerPhone($labourId)", e)
            }
            Result.failure(e)
        }
    }

    /**
     * Streams a real-time SSE response from backend Cloud Function `askLuckyStream`.
     */
    suspend fun streamLuckyBackendReply(
        message: String,
        history: List<Pair<String, String>>,
        languageCode: String,
        onDelta: suspend (String) -> Unit
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            val user = MitrFirebase.auth().currentUser
                ?: return@withContext Result.failure(IllegalStateException("Not signed in"))
            val idToken = user.getIdToken(false).await()?.token
                ?: return@withContext Result.failure(IllegalStateException("Missing auth token"))

            val historyArray = JSONArray()
            history.takeLast(20).forEach { (role, content) ->
                historyArray.put(
                    JSONObject()
                        .put("role", role)
                        .put("content", content)
                )
            }
            val payload = JSONObject()
                .put("message", message)
                .put("languageCode", languageCode)
                .put("history", historyArray)
                .toString()

            val request = Request.Builder()
                .url("$FUNCTIONS_BASE_URL/askLuckyStream")
                .addHeader("Authorization", "Bearer $idToken")
                .addHeader("Accept", "text/event-stream")
                .post(payload.toRequestBody(JSON_MEDIA))
                .build()

            streamHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    val errBody = response.body?.string().orEmpty()
                    val parsedErr = runCatching { JSONObject(errBody).optString("error") }.getOrNull()
                    val statusMsg = parsedErr?.takeIf { it.isNotBlank() } ?: "HTTP ${response.code}"
                    return@withContext Result.failure(
                        LuckyBackendHttpException(response.code, statusMsg)
                    )
                }

                val bodyStream = response.body?.byteStream()
                    ?: return@withContext Result.failure(IllegalStateException("Empty stream body"))

                val full = StringBuilder()
                BufferedReader(InputStreamReader(bodyStream, Charsets.UTF_8)).use { reader ->
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (!line.startsWith("data:")) continue
                        val jsonStr = line.removePrefix("data:").trim()
                        if (jsonStr.isBlank() || jsonStr == "[DONE]") continue
                        val obj = runCatching { JSONObject(jsonStr) }.getOrNull() ?: continue
                        val err = obj.optString("error")
                        if (err.isNotBlank()) {
                            return@withContext Result.failure(IllegalStateException(err))
                        }
                        val delta = obj.optString("delta")
                        if (delta.isNotEmpty()) {
                            full.append(delta)
                            onDelta(delta)
                        }
                    }
                }
                val answer = full.toString().trim()
                if (answer.isBlank()) {
                    Result.failure(IllegalStateException("Empty response from Lucky backend"))
                } else {
                    Result.success(answer)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Lets a registering labourer claim a contractor-created managed profile matching their mobile number.
     */
    suspend fun claimManagedLabourProfile(phone: String): Result<ClaimManagedProfileResult> {
        if (claimFnUnavailableInSession) {
            return Result.failure(IllegalStateException("FUNCTION_NOT_DEPLOYED"))
        }
        return try {
            val result = MitrFirebase.functions()
                .getHttpsCallable("claimManagedLabourProfile")
                .call(mapOf("phone" to phone.trim()))
                .await()
            @Suppress("UNCHECKED_CAST")
            val data = result.getData() as? Map<String, Any?> ?: emptyMap()
            Result.success(
                ClaimManagedProfileResult(
                    claimed = (data["claimed"] as? Boolean) == true,
                    profileId = (data["profileId"] as? String).orEmpty(),
                    workerName = (data["workerName"] as? String).orEmpty()
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val fnCode = (e as? com.google.firebase.functions.FirebaseFunctionsException)?.code
            if (fnCode == com.google.firebase.functions.FirebaseFunctionsException.Code.NOT_FOUND) {
                claimFnUnavailableInSession = true
                AppLogger.w(TAG, "claimManagedLabourProfile not deployed in this region; skipping for this session.")
            } else {
                AppLogger.logException(TAG, "claimManagedLabourProfile", e)
            }
            Result.failure(e)
        }
    }
}

class LuckyBackendHttpException(
    val statusCode: Int,
    override val message: String
) : Exception(message)

data class RevealedWorkerContact(
    val labourId: String = "",
    val mobileNumber: String = "",
    val upiId: String = "",
    val revealsRemainingHour: Int = 0,
    val revealsRemainingDay: Int = 0
)

data class ClaimManagedProfileResult(
    val claimed: Boolean = false,
    val profileId: String = "",
    val workerName: String = ""
)
