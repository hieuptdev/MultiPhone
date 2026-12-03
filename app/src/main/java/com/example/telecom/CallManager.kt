package com.example.telecom

import android.graphics.Bitmap
import android.os.Build
import android.telecom.Call
import android.telecom.CallAudioState
import android.telecom.PhoneAccountHandle
import android.telecom.VideoProfile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

object CallManager {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var currentCall: Call? = null
    private var inCallService: DialerInCallService? = null
    private var currentAudioRoute: Int = CallAudioState.ROUTE_EARPIECE
    private var callerPhotoBitmap: Bitmap? = null
    private var callerLookupJob: Job? = null
    private var pendingOutgoingTimeoutJob: Job? = null
    private var hasPendingOutgoingLaunch: Boolean = false
    private var activePreferredSimHandle: PhoneAccountHandle? = null
    private var fullScreenOpenedForCurrentCall: Boolean = false

    private val _callerNumber = MutableStateFlow("")
    val callerNumber: StateFlow<String> = _callerNumber.asStateFlow()

    private val _callerName = MutableStateFlow<String?>(null)
    val callerName: StateFlow<String?> = _callerName.asStateFlow()

    private val _callState = MutableStateFlow(Call.STATE_DISCONNECTED)
    val callState: StateFlow<Int> = _callState.asStateFlow()

    private val _connectedAtMs = MutableStateFlow<Long?>(null)
    val connectedAtMs: StateFlow<Long?> = _connectedAtMs.asStateFlow()

    private val _isMuted = MutableStateFlow(false)
    val isMuted: StateFlow<Boolean> = _isMuted.asStateFlow()

    private val _isSpeakerOn = MutableStateFlow(false)
    val isSpeakerOn: StateFlow<Boolean> = _isSpeakerOn.asStateFlow()

    private val _isOnHold = MutableStateFlow(false)
    val isOnHold: StateFlow<Boolean> = _isOnHold.asStateFlow()

    private val _dtmfDigits = MutableStateFlow("")
    val dtmfDigits: StateFlow<String> = _dtmfDigits.asStateFlow()

    private val callCallback = object : Call.Callback() {
        override fun onStateChanged(call: Call, state: Int) {
            _callState.value = state
            _isOnHold.value = (state == Call.STATE_HOLDING)
            if (state == Call.STATE_SELECT_PHONE_ACCOUNT) {
                val ctx = inCallService
                if (ctx != null) {
                    val handle = activePreferredSimHandle
                        ?: SimManager.getSelectedPhoneAccountHandle(ctx)
                    if (handle != null) {
                        runCatching { call.phoneAccountSelected(handle, false) }
                    }
                }
            }
            if (state == Call.STATE_ACTIVE && _connectedAtMs.value == null) {
                _connectedAtMs.value = System.currentTimeMillis()
            }
            if (state == Call.STATE_DISCONNECTED) {
                _connectedAtMs.value = null
            }

            // Keep the single Google-style notification card & flash alert tightly synced with call state
            val service = inCallService
            if (service != null) {
                if (state == Call.STATE_RINGING) {
                    IncomingCallFlashController.startBlinking(service)
                    AutoAnswerController.onIncomingCallRinging(service, call)
                } else {
                    IncomingCallFlashController.stopBlinking(service)
                }
                when (state) {
                    Call.STATE_ACTIVE -> {
                        AutoAnswerController.onCallBecameActive(service, call)
                        if (fullScreenOpenedForCurrentCall) {
                            IncomingCallNotificationManager.cancelCallNotification(service)
                        } else {
                            // Answered externally (e.g. Bluetooth headset) while user stays in another app:
                            // replace the same single notification ID with a compact ongoing call card.
                            IncomingCallNotificationManager.showOngoingCallCard(
                                context = service,
                                phoneNumber = _callerNumber.value,
                                callerName = _callerName.value,
                                photoBitmap = callerPhotoBitmap,
                                connectedAtMs = _connectedAtMs.value
                            )
                        }
                    }
                    Call.STATE_DISCONNECTING,
                    Call.STATE_DISCONNECTED -> {
                        AutoAnswerController.cancelForCurrentCall(service)
                        IncomingCallNotificationManager.cancelCallNotification(service)
                    }
                    else -> {
                        if (state != Call.STATE_RINGING && fullScreenOpenedForCurrentCall) {
                            IncomingCallNotificationManager.cancelCallNotification(service)
                        }
                    }
                }
            } else if (state != Call.STATE_RINGING) {
                IncomingCallFlashController.stopBlinking(null)
                if (state == Call.STATE_DISCONNECTING || state == Call.STATE_DISCONNECTED) {
                    AutoAnswerController.cancelForCurrentCall(null)
                }
            }

            syncProximitySensor()
        }
    }

