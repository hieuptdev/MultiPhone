package com.example.telecom.shizuku

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.ParcelFileDescriptor
import com.example.BuildConfig
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuProvider
import java.io.File

sealed class ShizukuStatus {
    data object NotInstalled : ShizukuStatus()
    data object NotRunning : ShizukuStatus()
    data class NeedsPermission(val shouldOpenManager: Boolean = false) : ShizukuStatus()
    data class Ready(
        val uid: Int,
        val hasTelephonyDevice: Boolean,
        val serviceBound: Boolean
    ) : ShizukuStatus()
}

data class ShizukuPlayResult(
    val success: Boolean,
    val routeLabel: String,
    val errorDetail: String? = null
)

object ShizukuAudioBridge {
    private const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
    private const val SHIZUKU_PERMISSION_REQUEST_CODE = 42071
    private val bridgeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _status = MutableStateFlow<ShizukuStatus>(ShizukuStatus.NotRunning)
    val status: StateFlow<ShizukuStatus> = _status.asStateFlow()

    private val _lastDiagnostic = MutableStateFlow("")
    val lastDiagnostic: StateFlow<String> = _lastDiagnostic.asStateFlow()

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var listenersRegistered = false

    @Volatile
    private var injectorService: IShizukuAudioInjector? = null

    @Volatile
    private var activeUserServiceArgs: Shizuku.UserServiceArgs? = null

