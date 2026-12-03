package com.example.sync

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.example.data.CallRecord
import com.example.data.CallType
import com.example.data.T9Matcher
import com.example.ui.components.formatDuration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

object ApiKeyKeystoreCipher {
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val KEY_ALIAS = "custom_api_sync_aes_key"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    fun encrypt(plainText: String): String? {
        if (plainText.isBlank()) return ""
        return runCatching {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
            val iv = cipher.iv
            val encrypted = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
            val ivB64 = Base64.encodeToString(iv, Base64.NO_WRAP)
            val dataB64 = Base64.encodeToString(encrypted, Base64.NO_WRAP)
            "$ivB64:$dataB64"
        }.getOrNull()
    }

    fun decrypt(encoded: String): String {
        if (encoded.isBlank()) return ""
        return runCatching {
            val parts = encoded.split(":", limit = 2)
            if (parts.size != 2) return ""
            val iv = Base64.decode(parts[0], Base64.NO_WRAP)
            val data = Base64.decode(parts[1], Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(data), Charsets.UTF_8)
        }.getOrDefault("")
    }
}

class CustomApiSyncClient {

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private const val MAX_RESPONSE_CHARS = 2_000_000

        const val SAMPLE_JSON_PAYLOAD: String = """{
  "action": "sync",
  "syncMode": "today",
  "deviceId": "a1b2c3d4",
  "deviceName": "TCL 5G (T508N)",
  "calls": [
    {
      "syncKey": "a1b2c3d4_0901234567_1763714000000_OUTGOING",
      "deviceName": "TCL 5G (T508N)",
      "contactName": "Anh Nam",
      "phoneNumber": "0901234567",
      "callType": "OUTGOING",
      "formattedTime": "21/11/2026 10:15:00",
      "durationSeconds": 45,
      "timestamp": 1763714000000
    }
  ]
}"""

        fun validateHttpsUrl(rawInput: String): String? {
            val trimmed = rawInput.trim()
            if (trimmed.isEmpty()) return null
            val parsed = trimmed.toHttpUrlOrNull() ?: return null
            if (parsed.scheme != "https" || parsed.host.isBlank()) return null
            return parsed.toString()
        }