    fun hasActiveOrPendingCall(): Boolean {
        return currentCall != null || hasPendingOutgoingLaunch
    }

    /**
     * Pre-populates outgoing call state immediately before launching OngoingCallActivity from
     * the foreground MainActivity so the call screen opens instantaneously even if
     * DialerInCallService was unbound/idle and takes a moment to cold-bind.
     */
    fun prepareOutgoingCall(
        phoneNumber: String,
        contactName: String?,
        preferredSimHandle: PhoneAccountHandle?
    ) {
        if (currentCall != null) return
        pendingOutgoingTimeoutJob?.cancel()
        hasPendingOutgoingLaunch = true
        activePreferredSimHandle = preferredSimHandle
        fullScreenOpenedForCurrentCall = true
        callerPhotoBitmap = null
        _callerNumber.value = phoneNumber
        _callerName.value = contactName?.takeIf { it.isNotBlank() }
        _callState.value = Call.STATE_CONNECTING
        _connectedAtMs.value = null
        _isMuted.value = false
        _isSpeakerOn.value = false
        _isOnHold.value = false
        _dtmfDigits.value = ""

        // Safety watchdog: if Telecom never binds a Call (e.g. airplane mode / invalid number),
        // cleanly close OngoingCallActivity instead of hanging indefinitely.
        pendingOutgoingTimeoutJob = scope.launch {
            delay(6_000L)
            if (currentCall == null && hasPendingOutgoingLaunch) {
                hasPendingOutgoingLaunch = false
                activePreferredSimHandle = null
                fullScreenOpenedForCurrentCall = false
                _callState.value = Call.STATE_DISCONNECTED
            }
        }
    }

    fun cancelPendingOutgoingCall() {
        pendingOutgoingTimeoutJob?.cancel()
        pendingOutgoingTimeoutJob = null
        if (currentCall == null && hasPendingOutgoingLaunch) {
            hasPendingOutgoingLaunch = false
            activePreferredSimHandle = null
            fullScreenOpenedForCurrentCall = false
            _callState.value = Call.STATE_DISCONNECTED
        }
    }

    fun markFullScreenOpened() {
        fullScreenOpenedForCurrentCall = true
        inCallService?.let { IncomingCallNotificationManager.cancelCallNotification(it) }
    }

    fun wasFullScreenOpenedForCurrentCall(): Boolean = fullScreenOpenedForCurrentCall

    fun attachService(service: DialerInCallService?) {
        val previous = inCallService
        inCallService = service
        if (service == null) {
            IncomingCallFlashController.stopBlinking(previous)
            AutoAnswerController.cancelForCurrentCall(previous)
            CallProximityController.release(waitForNoProximity = false)
        } else {
            @Suppress("DEPRECATION")
            service.callAudioState?.let { onAudioStateChanged(it) }
            syncProximitySensor()
        }
    }

    fun detachService(service: DialerInCallService) {
        if (inCallService == service) {
            inCallService = null
            IncomingCallFlashController.stopBlinking(service)
            AutoAnswerController.cancelForCurrentCall(service)
            CallProximityController.release(waitForNoProximity = false)
            // Clear any orphaned call reference if the system destroyed InCallService unexpectedly
            val existing = currentCall
            if (existing != null) {
                @Suppress("DEPRECATION")
                val state = runCatching { existing.state }.getOrDefault(Call.STATE_DISCONNECTED)
                if (state == Call.STATE_DISCONNECTED || service.calls.isEmpty()) {
                    onCallRemoved(existing)
                }
            }
        }
    }

