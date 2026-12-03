package com.example.sync

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.net.UnknownServiceException
import java.util.concurrent.TimeUnit

data class OdooApiSettings(
    val enabled: Boolean = true,
    val apiUrl: String = ""
) {
    val hasValidUrl: Boolean
        get() = OdooApiManager.isValidApiUrl(apiUrl)
}

data class OdooPushResult(
    val statusCode: Int,
    val message: String
)

object OdooApiManager {
    private const val PREFS_NAME = "odoo_api_prefs"
    private const val KEY_ENABLED = "odoo_push_enabled"
    private const val KEY_API_URL = "odoo_api_url"

    private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    @Volatile
    private var settingsFlow: MutableStateFlow<OdooApiSettings>? = null

    fun observeSettings(context: Context): StateFlow<OdooApiSettings> {
        val existing = settingsFlow
        if (existing != null) return existing.asStateFlow()

        return synchronized(this) {
            settingsFlow ?: MutableStateFlow(readSettings(context)).also { settingsFlow = it }
        }.asStateFlow()
    }

    fun getSettings(context: Context): OdooApiSettings {
        return observeSettings(context).value
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_ENABLED, enabled).apply()
        updateFlow(context)
    }

    fun setApiUrl(context: Context, rawUrl: String) {
        val sanitized = rawUrl.trim()
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_API_URL, sanitized).apply()
        updateFlow(context)
    }

    fun isValidApiUrl(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return false
        val parsed = trimmed.toHttpUrlOrNull() ?: return false
        return (parsed.scheme == "https" || parsed.scheme == "http") && parsed.host.isNotBlank()
    }

    suspend fun pushContact(
        apiUrl: String,
        name: String,
        phone: String
    ): Result<OdooPushResult> = withContext(Dispatchers.IO) {
        val trimmedUrl = apiUrl.trim()
        val parsedUrl = trimmedUrl.toHttpUrlOrNull()
        if (parsedUrl == null || (parsedUrl.scheme != "https" && parsedUrl.scheme != "http") || parsedUrl.host.isBlank()) {
            return@withContext Result.failure(
                IllegalArgumentException("Đường dẫn API không hợp lệ. Vui lòng nhập URL bắt đầu bằng https:// hoặc http:// trong Cài đặt.")
            )
        }

        val trimmedName = name.trim()
        val trimmedPhone = phone.trim()
        if (trimmedName.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Vui lòng nhập tên (name)."))
        }
        if (trimmedPhone.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Thiếu số điện thoại (phone) để gửi."))
        }

        // Safely construct application/json payload using JSONObject to prevent JSON injection
        val jsonPayload = JSONObject().apply {
            put("name", trimmedName)
            put("phone", trimmedPhone)
        }.toString()

        val request = Request.Builder()
            .url(parsedUrl)
            .header("Accept", "application/json")
            .header("Content-Type", "application/json")
            .post(jsonPayload.toRequestBody(JSON_MEDIA_TYPE))
            .build()

        runCatching {
            httpClient.newCall(request).execute().use { response ->
                val code = response.code
                val rawBody = response.body?.string()?.trim().orEmpty().take(300)
                if (response.isSuccessful) {
                    OdooPushResult(
                        statusCode = code,
                        message = "Đã nhập \"$trimmedName\" lên Odoo thành công (HTTP $code)"
                    )
                } else {
                    val detail = extractErrorMessage(rawBody)
                    val suffix = if (detail.isNotBlank()) ": $detail" else ""
                    throw IOException("Odoo phản hồi lỗi HTTP $code$suffix")
                }
            }
        }.recoverCatching { err ->
            when (err) {
                is UnknownServiceException -> {
                    throw IOException(
                        "Thiết bị chặn kết nối HTTP không mã hóa. Vui lòng sử dụng đường dẫn HTTPS (https://...) trong Cài đặt.",
                        err
                    )
                }
                else -> throw err
            }
        }
    }

    private fun extractErrorMessage(body: String): String {
        if (body.isBlank()) return ""
        return runCatching {
            val obj = JSONObject(body)
            obj.optString("message").ifBlank {
                obj.optString("error").ifBlank {
                    obj.optString("detail")
                }
            }
        }.getOrDefault(body.take(120))
    }

    private fun readSettings(context: Context): OdooApiSettings {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return OdooApiSettings(
            enabled = prefs.getBoolean(KEY_ENABLED, true),
            apiUrl = prefs.getString(KEY_API_URL, "").orEmpty()
        )
    }

    private fun updateFlow(context: Context) {
        val latest = readSettings(context)
        val flow = settingsFlow
        if (flow != null) {
            flow.value = latest
        } else {
            synchronized(this) {
                val created = settingsFlow ?: MutableStateFlow(latest).also { settingsFlow = it }
                created.value = latest
            }
        }
    }
}
