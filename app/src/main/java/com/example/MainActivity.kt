package com.example

import android.Manifest
import android.app.role.RoleManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.ContactsContract
import android.telecom.Call
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import android.telephony.SubscriptionManager
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Dialpad
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import kotlin.math.abs
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.AppDisplayPreferences
import com.example.data.CallRecord
import com.example.data.CallRepository
import com.example.data.T9MatchResult
import com.example.data.T9Matcher
import com.example.sync.CloudCallRecord
import com.example.sync.GoogleSheetsSyncManager
import com.example.sync.MultiDeviceMissedCallNotifier
import com.example.sync.MultiDeviceSilentSyncScheduler
import com.example.sync.OdooApiManager
import com.example.telecom.CallManager
import com.example.telecom.CallRecorder
import com.example.telecom.OngoingCallActivity
import com.example.telecom.SimManager
import com.example.telecom.shizuku.ShizukuAudioBridge
import com.example.ui.HighRefreshRateHelper
import com.example.ui.components.AppSettingsSheet
import com.example.ui.components.CallDetailSheet
import com.example.ui.components.FullCallHistoryEntry
import com.example.ui.components.FullCallHistorySheet
import com.example.ui.components.GoogleSheetsSyncSheet
import com.example.ui.components.OdooPushDialog
import com.example.ui.components.RecordingsSheet
import com.example.ui.components.SaveContactDialog
import com.example.ui.components.SimPickerDialog
import com.example.ui.components.T9Keypad
import com.example.ui.components.avatarColorFor
import com.example.ui.screens.HistoryScreen
import com.example.ui.theme.Sim1Green
import com.example.ui.theme.SpaceGroteskFontFamily
import com.example.ui.theme.T9DialerTheme
import com.example.viewmodel.CallFilter
import com.example.viewmodel.DialerViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private val dialerViewModel: DialerViewModel by viewModels()
    private var consumedBackKeyForDelete = false
    private var hardwareCallKeyHandler: (() -> Unit)? = null

    fun setHardwareCallKeyHandler(handler: (() -> Unit)?) {
        hardwareCallKeyHandler = handler
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        MultiDeviceSilentSyncScheduler.clearLegacyStatusNotification(this)
        MultiDeviceMissedCallNotifier.ensureNotificationChannel(this)
        ShizukuAudioBridge.init(this)
        handleIncomingDialIntent(intent)
        enableEdgeToEdge()
        HighRefreshRateHelper.applyRefreshRate(
            this,
            AppDisplayPreferences.isHighRefreshRateEnabled(this)
        )
        setContent {
            T9DialerTheme {
                T9DialerApp(viewModel = dialerViewModel)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        ShizukuAudioBridge.refreshStatus(this)
        HighRefreshRateHelper.applyRefreshRate(
            this,
            AppDisplayPreferences.isHighRefreshRateEnabled(this)
        )
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingDialIntent(intent)
    }

    private fun handleIncomingDialIntent(intent: Intent?) {
        if (intent == null) return
        if (intent.getBooleanExtra(MultiDeviceMissedCallNotifier.EXTRA_OPEN_MULTI_DEVICE, false)) {
            intent.removeExtra(MultiDeviceMissedCallNotifier.EXTRA_OPEN_MULTI_DEVICE)
            val targetDevice = intent.getStringExtra(MultiDeviceMissedCallNotifier.EXTRA_FILTER_DEVICE_NAME)
            intent.removeExtra(MultiDeviceMissedCallNotifier.EXTRA_FILTER_DEVICE_NAME)
            dialerViewModel.onClearDigits()
            dialerViewModel.selectFilter(CallFilter.MULTI_DEVICE)
            dialerViewModel.selectDeviceFilter(targetDevice?.takeIf { it.isNotBlank() })
            dialerViewModel.syncWithGoogleSheets(silent = true)
            return
        }
        val data = intent.data ?: return
        if (GoogleSheetsSyncManager.isOAuthCallbackUri(data)) {
            intent.data = null
            dialerViewModel.onGoogleBrowserAuthCallback(data)
            return
        }
        if (data.scheme == "tel") {
            val number = data.schemeSpecificPart.orEmpty()
            if (number.isNotBlank()) {
                dialerViewModel.loadNumberIntoDialer(number)
            }
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val digit = mapKeyEventToT9(keyCode, event)
        if (digit != null) {
            if (event.repeatCount == 0) {
                dialerViewModel.onHardwareKeyPress(digit)
                if (digit == "0") {
                    event.startTracking()
                }
            }
            return true
        }

        when (keyCode) {
            KeyEvent.KEYCODE_SOFT_RIGHT,
            KeyEvent.KEYCODE_DEL -> {
                if (event.repeatCount == 0) {
                    dialerViewModel.onBackspace()
                    event.startTracking()
                }
                return true
            }
            KeyEvent.KEYCODE_BACK -> {
                if (dialerViewModel.dialedDigits.value.isNotEmpty()) {
                    consumedBackKeyForDelete = true
                    if (event.repeatCount == 0) {
                        dialerViewModel.onBackspace()
                        event.startTracking()
                    }
                    return true
                }
            }
            KeyEvent.KEYCODE_CLEAR -> {
                dialerViewModel.onClearDigits()
                return true
            }
            KeyEvent.KEYCODE_DPAD_UP -> {
                if (dialerViewModel.dialedDigits.value.isNotEmpty() && dialerViewModel.t9Matches.value.isNotEmpty()) {
                    dialerViewModel.moveT9SelectionUp()
                    return true
                }
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> {
                if (dialerViewModel.dialedDigits.value.isNotEmpty() && dialerViewModel.t9Matches.value.isNotEmpty()) {
                    dialerViewModel.moveT9SelectionDown()
                    return true
                }
            }
            KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_ENTER -> {
                val activeMatch = dialerViewModel.resolveActiveT9Match()
                if (activeMatch != null) {
                    val handler = hardwareCallKeyHandler
                    if (handler != null) {
                        handler.invoke()
                    } else {
                        launchPhoneCall(activeMatch.phoneNumber, activeMatch.displayName)
                    }
                    return true
                }
            }
            KeyEvent.KEYCODE_DPAD_LEFT -> {
                if (dialerViewModel.dialedDigits.value.isEmpty()) {
                    dialerViewModel.selectPreviousFilter()
                    return true
                }
            }
            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                if (dialerViewModel.dialedDigits.value.isEmpty()) {
                    dialerViewModel.selectNextFilter()
                    return true
                }
            }
            KeyEvent.KEYCODE_CALL -> {
                val handler = hardwareCallKeyHandler
                if (handler != null) {
                    handler.invoke()
                } else {
                    val target = dialerViewModel.resolveCurrentCallTarget()
                    if (target != null) {
                        launchPhoneCall(target.first, target.second)
                    } else {
                        val focused = dialerViewModel.focusedCallTarget.value
                        if (focused != null && focused.phoneNumber.isNotBlank()) {
                            launchPhoneCall(focused.phoneNumber, focused.contactName)
                        }
                    }
                }
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK && consumedBackKeyForDelete) {
            consumedBackKeyForDelete = false
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    override fun onKeyLongPress(keyCode: Int, event: KeyEvent): Boolean {
        return when (keyCode) {
            KeyEvent.KEYCODE_0, KeyEvent.KEYCODE_NUMPAD_0 -> {
                dialerViewModel.replaceLastDigitWithPlus()
                true
            }
            KeyEvent.KEYCODE_SOFT_RIGHT,
            KeyEvent.KEYCODE_DEL -> {
                dialerViewModel.onClearDigits()
                true
            }
            KeyEvent.KEYCODE_BACK -> {
                if (consumedBackKeyForDelete || dialerViewModel.dialedDigits.value.isNotEmpty()) {
                    consumedBackKeyForDelete = true
                    dialerViewModel.onClearDigits()
                    true
                } else {
                    super.onKeyLongPress(keyCode, event)
                }
            }
            else -> super.onKeyLongPress(keyCode, event)
        }
    }

    private fun mapKeyEventToT9(keyCode: Int, event: KeyEvent): String? {
        val byCode = when (keyCode) {
            KeyEvent.KEYCODE_0, KeyEvent.KEYCODE_NUMPAD_0 -> "0"
            KeyEvent.KEYCODE_1, KeyEvent.KEYCODE_NUMPAD_1 -> "1"
            KeyEvent.KEYCODE_2, KeyEvent.KEYCODE_NUMPAD_2 -> "2"
            KeyEvent.KEYCODE_3, KeyEvent.KEYCODE_NUMPAD_3 -> "3"
            KeyEvent.KEYCODE_4, KeyEvent.KEYCODE_NUMPAD_4 -> "4"
            KeyEvent.KEYCODE_5, KeyEvent.KEYCODE_NUMPAD_5 -> "5"
            KeyEvent.KEYCODE_6, KeyEvent.KEYCODE_NUMPAD_6 -> "6"
            KeyEvent.KEYCODE_7, KeyEvent.KEYCODE_NUMPAD_7 -> "7"
            KeyEvent.KEYCODE_8, KeyEvent.KEYCODE_NUMPAD_8 -> "8"
            KeyEvent.KEYCODE_9, KeyEvent.KEYCODE_NUMPAD_9 -> "9"
            KeyEvent.KEYCODE_STAR, KeyEvent.KEYCODE_NUMPAD_MULTIPLY -> "*"
            KeyEvent.KEYCODE_POUND -> "#"
            KeyEvent.KEYCODE_PLUS, KeyEvent.KEYCODE_NUMPAD_ADD -> "+"
            else -> null
        }
        if (byCode != null) return byCode

        val ch = event.unicodeChar.toChar()
        return if (ch in '0'..'9' || ch == '*' || ch == '#' || ch == '+') {
            ch.toString()
        } else {
            null
        }
    }

    private fun launchPhoneCall(number: String, contactName: String?) {
        val cleaned = number.trim()
        if (cleaned.isEmpty()) return
        val hasCallPermission = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.CALL_PHONE
        ) == PackageManager.PERMISSION_GRANTED

        if (!hasCallPermission) {
            requestPermissions(arrayOf(Manifest.permission.CALL_PHONE), 1001)
            return
        }

        placeOutgoingTelecomCall(
            context = this,
            number = cleaned,
            contactName = contactName,
            explicitSimHandle = null,
            onRecordOutgoing = { num, name, simSlot, simLabel ->
                dialerViewModel.recordOutgoingCall(
                    phoneNumber = num,
                    explicitName = name,
                    simSlot = simSlot,
                    simLabel = simLabel
                )
            },
            onClearDigits = dialerViewModel::onClearDigits
        )
    }
}

private data class PendingSimSelectionCall(
    val phoneNumber: String,
    val contactName: String?,
    val preferredSimSlot: Int? = null
)

private sealed interface FullCallHistoryMode {
    data object AllLocalCalls : FullCallHistoryMode
    data class ForLocalNumber(val phoneNumber: String, val displayName: String?) : FullCallHistoryMode
    data class ForCloudNumber(val phoneNumber: String, val displayName: String?) : FullCallHistoryMode
}

@Composable
fun T9DialerApp(
    viewModel: DialerViewModel
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val dialedDigits by viewModel.dialedDigits.collectAsStateWithLifecycle()
    val t9Matches by viewModel.t9Matches.collectAsStateWithLifecycle()
    val selectedT9MatchIndex by viewModel.selectedT9MatchIndex.collectAsStateWithLifecycle()
    val autoT9MatchDismissed by viewModel.autoT9MatchDismissed.collectAsStateWithLifecycle()
    val focusedCallTarget by viewModel.focusedCallTarget.collectAsStateWithLifecycle()
    val activeCallState by CallManager.callState.collectAsStateWithLifecycle()
    val activeCallNumber by CallManager.callerNumber.collectAsStateWithLifecycle()
    val activeCallName by CallManager.callerName.collectAsStateWithLifecycle()
    val historyPagesState by viewModel.historyPagesState.collectAsStateWithLifecycle()
    val resolvedAllCalls by viewModel.resolvedAllCalls.collectAsStateWithLifecycle()
    val googleSyncState by viewModel.googleSyncState.collectAsStateWithLifecycle()
    val selectedFilter by viewModel.selectedFilter.collectAsStateWithLifecycle()
    val selectedCallDetail by viewModel.selectedCallDetail.collectAsStateWithLifecycle()

    var hasSystemPermissions by remember {
        mutableStateOf(hasAllCallingPermissions(context))
    }
    var isDefaultDialer by remember {
        mutableStateOf(isAppDefaultDialer(context))
    }
    val fontScalePercent by AppDisplayPreferences.observeFontScalePercent(context).collectAsStateWithLifecycle()
    val highRefreshRateEnabled by AppDisplayPreferences.observeHighRefreshRate(context).collectAsStateWithLifecycle()
    val flashOnIncomingCallEnabled by AppDisplayPreferences.observeFlashOnIncomingCall(context).collectAsStateWithLifecycle()
    val themeMode by AppDisplayPreferences.observeThemeMode(context).collectAsStateWithLifecycle()
    val themeColorPreset by AppDisplayPreferences.observeThemeColorPreset(context).collectAsStateWithLifecycle()
    val customSeedColorArgb by AppDisplayPreferences.observeCustomSeedColor(context).collectAsStateWithLifecycle()
    val hostActivity = context as? ComponentActivity
    val maxRefreshRateHz = remember(hostActivity) {
        hostActivity?.let { HighRefreshRateHelper.getMaxSupportedRefreshRateHz(it) } ?: 120
    }
    LaunchedEffect(highRefreshRateEnabled, hostActivity) {
        if (hostActivity != null) {
            HighRefreshRateHelper.applyRefreshRate(hostActivity, highRefreshRateEnabled)
        }
    }
    var showRecordingsSheet by remember { mutableStateOf(false) }
    var showGoogleSyncSheet by remember { mutableStateOf(false) }
    var showSettingsSheet by remember { mutableStateOf(false) }
    var showVirtualKeypad by remember { mutableStateOf(false) }
    var availableSims by remember { mutableStateOf<List<com.example.telecom.SimAccountOption>>(emptyList()) }
    var recordings by remember { mutableStateOf<List<com.example.telecom.CallRecordingFile>>(emptyList()) }
    var saveContactDraft by remember { mutableStateOf<Pair<String, String>?>(null) }
    var pendingSaveContact by remember { mutableStateOf<Pair<String, String>?>(null) }
    val odooSettings by OdooApiManager.observeSettings(context).collectAsStateWithLifecycle()
    val multiDeviceMissedNotifEnabled by MultiDeviceMissedCallNotifier.observeEnabled(context).collectAsStateWithLifecycle()
    var odooPushDraft by remember { mutableStateOf<Pair<String, String>?>(null) }
    var isPushingToOdoo by remember { mutableStateOf(false) }
    var odooPushError by remember { mutableStateOf<String?>(null) }
    var selectedCloudCallDetail by remember { mutableStateOf<CloudCallRecord?>(null) }
    var fullHistoryMode by remember { mutableStateOf<FullCallHistoryMode?>(null) }
    var pendingDeleteCallAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    var pendingSimSelectionCall by remember { mutableStateOf<PendingSimSelectionCall?>(null) }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            MultiDeviceMissedCallNotifier.setEnabled(context, true)
            MultiDeviceSilentSyncScheduler.syncState(context)
            scope.launch {
                snackbarHostState.showSnackbar("Đã bật thông báo cuộc gọi nhỡ tức thì đa thiết bị")
            }
        } else {
            scope.launch {
                snackbarHostState.showSnackbar("Cần cấp quyền Thông báo để nhận cảnh báo cuộc gọi nhỡ đa thiết bị")
            }
        }
    }

    // Load SIM metadata asynchronously after first frame and listen for live SIM 1/SIM 2 changes
    LaunchedEffect(Unit) {
        delay(220L)
        availableSims = withContext(Dispatchers.IO) { SimManager.getAvailableSims(context) }
    }

    DisposableEffect(context, hasSystemPermissions) {
        val subManager = context.getSystemService(Context.TELEPHONY_SUBSCRIPTION_SERVICE) as? SubscriptionManager
        val hasReadPhoneState = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_PHONE_STATE
        ) == PackageManager.PERMISSION_GRANTED
        if (subManager != null && hasReadPhoneState) {
            val listener = object : SubscriptionManager.OnSubscriptionsChangedListener() {
                override fun onSubscriptionsChanged() {
                    scope.launch {
                        availableSims = withContext(Dispatchers.IO) { SimManager.getAvailableSims(context) }
                    }
                }
            }
            val registered = runCatching {
                subManager.addOnSubscriptionsChangedListener(listener)
                true
            }.getOrDefault(false)
            onDispose {
                if (registered) {
                    runCatching { subManager.removeOnSubscriptionsChangedListener(listener) }
                }
            }
        } else {
            onDispose {}
        }
    }

    val googleAuthLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        viewModel.onGoogleAuthIntentResult(result.data) { msg ->
            scope.launch { snackbarHostState.showSnackbar(msg) }
        }
    }

    val writeCallLogPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        val pending = pendingDeleteCallAction
        pendingDeleteCallAction = null
        if (granted) {
            pending?.invoke()
        } else {
            scope.launch {
                snackbarHostState.showSnackbar("Cần cấp quyền Chỉnh sửa nhật ký cuộc gọi để xóa số khỏi lịch sử máy")
            }
        }
    }

    fun runWithWriteCallLogPermission(requiresSystemWrite: Boolean, action: () -> Unit) {
        val hasPermission = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.WRITE_CALL_LOG
        ) == PackageManager.PERMISSION_GRANTED
        if (!requiresSystemWrite || hasPermission) {
            action()
        } else {
            pendingDeleteCallAction = action
            writeCallLogPermissionLauncher.launch(Manifest.permission.WRITE_CALL_LOG)
        }
    }

    fun executeSaveContact(name: String, phone: String) {
        viewModel.saveContact(name, phone) { saved ->
            scope.launch {
                if (saved) {
                    snackbarHostState.showSnackbar("Đã lưu \"$name\" vào danh bạ")
                } else {
                    snackbarHostState.showSnackbar("Không thể lưu danh bạ. Thử mở ứng dụng Danh bạ máy.")
                }
            }
        }
    }

    val writeContactsPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        val pending = pendingSaveContact
        pendingSaveContact = null
        if (granted && pending != null) {
            executeSaveContact(pending.first, pending.second)
        } else if (!granted) {
            scope.launch {
                snackbarHostState.showSnackbar("Cần cấp quyền Ghi danh bạ để lưu trực tiếp")
            }
        }
    }

    fun requestSaveContact(name: String, phone: String) {
        val hasWritePermission = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.WRITE_CONTACTS
        ) == PackageManager.PERMISSION_GRANTED
        if (hasWritePermission) {
            executeSaveContact(name, phone)
        } else {
            pendingSaveContact = name to phone
            writeContactsPermissionLauncher.launch(Manifest.permission.WRITE_CONTACTS)
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        hasSystemPermissions = hasAllCallingPermissions(context)
        availableSims = SimManager.getAvailableSims(context)
        viewModel.refreshSystemData()
    }

    // Automatically request missing calling permissions on first launch
    LaunchedEffect(Unit) {
        val missing = getMissingCallingPermissions(context)
        if (missing.isNotEmpty()) {
            permissionLauncher.launch(missing.toTypedArray())
        }
    }

    val defaultDialerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        isDefaultDialer = isAppDefaultDialer(context)
        if (isDefaultDialer) {
            scope.launch {
                snackbarHostState.showSnackbar("Đã đặt Điện Thoại làm ứng dụng gọi mặc định")
            }
        }
    }

    var hasCompletedFirstResume by remember { mutableStateOf(false) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasSystemPermissions = hasAllCallingPermissions(context)
                isDefaultDialer = isAppDefaultDialer(context)
                MultiDeviceSilentSyncScheduler.syncState(context)
                if (hasCompletedFirstResume) {
                    scope.launch {
                        availableSims = withContext(Dispatchers.IO) { SimManager.getAvailableSims(context) }
                    }
                    viewModel.refreshSystemData()
                    viewModel.syncWithGoogleSheets(silent = true, syncAll = false)
                } else {
                    hasCompletedFirstResume = true
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    var pendingCall by remember { mutableStateOf<Triple<String, String?, android.telecom.PhoneAccountHandle?>?>(null) }

    fun executeDirectCall(
        number: String,
        contactName: String?,
        explicitSimHandle: PhoneAccountHandle? = null
    ) {
        val launched = placeOutgoingTelecomCall(
            context = context,
            number = number,
            contactName = contactName,
            explicitSimHandle = explicitSimHandle,
            onRecordOutgoing = { num, name, simSlot, simLabel ->
                viewModel.recordOutgoingCall(
                    phoneNumber = num,
                    explicitName = name,
                    simSlot = simSlot,
                    simLabel = simLabel
                )
            },
            onClearDigits = viewModel::onClearDigits
        )
        if (!launched) {
            scope.launch {
                snackbarHostState.showSnackbar("Không thể thực hiện cuộc gọi trên thiết bị này")
            }
        }
    }

    val callPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        val pending = pendingCall
        pendingCall = null
        if (granted && pending != null) {
            executeDirectCall(pending.first, pending.second, pending.third)
        } else if (!granted) {
            scope.launch {
                snackbarHostState.showSnackbar("Cần cấp quyền Gọi điện để gọi ngay")
            }
        }
    }

    fun placePhoneCall(
        rawNumber: String,
        contactName: String?,
        explicitSimHandle: android.telecom.PhoneAccountHandle? = null
    ) {
        val number = rawNumber.trim()
        if (number.isEmpty()) return

        val hasCallPermission = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CALL_PHONE
        ) == PackageManager.PERMISSION_GRANTED

        if (hasCallPermission) {
            executeDirectCall(number, contactName, explicitSimHandle)
        } else {
            pendingCall = Triple(number, contactName, explicitSimHandle)
            callPermissionLauncher.launch(Manifest.permission.CALL_PHONE)
        }
    }

    fun requestCallWithSimPickerIfNeeded(
        rawNumber: String,
        contactName: String?,
        preferredSimSlot: Int? = null
    ) {
        val number = rawNumber.trim()
        if (number.isEmpty()) return
        val distinctSims = availableSims.distinctBy { it.slotIndex }.sortedBy { it.slotIndex }
        when {
            distinctSims.size >= 2 -> {
                pendingSimSelectionCall = PendingSimSelectionCall(
                    phoneNumber = number,
                    contactName = contactName,
                    preferredSimSlot = preferredSimSlot
                )
            }
            distinctSims.size == 1 -> {
                placePhoneCall(number, contactName, distinctSims.first().handle)
            }
            else -> {
                placePhoneCall(number, contactName, null)
            }
        }
    }

    val mainActivityHost = hostActivity as? MainActivity
    DisposableEffect(
        mainActivityHost,
        dialedDigits,
        t9Matches,
        selectedT9MatchIndex,
        autoT9MatchDismissed,
        focusedCallTarget,
        availableSims,
        pendingSimSelectionCall
    ) {
        mainActivityHost?.setHardwareCallKeyHandler {
            if (pendingSimSelectionCall != null) return@setHardwareCallKeyHandler
            val t9Target = viewModel.resolveCurrentCallTarget(
                digits = dialedDigits,
                matches = t9Matches,
                selectedIndex = selectedT9MatchIndex,
                autoDismissed = autoT9MatchDismissed
            )
            if (t9Target != null) {
                requestCallWithSimPickerIfNeeded(t9Target.first, t9Target.second)
            } else {
                val focused = focusedCallTarget
                if (focused != null && focused.phoneNumber.isNotBlank()) {
                    requestCallWithSimPickerIfNeeded(
                        rawNumber = focused.phoneNumber,
                        contactName = focused.contactName,
                        preferredSimSlot = focused.preferredSimSlot
                    )
                } else {
                    scope.launch {
                        snackbarHostState.showSnackbar("Di chuyển con trỏ chọn số cần gọi hoặc nhập số trên bàn phím")
                    }
                }
            }
        }
        onDispose {
            mainActivityHost?.setHardwareCallKeyHandler(null)
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) }
    ) { innerPadding ->
        val colorScheme = MaterialTheme.colorScheme
        val backgroundBrush = remember(colorScheme.primaryContainer, colorScheme.background) {
            Brush.verticalGradient(
                colorStops = arrayOf(
                    0.0f to colorScheme.primaryContainer.copy(alpha = 0.24f),
                    0.28f to colorScheme.background,
                    1.0f to colorScheme.background
                )
            )
        }
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .background(backgroundBrush)
                .padding(innerPadding)
        ) {
            val isLandscape = maxWidth > maxHeight && maxWidth >= 500.dp
            val isCompactHeight = maxHeight < 480.dp

            val dismissKeypadOnScroll = remember {
                object : NestedScrollConnection {
                    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                        if (
                            source == NestedScrollSource.UserInput &&
                            showVirtualKeypad &&
                            abs(available.y) > 4f
                        ) {
                            showVirtualKeypad = false
                        }
                        return Offset.Zero
                    }
                }
            }

            val activeT9Match = remember(
                dialedDigits,
                t9Matches,
                selectedT9MatchIndex,
                autoT9MatchDismissed
            ) {
                viewModel.resolveActiveT9Match(
                    digits = dialedDigits,
                    matches = t9Matches,
                    selectedIndex = selectedT9MatchIndex,
                    autoDismissed = autoT9MatchDismissed
                )
            }

            val currentKeypadTarget = remember(
                dialedDigits,
                t9Matches,
                selectedT9MatchIndex,
                autoT9MatchDismissed,
                focusedCallTarget
            ) {
                viewModel.resolveCurrentCallTarget(
                    digits = dialedDigits,
                    matches = t9Matches,
                    selectedIndex = selectedT9MatchIndex,
                    autoDismissed = autoT9MatchDismissed
                ) ?: focusedCallTarget?.let { it.phoneNumber to it.contactName }
            }

            val placeCurrentDialedCall: (PhoneAccountHandle?) -> Unit = { simHandle ->
                val target = currentKeypadTarget
                if (target != null) {
                    if (simHandle != null) {
                        placePhoneCall(target.first, target.second, simHandle)
                    } else {
                        requestCallWithSimPickerIfNeeded(
                            rawNumber = target.first,
                            contactName = target.second,
                            preferredSimSlot = if (dialedDigits.isEmpty()) focusedCallTarget?.preferredSimSlot else null
                        )
                    }
                }
            }

            val mainContentPane: @Composable (Modifier) -> Unit = { paneModifier ->
                Column(modifier = paneModifier) {
                    // Instant return banner whenever a live call is active while user is on the dialer menu
                    val hasOngoingCall = activeCallState != Call.STATE_DISCONNECTED
                    AnimatedVisibility(visible = hasOngoingCall) {
                        val bannerCaller = activeCallName?.takeIf { it.isNotBlank() }
                            ?: T9Matcher.formatPhoneNumber(activeCallNumber).ifBlank { "Đang trong cuộc gọi" }
                        Surface(
                            onClick = { openOngoingCallScreen(context) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(
                                    horizontal = if (isLandscape) 12.dp else 16.dp,
                                    vertical = 6.dp
                                )
                                .testTag("return_to_ongoing_call_banner"),
                            shape = RoundedCornerShape(16.dp),
                            color = Sim1Green,
                            contentColor = Color.White,
                            shadowElevation = 3.dp
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Call,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = "Cuộc gọi đang diễn ra • $bannerCaller",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = "Mở lại",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color.White.copy(alpha = 0.92f)
                                )
                            }
                        }
                    }

                    // Active T9 input banner — auto-expands vertically as more characters are entered
                    AnimatedVisibility(visible = dialedDigits.isNotEmpty()) {
                        val digitsScrollState = rememberScrollState()
                        LaunchedEffect(dialedDigits) {
                            digitsScrollState.animateScrollTo(digitsScrollState.maxValue)
                        }
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .animateContentSize(animationSpec = tween(160))
                                .padding(
                                    horizontal = if (isLandscape) 12.dp else 16.dp,
                                    vertical = if (isCompactHeight) 6.dp else 10.dp
                                ),
                            shape = RoundedCornerShape(20.dp),
                            color = MaterialTheme.colorScheme.surface,
                            tonalElevation = 4.dp
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(
                                        horizontal = if (isLandscape) 14.dp else 16.dp,
                                        vertical = if (isCompactHeight) 8.dp else 12.dp
                                    ),
                                verticalArrangement = Arrangement.spacedBy(if (isCompactHeight) 4.dp else 6.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    val formatted = T9Matcher.formatPhoneNumber(dialedDigits)
                                    val (fontSize, lineHeight) = when {
                                        formatted.length > 26 -> (if (isCompactHeight) 18.sp else 20.sp) to (if (isCompactHeight) 22.sp else 26.sp)
                                        formatted.length > 18 -> (if (isCompactHeight) 20.sp else 23.sp) to (if (isCompactHeight) 25.sp else 28.sp)
                                        formatted.length > 12 -> (if (isCompactHeight) 24.sp else 28.sp) to (if (isCompactHeight) 28.sp else 33.sp)
                                        else -> (if (isCompactHeight) 28.sp else 34.sp) to (if (isCompactHeight) 32.sp else 39.sp)
                                    }
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(
                                                min = if (isCompactHeight) 36.dp else 44.dp,
                                                max = if (isCompactHeight) 92.dp else 156.dp
                                            )
                                            .verticalScroll(digitsScrollState)
                                            .padding(end = 4.dp),
                                        contentAlignment = Alignment.CenterStart
                                    ) {
                                        Text(
                                            text = formatted,
                                            fontFamily = SpaceGroteskFontFamily,
                                            fontSize = fontSize,
                                            lineHeight = lineHeight,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            softWrap = true,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .testTag("t9_digits_text")
                                        )
                                    }

                                    IconButton(
                                        onClick = { placeCurrentDialedCall(null) },
                                        modifier = Modifier
                                            .size(48.dp)
                                            .testTag("t9_call_button")
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(40.dp)
                                                .clip(CircleShape)
                                                .background(MaterialTheme.colorScheme.primary),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.Call,
                                                contentDescription = stringResource(R.string.call_action),
                                                tint = MaterialTheme.colorScheme.onPrimary,
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }
                                    }

                                    if (odooSettings.enabled) {
                                        IconButton(
                                            onClick = {
                                                odooPushError = null
                                                val matchedName = t9Matches.firstOrNull {
                                                    T9Matcher.normalizePhoneNumber(it.phoneNumber) ==
                                                        T9Matcher.normalizePhoneNumber(dialedDigits)
                                                }?.displayName.orEmpty()
                                                odooPushDraft = matchedName to dialedDigits
                                            },
                                            modifier = Modifier
                                                .size(48.dp)
                                                .testTag("t9_push_odoo_button")
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(38.dp)
                                                    .clip(CircleShape)
                                                    .background(MaterialTheme.colorScheme.tertiaryContainer),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Filled.CloudUpload,
                                                    contentDescription = "Nhập lên Odoo",
                                                    tint = MaterialTheme.colorScheme.onTertiaryContainer,
                                                    modifier = Modifier.size(20.dp)
                                                )
                                            }
                                        }
                                    }

                                    IconButton(
                                        onClick = {
                                            saveContactDraft = "" to dialedDigits
                                        },
                                        modifier = Modifier
                                            .size(48.dp)
                                            .testTag("t9_save_contact_button")
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(38.dp)
                                                .clip(CircleShape)
                                                .background(MaterialTheme.colorScheme.primaryContainer),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.PersonAdd,
                                                contentDescription = "Lưu vào danh bạ",
                                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }
                                    }

                                    IconButton(
                                        onClick = viewModel::onClearDigits,
                                        modifier = Modifier
                                            .size(48.dp)
                                            .testTag("t9_clear_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Close,
                                            contentDescription = stringResource(R.string.clear_all),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }

                                if (activeT9Match != null) {
                                    val targetDisplay = activeT9Match.displayName?.takeIf { it.isNotBlank() }
                                    val targetPhone = T9Matcher.formatPhoneNumber(activeT9Match.phoneNumber)
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("t9_active_target_banner")
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.Call,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(14.dp)
                                            )
                                            Text(
                                                text = if (targetDisplay != null) {
                                                    "Gọi T9: $targetDisplay • $targetPhone"
                                                } else {
                                                    "Gọi T9: $targetPhone"
                                                },
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f)
                                            )
                                            Box(
                                                modifier = Modifier
                                                    .size(28.dp)
                                                    .clip(CircleShape)
                                                    .clickable { viewModel.dismissAutoT9Match() }
                                                    .testTag("t9_dismiss_auto_target_button"),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Filled.Close,
                                                    contentDescription = "Gọi đúng số đã nhập",
                                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                                    modifier = Modifier.size(14.dp)
                                                )
                                            }
                                        }
                                    }
                                }

                                if (!isCompactHeight) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        if (odooSettings.enabled) {
                                            TextButton(
                                                onClick = {
                                                    odooPushError = null
                                                    val matchedName = t9Matches.firstOrNull {
                                                        T9Matcher.normalizePhoneNumber(it.phoneNumber) ==
                                                            T9Matcher.normalizePhoneNumber(dialedDigits)
                                                    }?.displayName.orEmpty()
                                                    odooPushDraft = matchedName to dialedDigits
                                                },
                                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                                modifier = Modifier.testTag("t9_banner_push_odoo_text_button")
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Filled.CloudUpload,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                                Spacer(modifier = Modifier.width(4.dp))
                                                Text(
                                                    text = "Nhập lên Odoo",
                                                    style = MaterialTheme.typography.labelLarge
                                                )
                                            }
                                        } else {
                                            Text(
                                                text = "Phím phải: Xóa • Giữ: Xóa hết • Gọi: Gọi ngay",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f)
                                            )
                                        }
                                        TextButton(
                                            onClick = { saveContactDraft = "" to dialedDigits },
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                            modifier = Modifier.testTag("t9_banner_save_contact_text_button")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.PersonAdd,
                                                contentDescription = null,
                                                modifier = Modifier.size(15.dp)
                                            )
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text(
                                                text = "Lưu danh bạ",
                                                style = MaterialTheme.typography.labelLarge
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Main content: T9 search matches while typing, or full call history by default
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .then(
                                if (!isLandscape) Modifier.nestedScroll(dismissKeypadOnScroll) else Modifier
                            )
                    ) {
                        if (dialedDigits.isNotEmpty()) {
                            if (t9Matches.isNotEmpty()) {
                                val t9ListState = rememberLazyListState()
                                LaunchedEffect(selectedT9MatchIndex) {
                                    val idx = selectedT9MatchIndex
                                    if (idx != null && idx in t9Matches.indices) {
                                        t9ListState.animateScrollToItem(idx)
                                    }
                                }
                                LazyColumn(
                                    state = t9ListState,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .testTag("t9_matches_list"),
                                    contentPadding = PaddingValues(
                                        start = 16.dp,
                                        end = 16.dp,
                                        top = 6.dp,
                                        bottom = if (!isLandscape && showVirtualKeypad) 340.dp else 88.dp
                                    ),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    itemsIndexed(
                                        items = t9Matches,
                                        key = { _, it -> "${it.phoneNumber}_${it.displayName}" },
                                        contentType = { _, _ -> "t9_match" }
                                    ) { index, match ->
                                        val isActiveTarget = activeT9Match != null &&
                                            activeT9Match.phoneNumber == match.phoneNumber &&
                                            activeT9Match.displayName == match.displayName
                                        HardwareT9MatchRow(
                                            match = match,
                                            isSelected = isActiveTarget,
                                            onFocused = { viewModel.selectT9Match(index) },
                                            onSelect = { viewModel.selectT9Match(index) },
                                            onCall = { requestCallWithSimPickerIfNeeded(match.phoneNumber, match.displayName) }
                                        )
                                    }
                                }
                            } else {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .verticalScroll(rememberScrollState())
                                        .padding(
                                            start = 24.dp,
                                            end = 24.dp,
                                            top = 16.dp,
                                            bottom = if (!isLandscape && showVirtualKeypad) 320.dp else 80.dp
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        Text(
                                            text = "Không có liên hệ khớp T9.\nNhấn phím Gọi để gọi trực tiếp số này.",
                                            style = MaterialTheme.typography.bodyLarge,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            textAlign = TextAlign.Center
                                        )
                                        FilledTonalButton(
                                            onClick = { saveContactDraft = "" to dialedDigits },
                                            shape = RoundedCornerShape(14.dp),
                                            colors = ButtonDefaults.filledTonalButtonColors(
                                                containerColor = MaterialTheme.colorScheme.primaryContainer,
                                                contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                                            ),
                                            modifier = Modifier.testTag("t9_empty_save_contact_button")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.PersonAdd,
                                                contentDescription = null,
                                                modifier = Modifier.size(18.dp)
                                            )
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Text(
                                                text = "Lưu số này vào danh bạ",
                                                style = MaterialTheme.typography.labelLarge
                                            )
                                        }
                                        if (odooSettings.enabled) {
                                            FilledTonalButton(
                                                onClick = {
                                                    odooPushError = null
                                                    odooPushDraft = "" to dialedDigits
                                                },
                                                shape = RoundedCornerShape(14.dp),
                                                colors = ButtonDefaults.filledTonalButtonColors(
                                                    containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                                                    contentColor = MaterialTheme.colorScheme.onTertiaryContainer
                                                ),
                                                modifier = Modifier.testTag("t9_empty_push_odoo_button")
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Filled.CloudUpload,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                                Spacer(modifier = Modifier.width(8.dp))
                                                Text(
                                                    text = "Nhập lên Odoo",
                                                    style = MaterialTheme.typography.labelLarge
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        } else {
                            HistoryScreen(
                                historyPagesState = historyPagesState,
                                googleSyncState = googleSyncState,
                                selectedFilter = selectedFilter,
                                hasSystemPermissions = hasSystemPermissions,
                                isDefaultDialer = isDefaultDialer,
                                onSelectFilter = viewModel::selectFilter,
                                onRequestPermissions = {
                                    val missing = getMissingCallingPermissions(context)
                                    if (missing.isNotEmpty()) {
                                        permissionLauncher.launch(missing.toTypedArray())
                                    }
                                },
                                onRequestDefaultDialer = {
                                    val requestIntent = createDefaultDialerIntent(context)
                                    if (requestIntent != null) {
                                        runCatching {
                                            defaultDialerLauncher.launch(requestIntent)
                                        }.onFailure {
                                            scope.launch {
                                                snackbarHostState.showSnackbar("Thiết bị không hỗ trợ đổi ứng dụng gọi mặc định")
                                            }
                                        }
                                    } else {
                                        scope.launch {
                                            snackbarHostState.showSnackbar("Không thể yêu cầu quyền ứng dụng gọi mặc định")
                                        }
                                    }
                                },
                                onOpenRecordings = {
                                    showRecordingsSheet = true
                                    scope.launch {
                                        recordings = withContext(Dispatchers.IO) { CallRecorder.listRecordings(context) }
                                    }
                                },
                                onOpenGoogleSync = {
                                    showGoogleSyncSheet = true
                                },
                                onOpenSettings = {
                                    showSettingsSheet = true
                                    scope.launch {
                                        recordings = withContext(Dispatchers.IO) { CallRecorder.listRecordings(context) }
                                    }
                                },
                                onSyncGoogleNow = {
                                    viewModel.syncWithGoogleSheets(silent = false, syncAll = true) { msg ->
                                        scope.launch { snackbarHostState.showSnackbar(msg) }
                                    }
                                },
                                onSelectDeviceFilter = viewModel::selectDeviceFilter,
                                onAddContact = {
                                    saveContactDraft = "" to ""
                                },
                                onOpenCallDetail = viewModel::openCallDetail,
                                onSelectContact = { contact ->
                                    viewModel.loadNumberIntoDialer(contact.phoneNumber)
                                    showVirtualKeypad = true
                                },
                                onSaveCloudCallContact = { number, name ->
                                    saveContactDraft = (name.orEmpty()) to number
                                },
                                onCallBack = { number, name, simSlot ->
                                    requestCallWithSimPickerIfNeeded(number, name, simSlot)
                                },
                                onItemFocused = { number, name, simSlot ->
                                    viewModel.setFocusedCallTarget(number, name, simSlot)
                                },
                                odooEnabled = odooSettings.enabled,
                                onPushCloudCallToOdoo = { number, name ->
                                    odooPushError = null
                                    odooPushDraft = name.orEmpty() to number
                                },
                                onOpenCloudCallDetail = { cloudRecord ->
                                    selectedCloudCallDetail = cloudRecord
                                },
                                onOpenFullCallHistory = {
                                    fullHistoryMode = FullCallHistoryMode.AllLocalCalls
                                },
                                compactHeader = isLandscape || isCompactHeight
                            )
                        }
                    }
                }
            }

            if (isLandscape) {
                // Canonical 2-pane landscape layout: left list/input + right compact T9 keypad
                Row(modifier = Modifier.fillMaxSize()) {
                    mainContentPane(
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    )

                    AnimatedVisibility(
                        visible = showVirtualKeypad,
                        enter = expandHorizontally(tween(180)) + fadeIn(tween(150)),
                        exit = shrinkHorizontally(tween(150)) + fadeOut(tween(120))
                    ) {
                        Box(
                            modifier = Modifier
                                .widthIn(min = 264.dp, max = 336.dp)
                                .fillMaxHeight()
                                .padding(top = 8.dp, bottom = 8.dp, end = 12.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            T9Keypad(
                                canCall = currentKeypadTarget != null,
                                hasDigits = dialedDigits.isNotEmpty(),
                                availableSims = availableSims,
                                onKeyPress = viewModel::onKeyPress,
                                onBackspace = viewModel::onBackspace,
                                onClearAll = viewModel::onClearDigits,
                                onCallClick = { placeCurrentDialedCall(null) },
                                onCallWithSim = { simOption -> placeCurrentDialedCall(simOption?.handle) },
                                compact = true,
                                reserveLeftFabSlot = false
                            )
                        }
                    }
                }

                // Bottom-start toggle FAB cleanly anchored in the left pane
                Surface(
                    onClick = { showVirtualKeypad = !showVirtualKeypad },
                    shape = CircleShape,
                    color = if (showVirtualKeypad) {
                        MaterialTheme.colorScheme.secondaryContainer
                    } else {
                        MaterialTheme.colorScheme.primary
                    },
                    contentColor = if (showVirtualKeypad) {
                        MaterialTheme.colorScheme.onSecondaryContainer
                    } else {
                        MaterialTheme.colorScheme.onPrimary
                    },
                    shadowElevation = 6.dp,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(start = 16.dp, bottom = 12.dp)
                        .size(50.dp)
                        .testTag("toggle_virtual_keypad_fab")
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (showVirtualKeypad) {
                                Icons.Filled.KeyboardArrowDown
                            } else {
                                Icons.Filled.Dialpad
                            },
                            contentDescription = if (showVirtualKeypad) "Ẩn bàn phím ảo" else "Mở bàn phím ảo",
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            } else {
                // Portrait layout: full-screen content + bottom GPU-translated keypad overlay
                mainContentPane(Modifier.fillMaxSize())

                AnimatedVisibility(
                    visible = showVirtualKeypad,
                    enter = slideInVertically(animationSpec = tween(190)) { it } + fadeIn(tween(150)),
                    exit = slideOutVertically(animationSpec = tween(160)) { it } + fadeOut(tween(130)),
                    modifier = Modifier.align(Alignment.BottomCenter)
                ) {
                    T9Keypad(
                        canCall = currentKeypadTarget != null,
                        hasDigits = dialedDigits.isNotEmpty(),
                        availableSims = availableSims,
                        onKeyPress = viewModel::onKeyPress,
                        onBackspace = viewModel::onBackspace,
                        onClearAll = viewModel::onClearDigits,
                        onCallClick = { placeCurrentDialedCall(null) },
                        onCallWithSim = { simOption -> placeCurrentDialedCall(simOption?.handle) },
                        compact = isCompactHeight,
                        reserveLeftFabSlot = true
                    )
                }

                // Fixed-position circular toggle button: transparent when open,
                // vivid primary with crisp shadow when closed over history
                Surface(
                    onClick = { showVirtualKeypad = !showVirtualKeypad },
                    shape = CircleShape,
                    color = if (showVirtualKeypad) Color.Transparent else MaterialTheme.colorScheme.primary,
                    contentColor = if (showVirtualKeypad) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onPrimary,
                    shadowElevation = if (showVirtualKeypad) 0.dp else 6.dp,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(
                            start = 20.dp,
                            bottom = if (isCompactHeight) 14.dp else 20.dp
                        )
                        .size(if (isCompactHeight) 48.dp else 54.dp)
                        .testTag("toggle_virtual_keypad_fab")
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (showVirtualKeypad) {
                                Icons.Filled.KeyboardArrowDown
                            } else {
                                Icons.Filled.Dialpad
                            },
                            contentDescription = if (showVirtualKeypad) "Ẩn bàn phím ảo" else "Mở bàn phím ảo",
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
            }
        }

        selectedCallDetail?.let { record ->
            val historyCountForNumber = remember(resolvedAllCalls, record.phoneNumber) {
                resolvedAllCalls.count { CallRepository.numbersMatch(it.phoneNumber, record.phoneNumber) }
            }
            CallDetailSheet(
                record = record,
                showOdooPush = odooSettings.enabled,
                canDelete = true,
                historyCountForNumber = historyCountForNumber,
                availableSims = availableSims,
                onDismiss = viewModel::closeCallDetail,
                onCallBack = {
                    viewModel.closeCallDetail()
                    requestCallWithSimPickerIfNeeded(record.phoneNumber, record.contactName, record.simSlot)
                },
                onCallBackWithSim = { sim ->
                    viewModel.closeCallDetail()
                    placePhoneCall(record.phoneNumber, record.contactName, sim.handle)
                },
                onViewFullHistory = {
                    viewModel.closeCallDetail()
                    fullHistoryMode = FullCallHistoryMode.ForLocalNumber(
                        phoneNumber = record.phoneNumber,
                        displayName = record.contactName
                    )
                },
                onSaveContact = {
                    viewModel.closeCallDetail()
                    saveContactDraft = (record.contactName.orEmpty()) to record.phoneNumber
                },
                onPushToOdoo = {
                    viewModel.closeCallDetail()
                    odooPushError = null
                    odooPushDraft = (record.contactName.orEmpty()) to record.phoneNumber
                },
                onLoadToKeypad = {
                    viewModel.closeCallDetail()
                    viewModel.loadNumberIntoDialer(record.phoneNumber)
                    showVirtualKeypad = true
                },
                onCopyNumber = {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText("Phone Number", record.phoneNumber))
                    viewModel.closeCallDetail()
                    scope.launch {
                        snackbarHostState.showSnackbar("Đã sao chép ${record.phoneNumber}")
                    }
                },
                onDelete = {
                    runWithWriteCallLogPermission(requiresSystemWrite = record.isFromSystemLog) {
                        viewModel.deleteCallRecord(record) { deleted ->
                            scope.launch {
                                snackbarHostState.showSnackbar(
                                    if (deleted) {
                                        "Đã xóa cuộc gọi khỏi lịch sử"
                                    } else {
                                        "Không thể xóa cuộc gọi này khỏi nhật ký máy"
                                    }
                                )
                            }
                        }
                    }
                },
                onDeleteAllForNumber = {
                    runWithWriteCallLogPermission(requiresSystemWrite = true) {
                        viewModel.deleteAllCallsForNumber(record.phoneNumber) { deletedCount ->
                            scope.launch {
                                snackbarHostState.showSnackbar(
                                    if (deletedCount > 0) {
                                        "Đã xóa $deletedCount cuộc gọi của số ${T9Matcher.formatPhoneNumber(record.phoneNumber)}"
                                    } else {
                                        "Không thể xóa lịch sử của số này"
                                    }
                                )
                            }
                        }
                    }
                }
            )
        }

        selectedCloudCallDetail?.let { cloud ->
            val cloudAsRecord = remember(cloud) {
                CallRecord(
                    id = 0L,
                    phoneNumber = cloud.phoneNumber,
                    contactName = cloud.contactName,
                    callType = cloud.callType,
                    timestamp = cloud.timestamp,
                    durationSeconds = cloud.durationSeconds,
                    isFromSystemLog = false
                )
            }
            val cloudCountForNumber = remember(googleSyncState.cloudCalls, cloud.phoneNumber) {
                googleSyncState.cloudCalls.count { CallRepository.numbersMatch(it.phoneNumber, cloud.phoneNumber) }
            }
            CallDetailSheet(
                record = cloudAsRecord,
                showOdooPush = odooSettings.enabled,
                canDelete = false,
                deviceName = cloud.deviceName,
                historyCountForNumber = cloudCountForNumber,
                availableSims = availableSims,
                onDismiss = { selectedCloudCallDetail = null },
                onCallBack = {
                    selectedCloudCallDetail = null
                    requestCallWithSimPickerIfNeeded(cloud.phoneNumber, cloud.contactName)
                },
                onCallBackWithSim = { sim ->
                    selectedCloudCallDetail = null
                    placePhoneCall(cloud.phoneNumber, cloud.contactName, sim.handle)
                },
                onViewFullHistory = {
                    selectedCloudCallDetail = null
                    fullHistoryMode = FullCallHistoryMode.ForCloudNumber(
                        phoneNumber = cloud.phoneNumber,
                        displayName = cloud.contactName
                    )
                },
                onSaveContact = {
                    selectedCloudCallDetail = null
                    saveContactDraft = (cloud.contactName.orEmpty()) to cloud.phoneNumber
                },
                onPushToOdoo = {
                    selectedCloudCallDetail = null
                    odooPushError = null
                    odooPushDraft = (cloud.contactName.orEmpty()) to cloud.phoneNumber
                },
                onLoadToKeypad = {
                    selectedCloudCallDetail = null
                    viewModel.loadNumberIntoDialer(cloud.phoneNumber)
                    showVirtualKeypad = true
                },
                onCopyNumber = {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText("Phone Number", cloud.phoneNumber))
                    selectedCloudCallDetail = null
                    scope.launch {
                        snackbarHostState.showSnackbar("Đã sao chép ${cloud.phoneNumber}")
                    }
                },
                onDelete = {}
            )
        }

        fullHistoryMode?.let { mode ->
            when (mode) {
                FullCallHistoryMode.AllLocalCalls -> {
                    val allEntries = remember(resolvedAllCalls) {
                        resolvedAllCalls.map { rec ->
                            FullCallHistoryEntry(
                                key = "local_${rec.id}_${rec.timestamp}",
                                phoneNumber = rec.phoneNumber,
                                contactName = rec.contactName,
                                callType = rec.callType,
                                timestamp = rec.timestamp,
                                durationSeconds = rec.durationSeconds,
                                simSlot = rec.simSlot,
                                simLabel = rec.simLabel,
                                sourceRecord = rec
                            )
                        }
                    }
                    FullCallHistorySheet(
                        title = "Lịch sử toàn bộ cuộc gọi",
                        subtitle = "Ngày tháng & thời lượng từng cuộc gọi",
                        entries = allEntries,
                        isPerNumberMode = false,
                        onDismiss = { fullHistoryMode = null },
                        onCallBack = { number, name ->
                            fullHistoryMode = null
                            requestCallWithSimPickerIfNeeded(number, name)
                        },
                        onSelectEntry = { entry ->
                            entry.sourceRecord?.let { rec ->
                                fullHistoryMode = null
                                viewModel.openCallDetail(rec)
                            }
                        }
                    )
                }

                is FullCallHistoryMode.ForLocalNumber -> {
                    val numberEntries = remember(resolvedAllCalls, mode.phoneNumber) {
                        resolvedAllCalls
                            .filter { CallRepository.numbersMatch(it.phoneNumber, mode.phoneNumber) }
                            .map { rec ->
                                FullCallHistoryEntry(
                                    key = "local_${rec.id}_${rec.timestamp}",
                                    phoneNumber = rec.phoneNumber,
                                    contactName = rec.contactName,
                                    callType = rec.callType,
                                    timestamp = rec.timestamp,
                                    durationSeconds = rec.durationSeconds,
                                    simSlot = rec.simSlot,
                                    simLabel = rec.simLabel,
                                    sourceRecord = rec
                                )
                            }
                    }
                    val formattedTarget = remember(mode.phoneNumber) {
                        T9Matcher.formatPhoneNumber(mode.phoneNumber)
                    }
                    val headerTitle = mode.displayName?.takeIf { it.isNotBlank() }
                        ?: numberEntries.firstOrNull { !it.contactName.isNullOrBlank() }?.contactName
                        ?: formattedTarget
                    FullCallHistorySheet(
                        title = headerTitle,
                        subtitle = if (headerTitle == formattedTarget) {
                            "Toàn bộ cuộc gọi • Ngày tháng & thời lượng"
                        } else {
                            formattedTarget
                        },
                        entries = numberEntries,
                        isPerNumberMode = true,
                        onDismiss = { fullHistoryMode = null },
                        onCallBack = { number, name ->
                            fullHistoryMode = null
                            requestCallWithSimPickerIfNeeded(number, name)
                        },
                        onDeleteRecord = { rec ->
                            runWithWriteCallLogPermission(requiresSystemWrite = rec.isFromSystemLog) {
                                viewModel.deleteCallRecord(rec) { deleted ->
                                    scope.launch {
                                        snackbarHostState.showSnackbar(
                                            if (deleted) {
                                                "Đã xóa cuộc gọi khỏi lịch sử"
                                            } else {
                                                "Không thể xóa cuộc gọi này khỏi nhật ký máy"
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    )
                }

                is FullCallHistoryMode.ForCloudNumber -> {
                    val cloudEntries = remember(googleSyncState.cloudCalls, mode.phoneNumber) {
                        googleSyncState.cloudCalls
                            .filter { CallRepository.numbersMatch(it.phoneNumber, mode.phoneNumber) }
                            .map { cloud ->
                                FullCallHistoryEntry(
                                    key = "cloud_${cloud.syncKey}",
                                    phoneNumber = cloud.phoneNumber,
                                    contactName = cloud.contactName,
                                    callType = cloud.callType,
                                    timestamp = cloud.timestamp,
                                    durationSeconds = cloud.durationSeconds,
                                    deviceName = cloud.deviceName
                                )
                            }
                    }
                    val formattedTarget = remember(mode.phoneNumber) {
                        T9Matcher.formatPhoneNumber(mode.phoneNumber)
                    }
                    val headerTitle = mode.displayName?.takeIf { it.isNotBlank() }
                        ?: cloudEntries.firstOrNull { !it.contactName.isNullOrBlank() }?.contactName
                        ?: formattedTarget
                    FullCallHistorySheet(
                        title = headerTitle,
                        subtitle = "$formattedTarget • Đa thiết bị",
                        entries = cloudEntries,
                        isPerNumberMode = true,
                        onDismiss = { fullHistoryMode = null },
                        onCallBack = { number, name ->
                            fullHistoryMode = null
                            requestCallWithSimPickerIfNeeded(number, name)
                        }
                    )
                }
            }
        }

        odooPushDraft?.let { (initialName, targetPhone) ->
            OdooPushDialog(
                initialName = initialName,
                phoneNumber = targetPhone,
                apiUrl = odooSettings.apiUrl,
                isSending = isPushingToOdoo,
                errorMessage = odooPushError,
                onDismiss = {
                    if (!isPushingToOdoo) {
                        odooPushDraft = null
                        odooPushError = null
                    }
                },
                onOpenSettings = {
                    odooPushDraft = null
                    odooPushError = null
                    showSettingsSheet = true
                },
                onSubmit = { enteredName, phone ->
                    if (!isPushingToOdoo) {
                        isPushingToOdoo = true
                        odooPushError = null
                        scope.launch {
                            val result = OdooApiManager.pushContact(
                                apiUrl = odooSettings.apiUrl,
                                name = enteredName,
                                phone = phone
                            )
                            isPushingToOdoo = false
                            result.onSuccess { pushRes ->
                                odooPushDraft = null
                                odooPushError = null
                                snackbarHostState.showSnackbar(pushRes.message)
                            }.onFailure { err ->
                                odooPushError = err.localizedMessage ?: "Không thể gửi dữ liệu lên Odoo"
                            }
                        }
                    }
                }
            )
        }

        saveContactDraft?.let { (initialName, initialPhone) ->
            SaveContactDialog(
                initialName = initialName,
                initialPhone = initialPhone,
                onDismiss = { saveContactDraft = null },
                onSaveDirect = { name, phone ->
                    saveContactDraft = null
                    requestSaveContact(name, phone)
                },
                onOpenSystemContacts = { name, phone ->
                    saveContactDraft = null
                    val launched = openSystemInsertContact(context, name, phone)
                    if (!launched) {
                        scope.launch {
                            snackbarHostState.showSnackbar("Không tìm thấy ứng dụng Danh bạ trên thiết bị")
                        }
                    }
                }
            )
        }

        if (showGoogleSyncSheet) {
            GoogleSheetsSyncSheet(
                state = googleSyncState,
                onDismiss = { showGoogleSyncSheet = false },
                onSignInGoogle = {
                    viewModel.startGoogleSignIn(
                        onNeedsConsent = { pendingIntent ->
                            runCatching {
                                googleAuthLauncher.launch(
                                    IntentSenderRequest.Builder(pendingIntent).build()
                                )
                            }.onFailure {
                                scope.launch {
                                    snackbarHostState.showSnackbar("Không thể mở cửa sổ đăng nhập Google")
                                }
                            }
                        },
                        onNeedsBrowserAuth = { authUri ->
                            val launched = runCatching {
                                val browserIntent = Intent(Intent.ACTION_VIEW, authUri).apply {
                                    addCategory(Intent.CATEGORY_BROWSABLE)
                                }
                                context.startActivity(browserIntent)
                                true
                            }.getOrDefault(false)
                            if (launched) {
                                scope.launch {
                                    snackbarHostState.showSnackbar("Đang mở trình duyệt để đăng nhập Google...")
                                }
                            } else {
                                scope.launch {
                                    snackbarHostState.showSnackbar("Không tìm thấy trình duyệt trên thiết bị")
                                }
                            }
                        },
                        onMessage = { msg ->
                            scope.launch { snackbarHostState.showSnackbar(msg) }
                        }
                    )
                },
                onSignInGoogleBrowser = {
                    viewModel.startGoogleBrowserSignIn { authUri ->
                        val launched = runCatching {
                            val browserIntent = Intent(Intent.ACTION_VIEW, authUri).apply {
                                addCategory(Intent.CATEGORY_BROWSABLE)
                            }
                            context.startActivity(browserIntent)
                            true
                        }.getOrDefault(false)
                        if (!launched) {
                            scope.launch {
                                snackbarHostState.showSnackbar("Không tìm thấy trình duyệt trên thiết bị")
                            }
                        }
                    }
                },
                onSignOutGoogle = {
                    viewModel.signOutGoogle { msg ->
                        scope.launch { snackbarHostState.showSnackbar(msg) }
                    }
                },
                onSaveDeviceName = { newName ->
                    viewModel.updateDeviceName(newName) { msg ->
                        scope.launch { snackbarHostState.showSnackbar(msg) }
                    }
                },
                onCreateNewSheet = {
                    viewModel.createNewGoogleSheet { msg ->
                        scope.launch { snackbarHostState.showSnackbar(msg) }
                    }
                },
                onConnectExistingSheet = { rawInput ->
                    viewModel.connectExistingGoogleSheet(rawInput) { msg ->
                        scope.launch { snackbarHostState.showSnackbar(msg) }
                    }
                },
                onToggleAutoSync = viewModel::setAutoSyncEnabled,
                onSyncNow = {
                    viewModel.syncWithGoogleSheets(silent = false, syncAll = true) { msg ->
                        scope.launch { snackbarHostState.showSnackbar(msg) }
                    }
                },
                onCopySheetId = { sheetId ->
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText("Google Sheet ID", sheetId))
                    scope.launch {
                        snackbarHostState.showSnackbar("Đã sao chép ID Google Sheet để dán sang thiết bị khác")
                    }
                },
                onOpenSheetUrl = { url ->
                    if (url.startsWith("https://docs.google.com/spreadsheets/d/")) {
                        runCatching {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                        }.onFailure {
                            scope.launch {
                                snackbarHostState.showSnackbar("Không thể mở trình duyệt Google Sheets")
                            }
                        }
                    }
                }
            )
        }

        if (showRecordingsSheet) {
            RecordingsSheet(
                recordings = recordings,
                onDelete = { item ->
                    CallRecorder.deleteRecording(item.file)
                    recordings = CallRecorder.listRecordings(context)
                    scope.launch {
                        snackbarHostState.showSnackbar("Đã xóa bản ghi âm")
                    }
                },
                onDismiss = { showRecordingsSheet = false }
            )
        }

        if (showSettingsSheet) {
            AppSettingsSheet(
                fontScalePercent = fontScalePercent,
                highRefreshRateEnabled = highRefreshRateEnabled,
                maxRefreshRateHz = maxRefreshRateHz,
                flashOnIncomingCallEnabled = flashOnIncomingCallEnabled,
                themeMode = themeMode,
                themeColorPreset = themeColorPreset,
                customSeedColorArgb = customSeedColorArgb,
                multiDeviceMissedNotifEnabled = multiDeviceMissedNotifEnabled,
                odooSettings = odooSettings,
                googleSyncState = googleSyncState,
                isDefaultDialer = isDefaultDialer,
                recordingsCount = recordings.size,
                onApplyFontScalePercent = { newPercent ->
                    AppDisplayPreferences.setFontScalePercent(context, newPercent)
                },
                onToggleHighRefreshRate = { enabled ->
                    AppDisplayPreferences.setHighRefreshRateEnabled(context, enabled)
                },
                onToggleFlashOnIncomingCall = { enabled ->
                    AppDisplayPreferences.setFlashOnIncomingCallEnabled(context, enabled)
                    if (!enabled) {
                        com.example.telecom.IncomingCallFlashController.stopBlinking(context)
                    }
                },
                onSelectThemeMode = { mode ->
                    AppDisplayPreferences.setThemeMode(context, mode)
                },
                onSelectThemeColorPreset = { preset ->
                    AppDisplayPreferences.setThemeColorPreset(context, preset)
                },
                onUpdateCustomSeedColor = { argb ->
                    AppDisplayPreferences.setCustomSeedColor(context, argb)
                },
                onResetTheme = {
                    AppDisplayPreferences.resetThemeToDefaults(context)
                },
                onToggleMultiDeviceMissedNotif = { enabled ->
                    if (enabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                        ContextCompat.checkSelfPermission(
                            context,
                            Manifest.permission.POST_NOTIFICATIONS
                        ) != PackageManager.PERMISSION_GRANTED
                    ) {
                        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else {
                        MultiDeviceMissedCallNotifier.setEnabled(context, enabled)
                        MultiDeviceSilentSyncScheduler.syncState(context)
                    }
                },
                onToggleOdooEnabled = { enabled ->
                    OdooApiManager.setEnabled(context, enabled)
                },
                onSaveOdooApiUrl = { url ->
                    OdooApiManager.setApiUrl(context, url)
                    scope.launch {
                        snackbarHostState.showSnackbar(
                            if (url.isBlank()) "Đã xóa đường dẫn API Odoo" else "Đã lưu đường dẫn API Odoo"
                        )
                    }
                },
                onOpenGoogleSync = {
                    showSettingsSheet = false
                    showGoogleSyncSheet = true
                },
                onOpenRecordings = {
                    showSettingsSheet = false
                    recordings = CallRecorder.listRecordings(context)
                    showRecordingsSheet = true
                },
                onRequestDefaultDialer = {
                    showSettingsSheet = false
                    val requestIntent = createDefaultDialerIntent(context)
                    if (requestIntent != null) {
                        runCatching {
                            defaultDialerLauncher.launch(requestIntent)
                        }.onFailure {
                            scope.launch {
                                snackbarHostState.showSnackbar("Thiết bị không hỗ trợ đổi ứng dụng gọi mặc định")
                            }
                        }
                    } else {
                        scope.launch {
                            snackbarHostState.showSnackbar("Không thể yêu cầu quyền ứng dụng gọi mặc định")
                        }
                    }
                },
                onDismiss = { showSettingsSheet = false }
            )
        }

        pendingSimSelectionCall?.let { pending ->
            SimPickerDialog(
                phoneNumber = pending.phoneNumber,
                contactName = pending.contactName,
                availableSims = availableSims,
                preferredSimSlot = pending.preferredSimSlot,
                onSelectSim = { selectedSim ->
                    pendingSimSelectionCall = null
                    placePhoneCall(pending.phoneNumber, pending.contactName, selectedSim.handle)
                },
                onDismiss = { pendingSimSelectionCall = null }
            )
        }
    }
}

@Composable
private fun HardwareT9MatchRow(
    match: T9MatchResult,
    isSelected: Boolean = false,
    onFocused: () -> Unit = {},
    onSelect: () -> Unit,
    onCall: () -> Unit
) {
    val title = match.displayName ?: T9Matcher.formatPhoneNumber(match.phoneNumber)
    val avatarColor = avatarColorFor(title)
    val initial = title.firstOrNull { it.isLetterOrDigit() }?.uppercaseChar()?.toString() ?: "#"
    var hasFocus by remember { mutableStateOf(false) }
    val highlighted = isSelected || hasFocus

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .onFocusChanged { focusState ->
                hasFocus = focusState.hasFocus
                if (focusState.hasFocus) {
                    onFocused()
                }
            }
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onSelect),
        color = if (highlighted) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
        } else {
            MaterialTheme.colorScheme.surface.copy(alpha = 0.85f)
        },
        border = if (highlighted) {
            BorderStroke(1.8.dp, MaterialTheme.colorScheme.primary)
        } else {
            null
        },
        shape = RoundedCornerShape(14.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(avatarColor.copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center
            ) {
                if (match.displayName != null) {
                    Text(
                        text = initial,
                        fontFamily = SpaceGroteskFontFamily,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = avatarColor
                    )
                } else {
                    Icon(
                        imageVector = Icons.Filled.Person,
                        contentDescription = null,
                        tint = avatarColor,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    fontFamily = if (match.displayName == null) SpaceGroteskFontFamily else MaterialTheme.typography.titleMedium.fontFamily,
                    fontSize = if (match.displayName == null) 20.sp else 17.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${T9Matcher.formatPhoneNumber(match.phoneNumber)} • ${match.matchReason}",
                    fontFamily = SpaceGroteskFontFamily,
                    fontSize = 15.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            IconButton(
                onClick = onCall,
                modifier = Modifier.size(48.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Filled.Call,
                        contentDescription = stringResource(R.string.call_action),
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

private fun openSystemInsertContact(context: Context, name: String, phone: String): Boolean {
    val intent = Intent(ContactsContract.Intents.Insert.ACTION).apply {
        type = ContactsContract.RawContacts.CONTENT_TYPE
        if (name.isNotBlank()) {
            putExtra(ContactsContract.Intents.Insert.NAME, name)
        }
        if (phone.isNotBlank()) {
            putExtra(ContactsContract.Intents.Insert.PHONE, phone)
        }
    }
    return runCatching {
        context.startActivity(intent)
        true
    }.getOrDefault(false)
}

private fun getAllRequiredCallingPermissions(): List<String> {
    val list = mutableListOf(
        Manifest.permission.CALL_PHONE,
        Manifest.permission.READ_PHONE_STATE,
        Manifest.permission.READ_CALL_LOG,
        Manifest.permission.WRITE_CALL_LOG,
        Manifest.permission.READ_CONTACTS,
        Manifest.permission.WRITE_CONTACTS,
        Manifest.permission.RECORD_AUDIO
    )
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        list.add(Manifest.permission.ANSWER_PHONE_CALLS)
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        list.add(Manifest.permission.POST_NOTIFICATIONS)
    }
    return list
}

private fun getMissingCallingPermissions(context: Context): List<String> {
    return getAllRequiredCallingPermissions().filter { perm ->
        ContextCompat.checkSelfPermission(context, perm) != PackageManager.PERMISSION_GRANTED
    }
}

private fun hasAllCallingPermissions(context: Context): Boolean {
    val corePermissions = listOf(
        Manifest.permission.CALL_PHONE,
        Manifest.permission.READ_PHONE_STATE,
        Manifest.permission.READ_CALL_LOG,
        Manifest.permission.READ_CONTACTS
    )
    return corePermissions.all { perm ->
        ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
    }
}

private fun isAppDefaultDialer(context: Context): Boolean {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val roleManager = context.getSystemService(RoleManager::class.java)
        roleManager?.isRoleHeld(RoleManager.ROLE_DIALER) == true
    } else {
        val telecomManager = context.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
        telecomManager?.defaultDialerPackage == context.packageName
    }
}

private fun openOngoingCallScreen(context: Context) {
    val callUiIntent = Intent(context, OngoingCallActivity::class.java).apply {
        addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_SINGLE_TOP or
                Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
        )
    }
    runCatching { context.startActivity(callUiIntent) }
}

private fun isUssdOrMmiCode(number: String): Boolean {
    val trimmed = number.trim()
    return (trimmed.startsWith("*") || trimmed.startsWith("#")) && trimmed.endsWith("#")
}

private fun placeOutgoingTelecomCall(
    context: Context,
    number: String,
    contactName: String?,
    explicitSimHandle: PhoneAccountHandle?,
    onRecordOutgoing: (String, String?, Int?, String?) -> Unit,
    onClearDigits: () -> Unit
): Boolean {
    val cleaned = number.trim()
    if (cleaned.isEmpty()) return false

    val freshSimHandle = SimManager.resolveFreshPhoneAccountHandle(context, explicitSimHandle)
    val simInfo = SimManager.resolveSimInfoForHandle(context, freshSimHandle)
    onRecordOutgoing(cleaned, contactName, simInfo?.slotNumber, simInfo?.label)
    onClearDigits()

    val isDefault = isAppDefaultDialer(context)
    val shouldOpenCallScreen = isDefault && !isUssdOrMmiCode(cleaned)
    if (shouldOpenCallScreen) {
        CallManager.prepareOutgoingCall(
            phoneNumber = cleaned,
            contactName = contactName,
            preferredSimHandle = freshSimHandle
        )
    }

    val uri = Uri.fromParts("tel", cleaned, null)
    val extras = Bundle().apply {
        if (freshSimHandle != null) {
            putParcelable(TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE, freshSimHandle)
        }
    }
    val telecomManager = context.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
    val placed = runCatching {
        if (telecomManager != null) {
            telecomManager.placeCall(uri, extras)
            true
        } else {
            false
        }
    }.getOrDefault(false)

    val finalSuccess = if (placed) {
        true
    } else {
        val callIntent = Intent(Intent.ACTION_CALL, uri).apply {
            if (freshSimHandle != null) {
                putExtra(TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE, freshSimHandle)
            }
        }
        runCatching {
            context.startActivity(callIntent)
            true
        }.getOrDefault(false)
    }

    if (finalSuccess && shouldOpenCallScreen) {
        // Launch OngoingCallActivity directly from foreground MainActivity so idle/Doze or
        // Android 14+ background activity launch limits on DialerInCallService never leave the user on the menu.
        openOngoingCallScreen(context)
    } else if (!finalSuccess && shouldOpenCallScreen) {
        CallManager.cancelPendingOutgoingCall()
    }

    return finalSuccess
}

private fun createDefaultDialerIntent(context: Context): Intent? {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val roleManager = context.getSystemService(RoleManager::class.java)
        if (roleManager != null && roleManager.isRoleAvailable(RoleManager.ROLE_DIALER)) {
            roleManager.createRequestRoleIntent(RoleManager.ROLE_DIALER)
        } else {
            null
        }
    } else {
        Intent(TelecomManager.ACTION_CHANGE_DEFAULT_DIALER).apply {
            putExtra(TelecomManager.EXTRA_CHANGE_DEFAULT_DIALER_PACKAGE_NAME, context.packageName)
        }
    }
}

