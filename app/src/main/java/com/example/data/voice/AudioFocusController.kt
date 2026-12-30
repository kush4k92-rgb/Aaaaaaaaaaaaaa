package com.example.data.voice

import android.app.NotificationManager
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

sealed interface AudioFocusEvent {
    data class Lost(val reason: String, val isPermanent: Boolean) : AudioFocusEvent
    data object Gained : AudioFocusEvent
    data class CallActive(val reason: String) : AudioFocusEvent
    data class RouteChanged(val label: String?) : AudioFocusEvent
}

interface AudioFocusController {
    val events: SharedFlow<AudioFocusEvent>
    val hasFocus: StateFlow<Boolean>
    val activeRouteLabel: StateFlow<String?>

    fun isPhoneCallOrRingtoneActive(): Boolean
    fun isDeviceSilentOrDndForSpeech(): Boolean
    fun requestTransientFocus(): Boolean
    fun abandonFocus()
    fun registerDeviceRoutingMonitor()
    fun unregisterDeviceRoutingMonitor()
}

class AndroidAudioFocusController(
    context: Context,
) : AudioFocusController {

    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val notificationManager = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private val _events = MutableSharedFlow<AudioFocusEvent>(extraBufferCapacity = 16)
    override val events: SharedFlow<AudioFocusEvent> = _events.asSharedFlow()

    private val _hasFocus = MutableStateFlow(false)
    override val hasFocus: StateFlow<Boolean> = _hasFocus.asStateFlow()

    private val _activeRouteLabel = MutableStateFlow<String?>(null)
    override val activeRouteLabel: StateFlow<String?> = _activeRouteLabel.asStateFlow()

    private var currentFocusRequest: AudioFocusRequest? = null
    private var deviceCallbackRegistered = false

    private val focusChangeListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        when (focusChange) {
            AudioManager.AUDIOFOCUS_GAIN -> {
                _hasFocus.value = true
                _events.tryEmit(AudioFocusEvent.Gained)
            }
            AudioManager.AUDIOFOCUS_LOSS -> {
                _hasFocus.value = false
                _events.tryEmit(
                    AudioFocusEvent.Lost(
                        reason = "Another app or call took audio focus.",
                        isPermanent = true,
                    ),
                )
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK,
            -> {
                _hasFocus.value = false
                _events.tryEmit(
                    AudioFocusEvent.Lost(
                        reason = "Audio interrupted by another app or call.",
                        isPermanent = false,
                    ),
                )
            }
        }
    }

    private val audioDeviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
            refreshRouteLabel()
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            refreshRouteLabel()
        }
    }

    override fun isPhoneCallOrRingtoneActive(): Boolean {
        val mode = runCatching { audioManager.mode }.getOrDefault(AudioManager.MODE_NORMAL)
        return mode == AudioManager.MODE_RINGTONE ||
            mode == AudioManager.MODE_IN_CALL ||
            mode == AudioManager.MODE_IN_COMMUNICATION
    }

    override fun isDeviceSilentOrDndForSpeech(): Boolean {
        val ringerSilent = runCatching {
            audioManager.ringerMode == AudioManager.RINGER_MODE_SILENT
        }.getOrDefault(false)
        val totalSilenceDnd = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && notificationManager != null) {
            runCatching {
                notificationManager?.currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_NONE
            }.getOrDefault(false)
        } else {
            false
        }
        return ringerSilent || totalSilenceDnd
    }

    override fun requestTransientFocus(): Boolean {
        if (isPhoneCallOrRingtoneActive()) {
            _hasFocus.value = false
            _events.tryEmit(AudioFocusEvent.CallActive("Phone call in progress. Voice audio paused."))
            return false
        }

        val granted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
                .setAudioAttributes(attrs)
                .setAcceptsDelayedFocusGain(false)
                .setWillPauseWhenDucked(true)
                .setOnAudioFocusChangeListener(focusChangeListener, mainHandler)
                .build()
            currentFocusRequest = req
            audioManager.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        } else {
            @Suppress("DEPRECATION")
            audioManager.requestAudioFocus(
                focusChangeListener,
                AudioManager.STREAM_MUSIC,
                AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE,
            ) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }

        _hasFocus.value = granted
        return granted
    }

    override fun abandonFocus() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            currentFocusRequest?.let { req ->
                runCatching { audioManager.abandonAudioFocusRequest(req) }
            }
            currentFocusRequest = null
        } else {
            @Suppress("DEPRECATION")
            runCatching { audioManager.abandonAudioFocus(focusChangeListener) }
        }
        _hasFocus.value = false
    }

    override fun registerDeviceRoutingMonitor() {
        if (deviceCallbackRegistered) return
        runCatching {
            audioManager.registerAudioDeviceCallback(audioDeviceCallback, mainHandler)
            deviceCallbackRegistered = true
            refreshRouteLabel()
        }
    }

    override fun unregisterDeviceRoutingMonitor() {
        if (!deviceCallbackRegistered) return
        runCatching {
            audioManager.unregisterAudioDeviceCallback(audioDeviceCallback)
        }
        deviceCallbackRegistered = false
    }

    private fun refreshRouteLabel() {
        val label = runCatching {
            val outputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            when {
                outputs.any {
                    it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                        it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                        (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && it.type == AudioDeviceInfo.TYPE_BLE_HEADSET)
                } -> "Bluetooth audio"
                outputs.any {
                    it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                        it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                        (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && it.type == AudioDeviceInfo.TYPE_USB_HEADSET)
                } -> "Wired headset"
                else -> "Phone speaker"
            }
        }.getOrNull()
        if (label != _activeRouteLabel.value) {
            _activeRouteLabel.value = label
            _events.tryEmit(AudioFocusEvent.RouteChanged(label))
        }
    }
}
