package com.example.sync

import android.Manifest
import android.accounts.Account
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.util.Base64
import androidx.core.content.ContextCompat
import java.io.File
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.data.CallRecord
import com.example.data.CallType
import com.example.data.T9Matcher
import com.example.ui.components.formatDuration
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Task
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs

private val Context.sheetsSyncDataStore by preferencesDataStore(name = "google_sheets_sync_prefs")

sealed interface AuthAttemptResult {
    data class Authorized(val accessToken: String) : AuthAttemptResult
    data class NeedsConsent(val pendingIntent: PendingIntent) : AuthAttemptResult
    data class NeedsBrowserAuth(val authUri: Uri) : AuthAttemptResult
    data class Error(val message: String) : AuthAttemptResult
}

class NeedsReauthException(message: String) : IllegalStateException(message)

data class SyncSettingsSnapshot(
    val accountName: String,
    val accountEmail: String,
    val deviceName: String,
    val deviceId: String,
    val spreadsheetId: String,
    val spreadsheetTitle: String,
    val sheetTabName: String,
    val autoSyncEnabled: Boolean,
    val lastSyncTimestamp: Long
)

data class SyncExecutionResult(
    val uploadedCount: Int,
    val cloudCalls: List<CloudCallRecord>,
    val syncedAt: Long
)

class GoogleSheetsSyncManager(private val context: Context) {

    companion object {
        private val KEY_ACCOUNT_NAME = stringPreferencesKey("account_name")
        private val KEY_ACCOUNT_EMAIL = stringPreferencesKey("account_email")
        private val KEY_DEVICE_NAME = stringPreferencesKey("device_name")
        private val KEY_DEVICE_ID = stringPreferencesKey("device_id")
        private val KEY_SPREADSHEET_ID = stringPreferencesKey("spreadsheet_id")
        private val KEY_SPREADSHEET_TITLE = stringPreferencesKey("spreadsheet_title")
        private val KEY_SHEET_TAB_NAME = stringPreferencesKey("sheet_tab_name")
        private val KEY_AUTO_SYNC = booleanPreferencesKey("auto_sync")
        private val KEY_LAST_SYNC = longPreferencesKey("last_sync")
        private val KEY_PENDING_PKCE_VERIFIER = stringPreferencesKey("pending_pkce_verifier")
        private val KEY_PENDING_OAUTH_STATE = stringPreferencesKey("pending_oauth_state")

        private const val UPLOAD_REGISTRY_PREFS = "google_sheets_upload_registry"
        private const val KEY_REGISTRY_SHEET_ID = "registry_sheet_id"
        private const val KEY_REGISTRY_ENTRIES = "registry_entries"
        private const val MAX_REGISTRY_ENTRIES = 450
        private const val DUPLICATE_WINDOW_MS = 20_000L

        private val SPREADSHEET_ID_REGEX = Regex("^[a-zA-Z0-9_-]{20,100}$")
        private val SPREADSHEET_URL_REGEX = Regex("/spreadsheets/d/([a-zA-Z0-9_-]{20,100})")

        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        // Public Android OAuth 2.0 Client ID (no client secret; secured by PKCE S256)
        private const val ANDROID_OAUTH_CLIENT_ID =
            "992302568213-e04ieu9j75g1idhj898plkhkl1rcq4cc.apps.googleusercontent.com"
        const val BROWSER_REDIRECT_SCHEME =
            "com.googleusercontent.apps.992302568213-e04ieu9j75g1idhj898plkhkl1rcq4cc"
        const val BROWSER_REDIRECT_PATH = "/oauth2redirect"
        private const val BROWSER_REDIRECT_URI = "$BROWSER_REDIRECT_SCHEME:$BROWSER_REDIRECT_PATH"

        private val OAUTH_SCOPE_STRINGS = listOf(
            "https://www.googleapis.com/auth/spreadsheets",
            "https://www.googleapis.com/auth/userinfo.email",
            "https://www.googleapis.com/auth/userinfo.profile"
        )

        private val OAUTH_SCOPES = OAUTH_SCOPE_STRINGS.map { Scope(it) }

        fun isOAuthCallbackUri(uri: Uri?): Boolean {
            return uri != null &&
                uri.scheme == BROWSER_REDIRECT_SCHEME &&
                uri.path == BROWSER_REDIRECT_PATH
        }

        /**
         * Only incoming and missed calls are uploaded to Google Sheets; outgoing calls are excluded.
         */
        fun isEligibleForGoogleSheetsUpload(callType: CallType): Boolean {
            return callType == CallType.INCOMING || callType == CallType.MISSED
        }

        fun defaultDeviceName(): String {
            val manufacturer = Build.MANUFACTURER.orEmpty().trim()
            val model = Build.MODEL.orEmpty().trim()
            return when {
                model.isBlank() -> "Thiết bị Android"
                manufacturer.isBlank() -> model
                model.startsWith(manufacturer, ignoreCase = true) -> model
                else -> "${manufacturer.replaceFirstChar { it.uppercase() }} $model"
            }
        }

        fun extractSpreadsheetId(rawInput: String): String? {
            val trimmed = rawInput.trim()
            if (trimmed.isEmpty()) return null
            val fromUrl = SPREADSHEET_URL_REGEX.find(trimmed)?.groupValues?.getOrNull(1)
            val candidate = fromUrl ?: trimmed
            return candidate.takeIf { SPREADSHEET_ID_REGEX.matches(it) }
        }

        fun startOfTodayMillis(): Long {
            return Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }.timeInMillis
        }

        @Volatile
        private var instance: GoogleSheetsSyncManager? = null