    fun onAudioStateChanged(audioState: CallAudioState) {
        currentAudioRoute = audioState.route
        _isMuted.value = audioState.isMuted
        _isSpeakerOn.value = (audioState.route == CallAudioState.ROUTE_SPEAKER)
        syncProximitySensor()
    }

    fun onCallAdded(call: Call) {
        pendingOutgoingTimeoutJob?.cancel()
        pendingOutgoingTimeoutJob = null
        val wasPreparedOutgoing = hasPendingOutgoingLaunch
        val preparedName = if (wasPreparedOutgoing) _callerName.value else null
        hasPendingOutgoingLaunch = false

        currentCall?.unregisterCallback(callCallback)
        callerLookupJob?.cancel()
        currentCall = call
        @Suppress("DEPRECATION")
        val initialState = call.state
        fullScreenOpenedForCurrentCall = wasPreparedOutgoing && initialState != Call.STATE_RINGING
        callerPhotoBitmap = null

        val number = call.details?.handle?.schemeSpecificPart.orEmpty()
        if (number.isNotBlank()) {
            _callerNumber.value = number
        }

        val telecomName = extractTelecomDisplayName(call) ?: preparedName
        _callerName.value = telecomName

        _callState.value = initialState
        if (initialState == Call.STATE_SELECT_PHONE_ACCOUNT) {
            val ctx = inCallService
            if (ctx != null) {
                val handle = activePreferredSimHandle
                    ?: SimManager.getSelectedPhoneAccountHandle(ctx)
                if (handle != null) {
                    runCatching { call.phoneAccountSelected(handle, false) }
                }
            }
        }
        _connectedAtMs.value = if (initialState == Call.STATE_ACTIVE) System.currentTimeMillis() else null
        @Suppress("DEPRECATION")
        val audioState = inCallService?.callAudioState
        currentAudioRoute = audioState?.route ?: CallAudioState.ROUTE_EARPIECE
        _isMuted.value = audioState?.isMuted ?: false
        _isSpeakerOn.value = (currentAudioRoute == CallAudioState.ROUTE_SPEAKER)
        _isOnHold.value = (initialState == Call.STATE_HOLDING)
        _dtmfDigits.value = ""
        call.registerCallback(callCallback)
        if (initialState == Call.STATE_RINGING) {
            inCallService?.let { service ->
                IncomingCallFlashController.startBlinking(service)
                AutoAnswerController.onIncomingCallRinging(service, call)
            }
        } else {
            IncomingCallFlashController.stopBlinking(inCallService)
            if (initialState == Call.STATE_ACTIVE) {
                inCallService?.let { AutoAnswerController.onCallBecameActive(it, call) }
            }
        }
        syncProximitySensor()

        // Resolve saved contact name & photo asynchronously and update the single card in place
        val ctx = inCallService?.applicationContext
        val lookupNumber = _callerNumber.value
        if (ctx != null && lookupNumber.isNotBlank()) {
            callerLookupJob = scope.launch {
                val resolved = withContext(Dispatchers.IO) {
                    IncomingCallNotificationManager.lookupCallerInfo(
                        context = ctx,
                        phoneNumber = lookupNumber,
                        fallbackName = telecomName
                    )
                }
                if (currentCall != call) return@launch
                _callerName.value = resolved.displayName
                callerPhotoBitmap = resolved.photoBitmap

                val service = inCallService ?: return@launch
                if (!fullScreenOpenedForCurrentCall) {
                    when (_callState.value) {
                        Call.STATE_RINGING -> {
                            IncomingCallNotificationManager.showIncomingCallCard(
                                context = service,
                                phoneNumber = lookupNumber,
                                callerName = resolved.displayName,
                                photoBitmap = resolved.photoBitmap,
                                isUpdate = true
                            )
                        }
                        Call.STATE_ACTIVE -> {
                            IncomingCallNotificationManager.showOngoingCallCard(
                                context = service,
                                phoneNumber = lookupNumber,
                                callerName = resolved.displayName,
                                photoBitmap = resolved.photoBitmap,
                                connectedAtMs = _connectedAtMs.value
                            )
                        }
                    }
                }
            }
        }
    }