    @Volatile
    private var pendingBindDeferred: CompletableDeferred<IShizukuAudioInjector?>? = null

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        appContext?.let { refreshStatus(it) }
    }

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        injectorService = null
        pendingBindDeferred?.complete(null)
        pendingBindDeferred = null
        appContext?.let { refreshStatus(it) }
    }

    private val permissionResultListener =
        Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
            if (requestCode == SHIZUKU_PERMISSION_REQUEST_CODE) {
                val ctx = appContext
                if (ctx != null) {
                    refreshStatus(ctx)
                    if (grantResult == PackageManager.PERMISSION_GRANTED) {
                        bridgeScope.launch {
                            ensureBound(ctx)
                        }
                    }
                }
            }
        }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val connected = if (binder != null && binder.pingBinder()) {
                IShizukuAudioInjector.Stub.asInterface(binder)
            } else {
                null
            }
            injectorService = connected
            pendingBindDeferred?.complete(connected)
            pendingBindDeferred = null

            if (connected != null) {
                val uid = runCatching { connected.processUid }.getOrDefault(-1)
                val hasTelephony = runCatching { connected.hasTelephonyOutputDevice() }.getOrDefault(false)
                _status.value = ShizukuStatus.Ready(
                    uid = uid,
                    hasTelephonyDevice = hasTelephony,
                    serviceBound = true
                )
            } else {
                appContext?.let { refreshStatus(it) }
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            injectorService = null
            pendingBindDeferred?.complete(null)
            pendingBindDeferred = null
            appContext?.let { refreshStatus(it) }
        }
    }

    fun init(context: Context) {
        val ctx = context.applicationContext
        appContext = ctx
        if (!listenersRegistered) {
            synchronized(this) {
                if (!listenersRegistered) {
                    runCatching {
                        Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
                        Shizuku.addBinderDeadListener(binderDeadListener)
                        Shizuku.addRequestPermissionResultListener(permissionResultListener)
                    }
                    listenersRegistered = true
                }
            }
        }
        refreshStatus(ctx)
    }

    fun isShizukuInstalled(context: Context): Boolean {
        return runCatching {
            context.applicationContext.packageManager.getPackageInfo(SHIZUKU_PACKAGE, 0)
            true
        }.getOrDefault(false)
    }

    fun refreshStatus(context: Context): ShizukuStatus {
        val ctx = context.applicationContext
        appContext = ctx

        val installed = isShizukuInstalled(ctx)
        var binderAlive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)

        if (!binderAlive && installed) {
            // Proactively request binder delivery from ShizukuProvider if it hasn't arrived yet
            runCatching { ShizukuProvider.requestBinderForNonProviderProcess(ctx) }
            binderAlive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        }

        if (!binderAlive) {
            injectorService = null
            val next = if (installed) ShizukuStatus.NotRunning else ShizukuStatus.NotInstalled
            _status.value = next
            return next
        }

        val isPreV11 = runCatching { Shizuku.isPreV11() }.getOrDefault(true)
        if (isPreV11) {
            _status.value = ShizukuStatus.NotRunning
            return ShizukuStatus.NotRunning
        }

        val granted = runCatching {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)

        if (!granted) {
            val rationale = runCatching { Shizuku.shouldShowRequestPermissionRationale() }.getOrDefault(false)
            val next = ShizukuStatus.NeedsPermission(shouldOpenManager = rationale)
            _status.value = next
            return next
        }

        val currentService = injectorService
        if (currentService != null && runCatching { currentService.asBinder().pingBinder() }.getOrDefault(false)) {
            val uid = runCatching { currentService.processUid }.getOrDefault(
                runCatching { Shizuku.getUid() }.getOrDefault(2000)
            )
            val hasTelephony = runCatching { currentService.hasTelephonyOutputDevice() }.getOrDefault(false)
            val ready = ShizukuStatus.Ready(
                uid = uid,
                hasTelephonyDevice = hasTelephony,
                serviceBound = true
            )
            _status.value = ready
            return ready
        }

        val uid = runCatching { Shizuku.getUid() }.getOrDefault(2000)
        val readyUnbound = ShizukuStatus.Ready(
            uid = uid,
            hasTelephonyDevice = false,
            serviceBound = false
        )
        _status.value = readyUnbound
        return readyUnbound
    }

    fun requestPermission(context: Context): Boolean {
        init(context)
        val binderAlive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        if (!binderAlive) return false
        return runCatching {
            if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                refreshStatus(context)
                bridgeScope.launch { ensureBound(context) }
                true
            } else if (Shizuku.shouldShowRequestPermissionRationale()) {
                // Previously denied — open Shizuku Manager so user can grant it directly
                openShizukuApp(context)
            } else {
                Shizuku.requestPermission(SHIZUKU_PERMISSION_REQUEST_CODE)
                true
            }
        }.getOrDefault(false)
    }

    fun openShizukuApp(context: Context): Boolean {
        val launchIntent = context.packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE)
            ?: return false
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching {
            context.startActivity(launchIntent)
            true
        }.getOrDefault(false)
    }

    suspend fun ensureBound(context: Context, timeoutMs: Long = 2_500L): IShizukuAudioInjector? =
        withContext(Dispatchers.IO) {
            val ctx = context.applicationContext
            init(ctx)

            val existing = injectorService
            if (existing != null && runCatching { existing.asBinder().pingBinder() }.getOrDefault(false)) {
                return@withContext existing
            }

            val binderAlive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
            val granted = binderAlive && runCatching {
                !Shizuku.isPreV11() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
            }.getOrDefault(false)
            if (!granted) {
                refreshStatus(ctx)
                return@withContext null
            }

            val deferred = CompletableDeferred<IShizukuAudioInjector?>()
            pendingBindDeferred = deferred

            val args = Shizuku.UserServiceArgs(
                ComponentName(ctx, ShizukuAudioInjectorService::class.java)
            )
                .daemon(false)
                .processNameSuffix("shizuku_audio_tx")
                .debuggable(BuildConfig.DEBUG)
                .version(BuildConfig.VERSION_CODE)

            activeUserServiceArgs = args

            val bindRequested = runCatching {
                Shizuku.bindUserService(args, serviceConnection)
                true
            }.getOrDefault(false)

            if (!bindRequested) {
                pendingBindDeferred = null
                return@withContext null
            }

            withTimeoutOrNull(timeoutMs) { deferred.await() }
        }

    suspend fun playDirectToTelephony(
        context: Context,
        audioFilePath: String,
        speed: Float,
        volume: Float
    ): ShizukuPlayResult = withContext(Dispatchers.IO) {
        val file = File(audioFilePath)
        if (!file.exists() || file.length() == 0L) {
            return@withContext ShizukuPlayResult(
                success = false,
                routeLabel = "",
                errorDetail = "Tệp âm thanh không tồn tại"
            )
        }

        val service = ensureBound(context)
            ?: return@withContext ShizukuPlayResult(
                success = false,
                routeLabel = "",
                errorDetail = "Shizuku chưa kết nối hoặc chưa được cấp quyền"
            ).also {
                _lastDiagnostic.value = "Shizuku chưa kết nối — đã dừng phát (tắt hoàn toàn loa ngoài)"
            }

        val pfd = runCatching {
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        }.getOrNull() ?: return@withContext ShizukuPlayResult(
            success = false,
            routeLabel = "",
            errorDetail = "Không mở được luồng tệp âm thanh"
        ).also {
            _lastDiagnostic.value = "Không mở được tệp âm thanh — đã dừng phát"
        }

        try {
            val response = pfd.use { fd ->
                service.playToTelephony(fd, speed, volume)
            }.orEmpty()

            if (response.startsWith("OK:")) {
                val route = response.removePrefix("OK:")
                _lastDiagnostic.value = "Đã phát trực tiếp qua tuyến thoại ($route)"
                ShizukuPlayResult(
                    success = true,
                    routeLabel = route
                )
            } else {
                val remoteInfo = runCatching { service.lastRouteInfo }.getOrNull().orEmpty()
                val detail = remoteInfo.ifBlank {
                    response.removePrefix("ERR:").ifBlank { "Thiết bị không cho phép phát tuyến TYPE_TELEPHONY" }
                }
                _lastDiagnostic.value = "$detail — đã dừng phát (không bật loa ngoài)"
                ShizukuPlayResult(
                    success = false,
                    routeLabel = "",
                    errorDetail = detail
                )
            }
        } catch (t: Throwable) {
            val detail = t.localizedMessage ?: "Lỗi giao tiếp dịch vụ Shizuku"
            _lastDiagnostic.value = "$detail — đã dừng phát (không bật loa ngoài)"
            ShizukuPlayResult(
                success = false,
                routeLabel = "",
                errorDetail = detail
            )
        }
    }

    fun updateLiveSpeed(speed: Float) {
        val service = injectorService ?: return
        runCatching { service.setLiveSpeed(speed) }
    }

    fun updateLiveVolume(volume: Float) {
        val service = injectorService ?: return
        runCatching { service.setLiveVolume(volume) }
    }

    fun stopPlayback() {
        val service = injectorService ?: return
        runCatching { service.stopPlayback() }
    }

    fun isPlaying(): Boolean {
        val service = injectorService ?: return false
        return runCatching { service.isPlaying() }.getOrDefault(false)
    }

    fun getPlaybackState(): Int {
        val service = injectorService ?: return ShizukuAudioInjectorService.STATE_IDLE
        return runCatching { service.playbackState }
            .getOrDefault(ShizukuAudioInjectorService.STATE_IDLE)
    }

    fun resumeIfPaused(): Boolean {
        val service = injectorService ?: return false
        return runCatching { service.resumeIfPaused() }.getOrDefault(false)
    }

    fun getLastRouteInfo(): String {
        val service = injectorService ?: return ""
        return runCatching { service.lastRouteInfo.orEmpty() }.getOrDefault("")
    }

    fun getPlaybackPositionAndDuration(): Pair<Int, Int> {
        val service = injectorService ?: return 0 to 0
        return runCatching {
            val pos = service.currentPositionMs.coerceAtLeast(0)
            val dur = service.durationMs.coerceAtLeast(0)
            pos to dur
        }.getOrDefault(0 to 0)
    }

    fun getProgressFraction(): Float {
        val (pos, dur) = getPlaybackPositionAndDuration()
        if (dur <= 0) return 0f
        return (pos.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
    }

    fun unbind() {
        stopPlayback()
        val args = activeUserServiceArgs
        activeUserServiceArgs = null
        injectorService = null
        if (args != null) {
            runCatching { Shizuku.unbindUserService(args, serviceConnection, true) }
        }
    }
}