        fun extractDisplayHost(rawUrl: String): String {
            return rawUrl.trim().toHttpUrlOrNull()?.host.orEmpty()
        }
    }

    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .followRedirects(true)
        .followSslRedirects(true)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(25, TimeUnit.SECONDS)
        .build()

    suspend fun testConnection(
        rawApiUrl: String,
        apiKey: String,
        deviceId: String,
        deviceName: String
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val validUrl = validateHttpsUrl(rawApiUrl)
                ?: error("URL API không hợp lệ. Vui lòng nhập đường dẫn bắt đầu bằng https://")

            val payload = JSONObject().apply {
                put("action", "ping")
                put("deviceId", deviceId)
                put("deviceName", deviceName)
                put("timestamp", System.currentTimeMillis())
                put("calls", JSONArray())
                if (apiKey.isNotBlank()) {
                    put("apiKey", apiKey)
                }
            }

            val request = buildPostRequest(validUrl, apiKey, payload.toString())
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    error("API phản hồi lỗi HTTP ${response.code}")
                }
                "Kết nối API thành công (HTTP ${response.code})"
            }
        }
    }

    suspend fun syncCalls(
        rawApiUrl: String,
        apiKey: String,
        localCalls: List<CallRecord>,
        existingCloudCalls: List<CloudCallRecord>,
        deviceId: String,
        deviceName: String,
        syncAll: Boolean
    ): Result<SyncExecutionResult> = withContext(Dispatchers.IO) {
        runCatching {
            val validUrl = validateHttpsUrl(rawApiUrl)
                ?: error("URL API không hợp lệ. Vui lòng nhập đường dẫn bắt đầu bằng https://")

            val safeDeviceName = deviceName.ifBlank { GoogleSheetsSyncManager.defaultDeviceName() }
            val safeDeviceId = deviceId.ifBlank { "dev" }
            val dateTimeFmt = SimpleDateFormat("dd/MM/yyyy HH:mm:ss", Locale.getDefault())

            val callsArray = JSONArray()
            val localCloudRecords = ArrayList<CloudCallRecord>(localCalls.size)

            for (record in localCalls.sortedBy { it.timestamp }) {
                val normPhone = T9Matcher.normalizePhoneNumber(record.phoneNumber)
                if (normPhone.isEmpty()) continue
                val syncKey = "${safeDeviceId}_${normPhone}_${record.timestamp}_${record.callType.name}"
                val formattedTime = dateTimeFmt.format(Date(record.timestamp))
                val contactName = record.contactName?.trim().orEmpty()

                callsArray.put(
                    JSONObject().apply {
                        put("syncKey", syncKey)
                        put("deviceName", safeDeviceName)
                        put("contactName", contactName)
                        put("phoneNumber", record.phoneNumber)
                        put("callType", record.callType.name)
                        put("formattedTime", formattedTime)
                        put("durationSeconds", record.durationSeconds)
                        put("timestamp", record.timestamp)
                    }
                )

                val formattedPhone = T9Matcher.formatPhoneNumber(record.phoneNumber)
                val seed = contactName.ifBlank { formattedPhone }
                val initial = seed.firstOrNull { it.isLetterOrDigit() }?.uppercaseChar()?.toString() ?: "#"
                localCloudRecords.add(
                    CloudCallRecord(
                        syncKey = syncKey,
                        deviceName = safeDeviceName,
                        contactName = contactName.takeIf { it.isNotBlank() },
                        phoneNumber = record.phoneNumber,
                        formattedNumber = formattedPhone,
                        callType = record.callType,
                        formattedTime = formattedTime,
                        durationSeconds = record.durationSeconds,
                        durationText = formatDuration(record.durationSeconds, record.callType),
                        timestamp = record.timestamp,
                        initial = initial
                    )
                )
            }

            val payload = JSONObject().apply {
                put("action", "sync")
                put("syncMode", if (syncAll) "all" else "today")
                put("deviceId", safeDeviceId)
                put("deviceName", safeDeviceName)
                put("timestamp", System.currentTimeMillis())
                put("calls", callsArray)
                if (apiKey.isNotBlank()) {
                    put("apiKey", apiKey)
                }
            }

            val request = buildPostRequest(validUrl, apiKey, payload.toString())
            val (returnedCalls, serverUploadedCount) = httpClient.newCall(request).execute().use { response ->
                val rawBody = response.body?.string().orEmpty().take(MAX_RESPONSE_CHARS)
                if (!response.isSuccessful) {
                    error("API phản hồi lỗi HTTP ${response.code}")
                }
                parseApiResponse(rawBody)
            }

            val combined = if (returnedCalls != null) {
                returnedCalls
                    .distinctBy { it.syncKey }
                    .sortedByDescending { it.timestamp }
            } else {
                (existingCloudCalls + localCloudRecords)
                    .distinctBy { it.syncKey }
                    .sortedByDescending { it.timestamp }
            }

            val uploaded = serverUploadedCount ?: callsArray.length()
            SyncExecutionResult(
                uploadedCount = uploaded,
                cloudCalls = combined,
                syncedAt = System.currentTimeMillis()
            )
        }
    }

    private fun buildPostRequest(url: String, apiKey: String, jsonBody: String): Request {
        val builder = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .post(jsonBody.toRequestBody(JSON_MEDIA_TYPE))

        val trimmedKey = apiKey.trim()
        if (trimmedKey.isNotEmpty()) {
            if (trimmedKey.startsWith("Bearer ", ignoreCase = true)) {
                builder.header("Authorization", trimmedKey)
            } else {
                builder.header("Authorization", "Bearer $trimmedKey")
                builder.header("X-API-Key", trimmedKey)
            }
        }
        return builder.build()
    }

    private fun parseApiResponse(rawBody: String): Pair<List<CloudCallRecord>?, Int?> {
        val trimmed = rawBody.trim()
        if (trimmed.isEmpty()) return null to null

        if (trimmed.startsWith("[")) {
            val arr = runCatching { JSONArray(trimmed) }.getOrNull() ?: return null to null
            return parseCallsJsonArray(arr) to null
        }

        if (trimmed.startsWith("{")) {
            val obj = runCatching { JSONObject(trimmed) }.getOrNull() ?: return null to null
            val uploadedCount = if (obj.has("uploadedCount")) {
                obj.optInt("uploadedCount", -1).takeIf { it >= 0 }
            } else {
                null
            }
            val array = obj.optJSONArray("calls")
                ?: obj.optJSONArray("data")
                ?: obj.optJSONArray("records")
            val parsed = array?.let { parseCallsJsonArray(it) }
            return parsed to uploadedCount
        }

        return null to null
    }

    private fun parseCallsJsonArray(arr: JSONArray): List<CloudCallRecord> {
        val list = ArrayList<CloudCallRecord>(arr.length())
        val dateTimeFmt = SimpleDateFormat("dd/MM/yyyy HH:mm:ss", Locale.getDefault())

        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val phoneNumber = firstNonBlank(
                item.optString("phoneNumber"),
                item.optString("phone"),
                item.optString("number")
            )
            if (phoneNumber.isEmpty()) continue

            val deviceName = firstNonBlank(
                item.optString("deviceName"),
                item.optString("device"),
                defaultValue = "Thiết bị khác"
            )
            val contactName = firstNonBlank(
                item.optString("contactName"),
                item.optString("name")
            ).takeIf { it.isNotBlank() }

            val callTypeRaw = firstNonBlank(
                item.optString("callType"),
                item.optString("type"),
                defaultValue = CallType.OUTGOING.name
            )
            val callType = parseCallType(callTypeRaw)
            val durationSeconds = when {
                item.has("durationSeconds") -> item.optLong("durationSeconds", 0L)
                item.has("duration") -> item.optLong("duration", 0L)
                else -> 0L
            }.coerceAtLeast(0L)

            val timestamp = item.optLong("timestamp", 0L)
            val formattedTime = item.optString("formattedTime", "").trim().ifBlank {
                if (timestamp > 0L) dateTimeFmt.format(Date(timestamp)) else ""
            }
            val syncKey = item.optString("syncKey", "").trim().ifBlank {
                "${deviceName}_${T9Matcher.normalizePhoneNumber(phoneNumber)}_${timestamp}_${callType.name}"
            }

            val formattedNumber = T9Matcher.formatPhoneNumber(phoneNumber)
            val seed = contactName ?: formattedNumber
            val initial = seed.firstOrNull { it.isLetterOrDigit() }?.uppercaseChar()?.toString() ?: "#"

            list.add(
                CloudCallRecord(
                    syncKey = syncKey,
                    deviceName = deviceName,
                    contactName = contactName,
                    phoneNumber = phoneNumber,
                    formattedNumber = formattedNumber,
                    callType = callType,
                    formattedTime = formattedTime,
                    durationSeconds = durationSeconds,
                    durationText = formatDuration(durationSeconds, callType),
                    timestamp = timestamp,
                    initial = initial
                )
            )
        }
        return list
    }

    private fun firstNonBlank(vararg values: String, defaultValue: String = ""): String {
        for (v in values) {
            val trimmed = v.trim()
            if (trimmed.isNotEmpty() && !trimmed.equals("null", ignoreCase = true)) {
                return trimmed
            }
        }
        return defaultValue
    }

    private fun parseCallType(raw: String): CallType {
        return runCatching { CallType.valueOf(raw.uppercase(Locale.US)) }
            .getOrElse {
                when (raw.lowercase(Locale.getDefault())) {
                    "gọi đến", "incoming" -> CallType.INCOMING
                    "cuộc gọi nhỡ", "gọi nhỡ", "missed" -> CallType.MISSED
                    "từ chối", "rejected" -> CallType.REJECTED
                    else -> CallType.OUTGOING
                }
            }
    }
}