    fun onCallRemoved(call: Call) {
        if (currentCall == call) {
            pendingOutgoingTimeoutJob?.cancel()
            pendingOutgoingTimeoutJob = null
            hasPendingOutgoingLaunch = false
            activePreferredSimHandle = null
            callerLookupJob?.cancel()
            callerLookupJob = null
            CallRecorder.stopRecording()
            runCatching { call.unregisterCallback(callCallback) }
            currentCall = null
            callerPhotoBitmap = null
            fullScreenOpenedForCurrentCall = false
            _callerName.value = null
            _callState.value = Call.STATE_DISCONNECTED
            _connectedAtMs.value = null
            _isMuted.value = false
            _isSpeakerOn.value = false
            _isOnHold.value = false
            _dtmfDigits.value = ""
            currentAudioRoute = CallAudioState.ROUTE_EARPIECE
            IncomingCallFlashController.stopBlinking(inCallService)
            AutoAnswerController.cancelForCurrentCall(inCallService)
            inCallService?.let { IncomingCallNotificationManager.cancelCallNotification(it) }
            CallProximityController.release(waitForNoProximity = true)
        }
    }

    fun getActiveCallOrNull(): Call? {
        return currentCall?.takeIf { _callState.value == Call.STATE_ACTIVE }
    }

    fun answer() {
        AutoAnswerController.cancelCountdownOnly()
        currentCall?.answer(VideoProfile.STATE_AUDIO_ONLY)
    }

    fun answerFromAutoAnswer() {
        currentCall?.answer(VideoProfile.STATE_AUDIO_ONLY)
    }

    fun hangup() {
        AutoAnswerController.cancelForCurrentCall(inCallService)
        val call = currentCall
        if (call == null) {
            if (hasPendingOutgoingLaunch) {
                cancelPendingOutgoingCall()
            }
            return
        }
        @Suppress("DEPRECATION")
        if (call.state == Call.STATE_RINGING) {
            call.reject(false, null)
        } else {
            call.disconnect()
        }
    }

    fun setMuted(muted: Boolean) {
        _isMuted.value = muted
        inCallService?.setMuted(muted)
    }

    fun toggleMute() {
        setMuted(!_isMuted.value)
    }

    fun setSpeakerEnabled(enabled: Boolean) {
        _isSpeakerOn.value = enabled
        val route = if (enabled) CallAudioState.ROUTE_SPEAKER else CallAudioState.ROUTE_EARPIECE
        currentAudioRoute = route
        @Suppress("DEPRECATION")
        inCallService?.setAudioRoute(route)
        syncProximitySensor()
    }

    fun toggleSpeaker() {
        setSpeakerEnabled(!_isSpeakerOn.value)
    }

    fun toggleHold() {
        val call = currentCall ?: return
        if (_isOnHold.value) {
            call.unhold()
        } else {
            call.hold()
        }
    }

    fun sendDtmf(digit: Char) {
        if (digit !in '0'..'9' && digit != '*' && digit != '#') return
        _dtmfDigits.value += digit
        val call = currentCall ?: return
        scope.launch {
            runCatching {
                call.playDtmfTone(digit)
                delay(180L)
                call.stopDtmfTone()
            }
        }
    }

    private fun extractTelecomDisplayName(call: Call): String? {
        val details = call.details ?: return null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val contactName = details.contactDisplayName?.trim()
            if (!contactName.isNullOrEmpty()) return contactName
        }
        return details.callerDisplayName?.trim()?.takeIf { it.isNotEmpty() }
    }

    private fun syncProximitySensor() {
        CallProximityController.update(
            context = inCallService,
            callState = _callState.value,
            isSpeakerOn = _isSpeakerOn.value,
            audioRoute = currentAudioRoute
        )
    }
}