        fun getInstance(context: Context): GoogleSheetsSyncManager {
            return instance ?: synchronized(this) {
                instance ?: GoogleSheetsSyncManager(context.applicationContext).also {
                    instance = it
                }
            }
        }
    }

    private val secureTokenStore by lazy { SecureTokenStore(context.applicationContext) }

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .writeTimeout(25, TimeUnit.SECONDS)
            .build()
    }

    // Access tokens remain strictly in memory; refresh token is encrypted via Android Keystore
    // only so background WorkManager sync can renew access tokens when the app is closed.
    @Volatile
    private var inMemoryAccessToken: String? = null

    @Volatile
    private var inMemoryAccessTokenExpiresAtMs: Long = 0L

    @Volatile
    private var inMemoryRefreshToken: String? = null

    @Volatile
    private var pendingCodeVerifier: String? = null

    @Volatile
    private var pendingOAuthState: String? = null

    @Volatile
    private var lastKnownSheetEndRow: Int = 0

    @Volatile
    private var lastKnownSheetId: String = ""

    private val syncMutex = Mutex()

    private val _cloudSyncEvents = MutableSharedFlow<SyncExecutionResult>(extraBufferCapacity = 4)
    val cloudSyncEvents: SharedFlow<SyncExecutionResult> = _cloudSyncEvents.asSharedFlow()

    fun hasActiveAccessToken(): Boolean = !inMemoryAccessToken.isNullOrBlank()

    fun clearInMemoryToken() {
        inMemoryAccessToken = null
        inMemoryAccessTokenExpiresAtMs = 0L
    }

    suspend fun loadSettings(): SyncSettingsSnapshot = withContext(Dispatchers.IO) {
        val prefs = context.sheetsSyncDataStore.data.first()
        var deviceId = prefs[KEY_DEVICE_ID].orEmpty()
        var deviceName = prefs[KEY_DEVICE_NAME].orEmpty()
        if (deviceId.isBlank() || deviceName.isBlank()) {
            if (deviceId.isBlank()) {
                deviceId = UUID.randomUUID().toString().take(8)
            }
            if (deviceName.isBlank()) {
                deviceName = defaultDeviceName()
            }
            context.sheetsSyncDataStore.edit { mutable ->
                mutable[KEY_DEVICE_ID] = deviceId
                mutable[KEY_DEVICE_NAME] = deviceName
            }
        }
        SyncSettingsSnapshot(
            accountName = prefs[KEY_ACCOUNT_NAME].orEmpty(),
            accountEmail = prefs[KEY_ACCOUNT_EMAIL].orEmpty(),
            deviceName = deviceName,
            deviceId = deviceId,
            spreadsheetId = prefs[KEY_SPREADSHEET_ID].orEmpty(),
            spreadsheetTitle = prefs[KEY_SPREADSHEET_TITLE].orEmpty(),
            sheetTabName = prefs[KEY_SHEET_TAB_NAME].orEmpty().ifBlank { "CallHistory" },
            autoSyncEnabled = prefs[KEY_AUTO_SYNC] ?: true,
            lastSyncTimestamp = prefs[KEY_LAST_SYNC] ?: 0L
        )
    }

    suspend fun updateDeviceName(newName: String) {
        val cleaned = newName.trim().ifEmpty { defaultDeviceName() }.take(40)
        context.sheetsSyncDataStore.edit { it[KEY_DEVICE_NAME] = cleaned }
    }

    suspend fun updateAutoSync(enabled: Boolean) {
        context.sheetsSyncDataStore.edit { it[KEY_AUTO_SYNC] = enabled }
    }

    suspend fun saveAccountInfo(name: String, email: String) {
        context.sheetsSyncDataStore.edit {
            it[KEY_ACCOUNT_NAME] = name
            it[KEY_ACCOUNT_EMAIL] = email
        }
    }

    suspend fun saveSpreadsheetInfo(id: String, title: String, tabName: String) {
        context.sheetsSyncDataStore.edit {
            it[KEY_SPREADSHEET_ID] = id
            it[KEY_SPREADSHEET_TITLE] = title
            it[KEY_SHEET_TAB_NAME] = tabName
        }
    }

    suspend fun saveLastSyncTimestamp(timestamp: Long) {
        context.sheetsSyncDataStore.edit {
            it[KEY_LAST_SYNC] = timestamp
        }
    }

    suspend fun signOut() {
        inMemoryAccessToken = null
        inMemoryAccessTokenExpiresAtMs = 0L
        inMemoryRefreshToken = null
        pendingCodeVerifier = null
        pendingOAuthState = null
        secureTokenStore.clear()
        clearCachedCloudCalls()
        clearUploadedRegistry()
        lastKnownSheetEndRow = 0
        lastKnownSheetId = ""
        MultiDeviceMissedCallNotifier.resetBaseline(context)
        context.sheetsSyncDataStore.edit {
            it.remove(KEY_ACCOUNT_NAME)
            it.remove(KEY_ACCOUNT_EMAIL)
            it.remove(KEY_PENDING_PKCE_VERIFIER)
            it.remove(KEY_PENDING_OAUTH_STATE)
        }
    }

    suspend fun loadCachedCloudCalls(): List<CloudCallRecord> = withContext(Dispatchers.IO) {
        val cacheFile = File(context.filesDir, "cloud_calls_cache.json")
        if (!cacheFile.exists()) return@withContext emptyList()
        runCatching {
            val raw = cacheFile.readText(Charsets.UTF_8)
            val arr = JSONArray(raw)
            val list = ArrayList<CloudCallRecord>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val phone = obj.optString("p", "")
                if (phone.isBlank()) continue
                val callType = parseCallType(obj.optString("ct", CallType.OUTGOING.name))
                val duration = obj.optLong("d", 0L)
                val contactName = obj.optString("c", "").takeIf { it.isNotBlank() }
                val formatted = obj.optString("f", "").ifBlank { T9Matcher.formatPhoneNumber(phone) }
                val initial = obj.optString("i", "").ifBlank {
                    (contactName ?: formatted).firstOrNull { it.isLetterOrDigit() }?.uppercaseChar()?.toString() ?: "#"
                }
                list.add(
                    CloudCallRecord(
                        syncKey = obj.optString("k", ""),
                        deviceName = obj.optString("dn", "Thiết bị"),
                        contactName = contactName,
                        phoneNumber = phone,
                        formattedNumber = formatted,
                        callType = callType,
                        formattedTime = obj.optString("ft", ""),
                        durationSeconds = duration,
                        durationText = formatDuration(duration, callType),
                        timestamp = obj.optLong("ts", 0L),
                        initial = initial
                    )
                )
            }
            deduplicateCloudRecords(list)
        }.getOrDefault(emptyList())
    }

    private fun saveCachedCloudCalls(calls: List<CloudCallRecord>) {
        runCatching {
            val arr = JSONArray()
            for (rec in calls.take(400)) {
                arr.put(
                    JSONObject().apply {
                        put("k", rec.syncKey)
                        put("dn", rec.deviceName)
                        put("c", rec.contactName.orEmpty())
                        put("p", rec.phoneNumber)
                        put("f", rec.formattedNumber)
                        put("ct", rec.callType.name)
                        put("ft", rec.formattedTime)
                        put("d", rec.durationSeconds)
                        put("ts", rec.timestamp)
                        put("i", rec.initial)
                    }
                )
            }
            File(context.filesDir, "cloud_calls_cache.json").writeText(arr.toString(), Charsets.UTF_8)
        }
    }

    private fun clearCachedCloudCalls() {
        runCatching { File(context.filesDir, "cloud_calls_cache.json").delete() }
    }

    suspend fun trySilentReconnect(): AuthAttemptResult {
        val existing = inMemoryAccessToken
        val now = System.currentTimeMillis()
        if (!existing.isNullOrBlank() && (inMemoryAccessTokenExpiresAtMs == 0L || now < inMemoryAccessTokenExpiresAtMs)) {
            return AuthAttemptResult.Authorized(existing)
        }
        val refreshed = refreshBrowserAccessToken()
        if (!refreshed.isNullOrBlank()) {
            return AuthAttemptResult.Authorized(refreshed)
        }
        return requestGoogleAuthorization(allowBrowserFallback = false, useSavedAccount = true)
    }

    fun isPlayServicesAvailable(): Boolean {
        val status = runCatching {
            GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(context)
        }.getOrDefault(ConnectionResult.SERVICE_INVALID)
        return status == ConnectionResult.SUCCESS
    }

    suspend fun prepareBrowserOAuthUri(): Uri {
        val verifier = generateRandomUrlSafeString(32)
        val state = generateRandomUrlSafeString(24)
        val challenge = sha256Base64Url(verifier)

        pendingCodeVerifier = verifier
        pendingOAuthState = state
        // Keep short-lived PKCE handshake state across process death during browser switch;
        // cleared immediately upon redirect callback.
        context.sheetsSyncDataStore.edit {
            it[KEY_PENDING_PKCE_VERIFIER] = verifier
            it[KEY_PENDING_OAUTH_STATE] = state
        }

        return Uri.parse("https://accounts.google.com/o/oauth2/v2/auth")
            .buildUpon()
            .appendQueryParameter("client_id", ANDROID_OAUTH_CLIENT_ID)
            .appendQueryParameter("redirect_uri", BROWSER_REDIRECT_URI)
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("scope", OAUTH_SCOPE_STRINGS.joinToString(" "))
            .appendQueryParameter("code_challenge", challenge)
            .appendQueryParameter("code_challenge_method", "S256")
            .appendQueryParameter("state", state)
            .appendQueryParameter("access_type", "offline")
            .appendQueryParameter("prompt", "consent select_account")
            .build()
    }

    suspend fun requestGoogleAuthorization(
        allowBrowserFallback: Boolean = true,
        useSavedAccount: Boolean = false
    ): AuthAttemptResult {
        if (!isPlayServicesAvailable()) {
            return if (allowBrowserFallback) {
                AuthAttemptResult.NeedsBrowserAuth(prepareBrowserOAuthUri())
            } else {
                AuthAttemptResult.Error("Thiết bị này không có Google Play Services. Hãy dùng đăng nhập qua trình duyệt.")
            }
        }

        val authRequestBuilder = AuthorizationRequest.builder()
            .setRequestedScopes(OAUTH_SCOPES)
        if (useSavedAccount) {
            val savedEmail = runCatching {
                context.sheetsSyncDataStore.data.first()[KEY_ACCOUNT_EMAIL].orEmpty()
            }.getOrDefault("")
            if (savedEmail.isNotBlank()) {
                authRequestBuilder.setAccount(Account(savedEmail, "com.google"))
            }
        }
        val authRequest = authRequestBuilder.build()

        return try {
            val result: AuthorizationResult = Identity.getAuthorizationClient(context)
                .authorize(authRequest)
                .awaitResult()
            if (result.hasResolution()) {
                val pendingIntent = result.pendingIntent
                if (pendingIntent != null) {
                    AuthAttemptResult.NeedsConsent(pendingIntent)
                } else {
                    AuthAttemptResult.Error("Không thể mở màn hình đăng nhập Google.")
                }
            } else {
                val token = result.accessToken
                if (!token.isNullOrBlank()) {
                    inMemoryAccessToken = token
                    inMemoryAccessTokenExpiresAtMs = System.currentTimeMillis() + 50 * 60 * 1000L
                    AuthAttemptResult.Authorized(token)
                } else {
                    AuthAttemptResult.Error("Không nhận được mã truy cập Google.")
                }
            }
        } catch (e: Exception) {
            if (allowBrowserFallback && isPlayServicesUnavailableError(e)) {
                AuthAttemptResult.NeedsBrowserAuth(prepareBrowserOAuthUri())
            } else {
                AuthAttemptResult.Error(
                    e.localizedMessage ?: "Đăng nhập Google thất bại. Thử đăng nhập qua trình duyệt."
                )
            }
        }
    }

    private fun isPlayServicesUnavailableError(e: Exception): Boolean {
        val statusCode = (e as? ApiException)?.statusCode
        if (statusCode != null && statusCode in setOf(
                CommonStatusCodes.API_NOT_CONNECTED,
                ConnectionResult.SERVICE_MISSING,
                ConnectionResult.SERVICE_VERSION_UPDATE_REQUIRED,
                ConnectionResult.SERVICE_DISABLED,
                ConnectionResult.SERVICE_INVALID,
                ConnectionResult.SERVICE_UPDATING
            )
        ) {
            return true
        }
        val msg = e.message.orEmpty()
        return msg.contains("SERVICE_INVALID", ignoreCase = true) ||
            msg.contains("SERVICE_MISSING", ignoreCase = true) ||
            msg.contains("SERVICE_DISABLED", ignoreCase = true) ||
            msg.contains("is not available on this device", ignoreCase = true) ||
            msg.contains("API_UNAVAILABLE", ignoreCase = true)
    }

    fun handleAuthorizationIntentResult(data: Intent?): Result<String> {
        return runCatching {
            val result = Identity.getAuthorizationClient(context)
                .getAuthorizationResultFromIntent(data)
            val token = result.accessToken
            require(!token.isNullOrBlank()) { "Chưa nhận được quyền truy cập Google Sheets." }
            inMemoryAccessToken = token
            inMemoryAccessTokenExpiresAtMs = System.currentTimeMillis() + 50 * 60 * 1000L
            token
        }
    }

    suspend fun handleBrowserAuthCallback(uri: Uri): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            require(isOAuthCallbackUri(uri)) { "Đường dẫn phản hồi Google không hợp lệ." }

            val prefs = context.sheetsSyncDataStore.data.first()
            val expectedVerifier = pendingCodeVerifier ?: prefs[KEY_PENDING_PKCE_VERIFIER].orEmpty()
            val expectedState = pendingOAuthState ?: prefs[KEY_PENDING_OAUTH_STATE].orEmpty()

            // Immediately clear ephemeral PKCE handshake state
            pendingCodeVerifier = null
            pendingOAuthState = null
            context.sheetsSyncDataStore.edit {
                it.remove(KEY_PENDING_PKCE_VERIFIER)
                it.remove(KEY_PENDING_OAUTH_STATE)
            }

            val oauthError = uri.getQueryParameter("error")
            if (!oauthError.isNullOrBlank()) {
                val desc = uri.getQueryParameter("error_description").orEmpty()
                if (oauthError == "access_denied") {
                    error("Bạn đã hủy đăng nhập Google.")
                }
                if (desc.contains("custom", ignoreCase = true) || oauthError == "invalid_request") {
                    error(
                        "Google yêu cầu bật 'Enable Custom URI scheme' trong Google Cloud Console " +
                            "(project seventh-reef-433509-s3 -> Credentials -> Android OAuth Client)."
                    )
                }
                error("Đăng nhập Google thất bại: $oauthError ${desc.take(120)}".trim())
            }

            val returnedState = uri.getQueryParameter("state").orEmpty()
            require(
                expectedState.isNotBlank() &&
                    returnedState.isNotBlank() &&
                    MessageDigest.isEqual(
                        expectedState.toByteArray(Charsets.UTF_8),
                        returnedState.toByteArray(Charsets.UTF_8)
                    )
            ) { "Phiên đăng nhập đã hết hạn hoặc không hợp lệ. Vui lòng thử lại." }

            val code = uri.getQueryParameter("code").orEmpty()
            require(code.isNotBlank() && expectedVerifier.isNotBlank()) {
                "Không nhận được mã xác thực từ Google. Vui lòng thử lại."
            }

            val formBody = FormBody.Builder()
                .add("code", code)
                .add("client_id", ANDROID_OAUTH_CLIENT_ID)
                .add("code_verifier", expectedVerifier)
                .add("redirect_uri", BROWSER_REDIRECT_URI)
                .add("grant_type", "authorization_code")
                .build()

            val request = Request.Builder()
                .url("https://oauth2.googleapis.com/token")
                .post(formBody)
                .build()

            httpClient.newCall(request).execute().use { response ->
                val rawBody = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val errJson = runCatching { JSONObject(rawBody) }.getOrNull()
                    val errDesc = errJson?.optString("error_description")
                        ?.takeIf { it.isNotBlank() }
                        ?: errJson?.optString("error")
                        ?: "HTTP ${response.code}"
                    error("Không thể hoàn tất đăng nhập Google ($errDesc)")
                }
                val json = JSONObject(rawBody)
                val accessToken = json.optString("access_token", "")
                require(accessToken.isNotBlank()) { "Không nhận được access token từ Google." }
                val expiresInSec = json.optLong("expires_in", 3600L).coerceAtLeast(120L)
                val refreshToken = json.optString("refresh_token", "")

                inMemoryAccessToken = accessToken
                inMemoryAccessTokenExpiresAtMs = System.currentTimeMillis() + (expiresInSec - 60L) * 1000L
                if (refreshToken.isNotBlank()) {
                    inMemoryRefreshToken = refreshToken
                    secureTokenStore.saveRefreshToken(refreshToken)
                }
                accessToken
            }
        }
    }

    private suspend fun refreshBrowserAccessToken(): String? = withContext(Dispatchers.IO) {
        val refreshToken = inMemoryRefreshToken
            ?: secureTokenStore.getRefreshToken()?.also { inMemoryRefreshToken = it }
            ?: return@withContext null
        val formBody = FormBody.Builder()
            .add("client_id", ANDROID_OAUTH_CLIENT_ID)
            .add("refresh_token", refreshToken)
            .add("grant_type", "refresh_token")
            .build()
        val request = Request.Builder()
            .url("https://oauth2.googleapis.com/token")
            .post(formBody)
            .build()
        runCatching {
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    if (response.code == 400 || response.code == 401) {
                        inMemoryRefreshToken = null
                        secureTokenStore.clear()
                    }
                    return@use null
                }
                val json = JSONObject(response.body?.string().orEmpty())
                val accessToken = json.optString("access_token", "")
                if (accessToken.isBlank()) return@use null
                val expiresInSec = json.optLong("expires_in", 3600L).coerceAtLeast(120L)
                inMemoryAccessToken = accessToken
                inMemoryAccessTokenExpiresAtMs = System.currentTimeMillis() + (expiresInSec - 60L) * 1000L
                accessToken
            }
        }.getOrNull()
    }

    private suspend fun getValidAccessToken(): String {
        val existing = inMemoryAccessToken
        val now = System.currentTimeMillis()
        if (!existing.isNullOrBlank() && (inMemoryAccessTokenExpiresAtMs == 0L || now < inMemoryAccessTokenExpiresAtMs)) {
            return existing
        }
        val refreshed = refreshBrowserAccessToken()
        if (!refreshed.isNullOrBlank()) return refreshed

        return when (val auth = requestGoogleAuthorization(allowBrowserFallback = false, useSavedAccount = true)) {
            is AuthAttemptResult.Authorized -> auth.accessToken
            is AuthAttemptResult.NeedsConsent,
            is AuthAttemptResult.NeedsBrowserAuth ->
                throw NeedsReauthException("Phiên Google đã hết hạn. Vui lòng xác nhận lại tài khoản.")
            is AuthAttemptResult.Error -> throw IllegalStateException(auth.message)
        }
    }

    private fun generateRandomUrlSafeString(byteLength: Int): String {
        val bytes = ByteArray(byteLength)
        SecureRandom().nextBytes(bytes)
        return Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    private fun sha256Base64Url(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(input.toByteArray(Charsets.US_ASCII))
        return Base64.encodeToString(digest, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    suspend fun fetchUserProfile(): Result<Pair<String, String>> = withContext(Dispatchers.IO) {
        runCatching {
            val token = getValidAccessToken()
            val request = Request.Builder()
                .url("https://www.googleapis.com/oauth2/v2/userinfo")
                .header("Authorization", "Bearer $token")
                .get()
                .build()
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    if (response.code == 401) inMemoryAccessToken = null
                    error("Không thể tải thông tin tài khoản Google (${response.code})")
                }
                val json = JSONObject(response.body?.string().orEmpty())
                val email = json.optString("email", "")
                val name = json.optString("name", email.substringBefore("@"))
                saveAccountInfo(name, email)
                name to email
            }
        }
    }

    suspend fun createNewSpreadsheet(
        title: String = "Lịch sử cuộc gọi - Điện Thoại T9"
    ): Result<Triple<String, String, String>> = withContext(Dispatchers.IO) {
        runCatching {
            val token = getValidAccessToken()
            val tabName = "CallHistory"
            val payload = JSONObject().apply {
                put("properties", JSONObject().put("title", title))
                put(
                    "sheets",
                    JSONArray().put(
                        JSONObject().put(
                            "properties",
                            JSONObject().put("title", tabName)
                        )
                    )
                )
            }
            val request = Request.Builder()
                .url("https://sheets.googleapis.com/v4/spreadsheets")
                .header("Authorization", "Bearer $token")
                .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
                .build()

            val (sheetId, actualTitle) = httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    if (response.code == 401) inMemoryAccessToken = null
                    error("Không thể tạo Google Sheet (${response.code})")
                }
                val json = JSONObject(response.body?.string().orEmpty())
                val id = json.getString("spreadsheetId")
                val resolvedTitle = json.optJSONObject("properties")?.optString("title") ?: title
                id to resolvedTitle
            }

            ensureHeaderRow(token, sheetId, tabName)
            saveSpreadsheetInfo(sheetId, actualTitle, tabName)
            MultiDeviceMissedCallNotifier.resetBaseline(context)
            Triple(sheetId, actualTitle, tabName)
        }
    }

    suspend fun connectExistingSpreadsheet(rawInput: String): Result<Triple<String, String, String>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val sheetId = extractSpreadsheetId(rawInput)
                    ?: error("Link hoặc ID Google Sheet không hợp lệ.")
                val token = getValidAccessToken()
                val metaUrl =
                    "https://sheets.googleapis.com/v4/spreadsheets/$sheetId?fields=properties.title,sheets.properties.title"
                val request = Request.Builder()
                    .url(metaUrl)
                    .header("Authorization", "Bearer $token")
                    .get()
                    .build()

                val (title, tabName) = httpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        if (response.code == 401) inMemoryAccessToken = null
                        error("Không thể truy cập Google Sheet này (${response.code}). Kiểm tra quyền chia sẻ.")
                    }
                    val json = JSONObject(response.body?.string().orEmpty())
                    val docTitle = json.optJSONObject("properties")?.optString("title")
                        ?.takeIf { it.isNotBlank() } ?: "Google Sheet"
                    val sheets = json.optJSONArray("sheets")
                    val firstTab = sheets?.optJSONObject(0)
                        ?.optJSONObject("properties")
                        ?.optString("title")
                        ?.takeIf { it.isNotBlank() } ?: "Sheet1"
                    docTitle to firstTab
                }

                ensureHeaderRowIfEmpty(token, sheetId, tabName)
                saveSpreadsheetInfo(sheetId, title, tabName)
                MultiDeviceMissedCallNotifier.resetBaseline(context)
                Triple(sheetId, title, tabName)
            }
        }

    /**
     * Lightweight real-time delta poll: reads only the last few rows of the shared Google Sheet
     * (using [lastKnownSheetEndRow]) so remote missed calls from other devices are detected
     * within seconds using minimal data and battery.
     */
    suspend fun pollNewRemoteCalls(
        settings: SyncSettingsSnapshot
    ): Result<SyncExecutionResult?> = withContext(Dispatchers.IO) {
        syncMutex.withLock {
            runCatching {
                val sheetId = extractSpreadsheetId(settings.spreadsheetId)
                    ?: error("Chưa kết nối Google Sheet.")
                val token = getValidAccessToken()
                val tabName = settings.sheetTabName.ifBlank { "CallHistory" }
                val safeDeviceName = settings.deviceName.ifBlank { defaultDeviceName() }
                val safeDeviceId = settings.deviceId.ifBlank { "dev" }

                val cachedCalls = loadCachedCloudCalls()
                val canUseTailRead = lastKnownSheetId == sheetId &&
                    lastKnownSheetEndRow >= 2 &&
                    cachedCalls.isNotEmpty()

                val combined: List<CloudCallRecord>
                var foundNewRemoteRows = false

                if (canUseTailRead) {
                    // Overlap 4 rows to safely detect deletions/trims while keeping payload tiny
                    val startRow = (lastKnownSheetEndRow - 3).coerceAtLeast(2)
                    val (tailRows, rawCount) = readRowsFrom(token, sheetId, tabName, startRow)

                    if (rawCount == 0 && lastKnownSheetEndRow > 2) {
                        // Sheet was trimmed or cleared externally — do a clean full read
                        val (fullRows, fullCount) = readRowsFrom(token, sheetId, tabName, 2)
                        lastKnownSheetId = sheetId
                        lastKnownSheetEndRow = 1 + fullCount
                        combined = deduplicateCloudRecords(fullRows)
                        foundNewRemoteRows = true
                    } else {
                        val newEndRow = (startRow - 1) + rawCount
                        if (newEndRow > lastKnownSheetEndRow) {
                            lastKnownSheetEndRow = newEndRow
                        }
                        val cachedKeys = HashSet<String>(cachedCalls.size)
                        for (c in cachedCalls) cachedKeys.add(c.syncKey)
                        val genuinelyNew = tailRows.filter { candidate ->
                            candidate.syncKey !in cachedKeys &&
                                !hasFuzzyDuplicateInList(candidate, cachedCalls)
                        }
                        if (genuinelyNew.isEmpty()) {
                            // Fast exit: zero new rows on the sheet -> no disk write or UI churn
                            return@runCatching null
                        }
                        foundNewRemoteRows = true
                        combined = deduplicateCloudRecords(cachedCalls + genuinelyNew)
                    }
                } else {
                    val (fullRows, fullCount) = readRowsFrom(token, sheetId, tabName, 2)
                    lastKnownSheetId = sheetId
                    lastKnownSheetEndRow = 1 + fullCount
                    combined = deduplicateCloudRecords(fullRows)
                    foundNewRemoteRows = true
                }

                if (!foundNewRemoteRows) return@runCatching null

                val now = System.currentTimeMillis()
                saveLastSyncTimestamp(now)
                saveCachedCloudCalls(combined)

                MultiDeviceMissedCallNotifier.processSyncedCloudCalls(
                    context = context,
                    cloudCalls = combined,
                    currentDeviceId = safeDeviceId,
                    currentDeviceName = safeDeviceName
                )

                val event = SyncExecutionResult(
                    uploadedCount = 0,
                    cloudCalls = combined,
                    syncedAt = now
                )
                _cloudSyncEvents.tryEmit(event)
                event
            }
        }
    }

    suspend fun syncBidirectional(
        localCalls: List<CallRecord>,
        settings: SyncSettingsSnapshot
    ): Result<SyncExecutionResult> = withContext(Dispatchers.IO) {
        syncMutex.withLock {
            runCatching {
                val sheetId = extractSpreadsheetId(settings.spreadsheetId)
                    ?: error("Chưa kết nối Google Sheet.")
                val token = getValidAccessToken()
                val tabName = settings.sheetTabName.ifBlank { "CallHistory" }

                // 1. Read all existing rows from the shared Google Sheet
                val (existingRows, rawExistingCount) = readRowsFrom(token, sheetId, tabName, 2)
                val existingKeys = HashSet<String>(existingRows.size)
                for (row in existingRows) {
                    existingKeys.add(row.syncKey)
                }

                // 2. Load persistent local upload registry (protects against Google Sheets
                //    read-after-write lag when multiple sync triggers fire back-to-back)
                val registry = loadUploadedRegistry(sheetId).toMutableList()
                val registryKeys = HashSet<String>(registry.size)
                for (entry in registry) {
                    registryKeys.add(entry.syncKey)
                }

                val safeDeviceName = settings.deviceName.ifBlank { defaultDeviceName() }
                val safeDeviceId = settings.deviceId.ifBlank { "dev" }

                // Existing rows belonging to this device for fuzzy timestamp/number deduplication
                val thisDeviceExisting = existingRows.filter { row ->
                    isRowFromDevice(row, safeDeviceId, safeDeviceName)
                }.toMutableList()

                // 3. Filter out temporary pre-call Room drafts when READ_CALL_LOG is granted so
                //    we only upload authoritative Android CallLog entries (with final timestamp & duration)
                val hasCallLogPerm = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.READ_CALL_LOG
                ) == PackageManager.PERMISSION_GRANTED
                val authoritativeLocalCalls = (if (hasCallLogPerm) {
                    localCalls.filter { it.isFromSystemLog }
                } else {
                    localCalls
                }).filter { isEligibleForGoogleSheetsUpload(it.callType) }

                // 4. Find calls not yet uploaded by this device (exact + canonical fuzzy dedup)
                val dateTimeFmt = SimpleDateFormat("dd/MM/yyyy HH:mm:ss", Locale.getDefault())
                val newJsonRows = JSONArray()
                val newCloudRecords = ArrayList<CloudCallRecord>()
                val newlyUploadedEntries = ArrayList<UploadedRegistryEntry>()

                // Upload in chronological order (oldest first) so the Sheet grows cleanly downward
                val sortedLocal = authoritativeLocalCalls.sortedBy { it.timestamp }
                for (record in sortedLocal) {
                    val normPhone = T9Matcher.normalizePhoneNumber(record.phoneNumber)
                    if (normPhone.isEmpty()) continue
                    val canonicalPhone = canonicalPhoneForDedup(record.phoneNumber)
                    val syncKey = "${safeDeviceId}_${canonicalPhone}_${record.timestamp}_${record.callType.name}"
                    val legacySyncKey = "${safeDeviceId}_${normPhone}_${record.timestamp}_${record.callType.name}"

                    if (existingKeys.contains(syncKey) ||
                        existingKeys.contains(legacySyncKey) ||
                        registryKeys.contains(syncKey) ||
                        registryKeys.contains(legacySyncKey)
                    ) {
                        continue
                    }

                    // Fuzzy dedup against existing sheet rows from this device & recently uploaded calls
                    val duplicatedInSheet = thisDeviceExisting.any { existing ->
                        existing.callType == record.callType &&
                            canonicalPhoneForDedup(existing.phoneNumber) == canonicalPhone &&
                            abs(existing.timestamp - record.timestamp) <= DUPLICATE_WINDOW_MS
                    }
                    if (duplicatedInSheet) continue

                    val duplicatedInRegistry = registry.any { entry ->
                        entry.callType == record.callType.name &&
                            entry.canonicalPhone == canonicalPhone &&
                            abs(entry.timestamp - record.timestamp) <= DUPLICATE_WINDOW_MS
                    }
                    if (duplicatedInRegistry) continue

                    existingKeys.add(syncKey)
                    registryKeys.add(syncKey)
                    val formattedTime = dateTimeFmt.format(Date(record.timestamp))
                    val contactName = record.contactName?.trim().orEmpty()

                    val rowArray = JSONArray().apply {
                        put(syncKey)
                        put(safeDeviceName)
                        put(contactName)
                        put(record.phoneNumber)
                        put(record.callType.name)
                        put(formattedTime)
                        put(record.durationSeconds.toString())
                        put(record.timestamp.toString())
                    }
                    newJsonRows.put(rowArray)

                    val formattedPhone = T9Matcher.formatPhoneNumber(record.phoneNumber)
                    val displaySeed = contactName.ifBlank { formattedPhone }
                    val initial = displaySeed.firstOrNull { it.isLetterOrDigit() }
                        ?.uppercaseChar()?.toString() ?: "#"
                    val newCloud = CloudCallRecord(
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
                    newCloudRecords.add(newCloud)
                    thisDeviceExisting.add(newCloud)
                    val regEntry = UploadedRegistryEntry(
                        syncKey = syncKey,
                        canonicalPhone = canonicalPhone,
                        callType = record.callType.name,
                        timestamp = record.timestamp
                    )
                    registry.add(regEntry)
                    newlyUploadedEntries.add(regEntry)
                }

                // 5. Batch-append only new rows using RAW input option (preserves leading zeros & blocks formula injection)
                if (newJsonRows.length() > 0) {
                    ensureHeaderRowIfEmpty(token, sheetId, tabName)
                    appendRows(token, sheetId, tabName, newJsonRows)
                    // Persist uploaded entries immediately so concurrent/back-to-back syncs never double-append
                    saveUploadedRegistry(sheetId, registry)
                }

                lastKnownSheetId = sheetId
                lastKnownSheetEndRow = 1 + rawExistingCount + newJsonRows.length()

                // 6. Combine existing cloud rows + newly uploaded rows with fuzzy dedup sorted newest-first
                val combined = deduplicateCloudRecords(existingRows + newCloudRecords)

                val now = System.currentTimeMillis()
                saveLastSyncTimestamp(now)
                saveCachedCloudCalls(combined)

                MultiDeviceMissedCallNotifier.processSyncedCloudCalls(
                    context = context,
                    cloudCalls = combined,
                    currentDeviceId = safeDeviceId,
                    currentDeviceName = safeDeviceName
                )

                val result = SyncExecutionResult(
                    uploadedCount = newJsonRows.length(),
                    cloudCalls = combined,
                    syncedAt = now
                )
                _cloudSyncEvents.tryEmit(result)
                result
            }
        }
    }

    private data class UploadedRegistryEntry(
        val syncKey: String,
        val canonicalPhone: String,
        val callType: String,
        val timestamp: Long
    )

    private fun canonicalPhoneForDedup(raw: String): String {
        val norm = T9Matcher.normalizePhoneNumber(raw)
        if (norm.isEmpty()) return ""
        return when {
            norm.startsWith("+84") && norm.length >= 11 -> "0" + norm.substring(3)
            norm.startsWith("84") && norm.length >= 10 -> "0" + norm.substring(2)
            else -> norm
        }
    }

    private fun isRowFromDevice(
        row: CloudCallRecord,
        deviceId: String,
        deviceName: String
    ): Boolean {
        val safeId = deviceId.trim()
        if (safeId.isNotEmpty() && row.syncKey.startsWith("${safeId}_")) {
            return true
        }
        val safeName = deviceName.trim()
        return safeName.isNotEmpty() && row.deviceName.trim().equals(safeName, ignoreCase = true)
    }

    private fun hasFuzzyDuplicateInList(
        candidate: CloudCallRecord,
        existingList: List<CloudCallRecord>
    ): Boolean {
        val candidatePhone = canonicalPhoneForDedup(candidate.phoneNumber)
        val candidateDevice = candidate.deviceName.trim().lowercase(Locale.getDefault())
        return existingList.any { existing ->
            existing.callType == candidate.callType &&
                existing.deviceName.trim().lowercase(Locale.getDefault()) == candidateDevice &&
                canonicalPhoneForDedup(existing.phoneNumber) == candidatePhone &&
                abs(existing.timestamp - candidate.timestamp) <= DUPLICATE_WINDOW_MS
        }
    }

    /**
     * Collapses exact and near-identical duplicate rows (same device, canonical number,
     * call type, within 20s) preferring the record with real duration or resolved contact name.
     */
    private fun deduplicateCloudRecords(records: List<CloudCallRecord>): List<CloudCallRecord> {
        if (records.size <= 1) return records.sortedByDescending { it.timestamp }
        val sorted = records
            .distinctBy { it.syncKey }
            .sortedWith(
                compareByDescending<CloudCallRecord> { it.durationSeconds }
                    .thenByDescending { !it.contactName.isNullOrBlank() }
                    .thenByDescending { it.timestamp }
            )
        val kept = ArrayList<CloudCallRecord>(sorted.size)
        for (rec in sorted) {
            if (!hasFuzzyDuplicateInList(rec, kept)) {
                kept.add(rec)
            }
        }
        return kept.sortedByDescending { it.timestamp }
    }

    private fun loadUploadedRegistry(sheetId: String): List<UploadedRegistryEntry> {
        val prefs = context.applicationContext.getSharedPreferences(UPLOAD_REGISTRY_PREFS, Context.MODE_PRIVATE)
        if (prefs.getString(KEY_REGISTRY_SHEET_ID, "") != sheetId) {
            return emptyList()
        }
        val raw = prefs.getString(KEY_REGISTRY_ENTRIES, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            val list = ArrayList<UploadedRegistryEntry>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val key = obj.optString("k", "")
                val phone = obj.optString("p", "")
                val ct = obj.optString("ct", "")
                val ts = obj.optLong("ts", 0L)
                if (key.isNotBlank() && phone.isNotBlank()) {
                    list.add(UploadedRegistryEntry(key, phone, ct, ts))
                }
            }
            list
        }.getOrDefault(emptyList())
    }

    private fun saveUploadedRegistry(sheetId: String, entries: List<UploadedRegistryEntry>) {
        runCatching {
            val trimmed = entries
                .distinctBy { it.syncKey }
                .sortedByDescending { it.timestamp }
                .take(MAX_REGISTRY_ENTRIES)
            val arr = JSONArray()
            for (e in trimmed) {
                arr.put(
                    JSONObject().apply {
                        put("k", e.syncKey)
                        put("p", e.canonicalPhone)
                        put("ct", e.callType)
                        put("ts", e.timestamp)
                    }
                )
            }
            context.applicationContext
                .getSharedPreferences(UPLOAD_REGISTRY_PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_REGISTRY_SHEET_ID, sheetId)
                .putString(KEY_REGISTRY_ENTRIES, arr.toString())
                .apply()
        }
    }

    private fun clearUploadedRegistry() {
        runCatching {
            context.applicationContext
                .getSharedPreferences(UPLOAD_REGISTRY_PREFS, Context.MODE_PRIVATE)
                .edit()
                .clear()
                .apply()
        }
    }

    private fun ensureHeaderRow(token: String, sheetId: String, tabName: String) {
        val range = encodeRange("'$tabName'!A1:H1")
        val headerValues = JSONArray().put(
            JSONArray().apply {
                put("SyncKey")
                put("Tên thiết bị")
                put("Tên liên hệ")
                put("Số điện thoại")
                put("Loại cuộc gọi")
                put("Thời gian")
                put("Thời lượng (giây)")
                put("Timestamp")
            }
        )
        val body = JSONObject().put("values", headerValues)
        val request = Request.Builder()
            .url("https://sheets.googleapis.com/v4/spreadsheets/$sheetId/values/$range?valueInputOption=RAW")
            .header("Authorization", "Bearer $token")
            .put(body.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()
        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful && response.code == 401) {
                inMemoryAccessToken = null
            }
        }
    }

    private fun ensureHeaderRowIfEmpty(token: String, sheetId: String, tabName: String) {
        val range = encodeRange("'$tabName'!A1:A1")
        val request = Request.Builder()
            .url("https://sheets.googleapis.com/v4/spreadsheets/$sheetId/values/$range")
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        val hasHeader = httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return@use true
            val json = JSONObject(response.body?.string().orEmpty())
            val values = json.optJSONArray("values")
            values != null && values.length() > 0
        }
        if (!hasHeader) {
            ensureHeaderRow(token, sheetId, tabName)
        }
    }

    private fun readRowsFrom(
        token: String,
        sheetId: String,
        tabName: String,
        startRow: Int
    ): Pair<List<CloudCallRecord>, Int> {
        val safeStart = startRow.coerceAtLeast(2)
        val range = encodeRange("'$tabName'!A$safeStart:H")
        val request = Request.Builder()
            .url("https://sheets.googleapis.com/v4/spreadsheets/$sheetId/values/$range")
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        return httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                if (response.code == 401) inMemoryAccessToken = null
                error("Không thể đọc dữ liệu Google Sheet (${response.code})")
            }
            val json = JSONObject(response.body?.string().orEmpty())
            val values = json.optJSONArray("values") ?: return@use (emptyList<CloudCallRecord>() to 0)
            val list = ArrayList<CloudCallRecord>(values.length())

            for (i in 0 until values.length()) {
                val row = values.optJSONArray(i) ?: continue
                val syncKey = row.optString(0, "").trim()
                val deviceName = row.optString(1, "Thiết bị khác").trim().ifEmpty { "Thiết bị khác" }
                val contactName = row.optString(2, "").trim().takeIf { it.isNotBlank() }
                val phoneNumber = row.optString(3, "").trim()
                if (phoneNumber.isEmpty()) continue

                val callTypeRaw = row.optString(4, CallType.OUTGOING.name).trim()
                val callType = parseCallType(callTypeRaw)
                val formattedTime = row.optString(5, "").trim()
                val durationSeconds = row.optString(6, "0").trim().toLongOrNull() ?: 0L
                val timestamp = row.optString(7, "0").trim().toLongOrNull() ?: 0L

                val effectiveKey = syncKey.ifBlank { "${deviceName}_${phoneNumber}_$timestamp" }
                val formattedNumber = T9Matcher.formatPhoneNumber(phoneNumber)
                val seed = contactName ?: formattedNumber
                val initial = seed.firstOrNull { it.isLetterOrDigit() }?.uppercaseChar()?.toString() ?: "#"

                list.add(
                    CloudCallRecord(
                        syncKey = effectiveKey,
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
            list to values.length()
        }
    }

    private fun appendRows(
        token: String,
        sheetId: String,
        tabName: String,
        rows: JSONArray
    ) {
        val range = encodeRange("'$tabName'!A:H")
        val body = JSONObject().put("values", rows)
        val request = Request.Builder()
            .url("https://sheets.googleapis.com/v4/spreadsheets/$sheetId/values/$range:append?valueInputOption=RAW&insertDataOption=INSERT_ROWS")
            .header("Authorization", "Bearer $token")
            .post(body.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()
        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                if (response.code == 401) inMemoryAccessToken = null
                error("Không thể đồng bộ dữ liệu lên Google Sheet (${response.code})")
            }
        }
    }

    private fun parseCallType(raw: String): CallType {
        return runCatching { CallType.valueOf(raw.uppercase(Locale.US)) }
            .getOrElse {
                when (raw.lowercase(Locale.getDefault())) {
                    "gọi đến" -> CallType.INCOMING
                    "cuộc gọi nhỡ", "gọi nhỡ" -> CallType.MISSED
                    "từ chối" -> CallType.REJECTED
                    else -> CallType.OUTGOING
                }
            }
    }

    private fun encodeRange(range: String): String {
        return URLEncoder.encode(range, "UTF-8").replace("+", "%20")
    }
}

private suspend fun <T> Task<T>.awaitResult(): T = suspendCancellableCoroutine { cont ->
    addOnSuccessListener { result ->
        if (cont.isActive) cont.resume(result)
    }
    addOnFailureListener { exc ->
        if (cont.isActive) cont.resumeWithException(exc)
    }
    addOnCanceledListener {
        cont.cancel()
    }
}
