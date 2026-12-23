package com.lensdefine.reader.dat

import android.app.Activity
import android.content.Context
import android.content.Intent
import com.meta.wearable.dat.core.Wearables
import com.meta.wearable.dat.core.types.DeviceIdentifier
import com.meta.wearable.dat.core.types.RegistrationState
import com.meta.wearable.dat.mockdevice.MockDeviceKit
import com.meta.wearable.dat.mockdevice.api.GlassesModel
import com.meta.wearable.dat.mockdevice.api.MockDeviceKitInterface
import com.meta.wearable.dat.mockdevice.api.MockGlasses
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ConnectedDeviceSummary(
    val id: String,
    val name: String,
    val linkState: String,
    val deviceType: String,
)

data class SessionUiState(
    val sdkInitialized: Boolean = false,
    val isDevMode: Boolean = false,
    val registrationState: RegistrationState = RegistrationState.UNAVAILABLE,
    val devices: List<ConnectedDeviceSummary> = emptyList(),
    val mockEnabled: Boolean = false,
    val mockPaired: Boolean = false,
    val serviceRunning: Boolean = false,
    val lastStatusMessage: String = "Not initialized",
)

class WearablesSessionManager(
    private val appContext: Context,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _uiState = MutableStateFlow(SessionUiState())
    val uiState: StateFlow<SessionUiState> = _uiState.asStateFlow()

    private var mockDeviceKit: MockDeviceKitInterface? = null
    private var mockGlasses: MockGlasses? = null

    fun initialize() {
        if (_uiState.value.sdkInitialized) return

        val result = Wearables.initialize(appContext)
        if (result.isSuccess) {
            _uiState.update {
                it.copy(
                    sdkInitialized = true,
                    isDevMode = Wearables.isDevMode,
                    lastStatusMessage = "DAT SDK initialized (devMode=${Wearables.isDevMode})",
                )
            }
            observeWearablesState()
        } else {
            val errorMsg = result.errorOrNull()?.toString()
                ?: result.exceptionOrNull()?.message
                ?: "Unknown initialization error"
            _uiState.update {
                it.copy(
                    sdkInitialized = false,
                    lastStatusMessage = "DAT SDK init failed: $errorMsg",
                )
            }
        }
    }

    private fun observeWearablesState() {
        scope.launch {
            Wearables.registrationState.collect { regState ->
                _uiState.update { it.copy(registrationState = regState) }
            }
        }

        scope.launch {
            Wearables.devices.collect { deviceIds ->
                val summaries = deviceIds.map { id -> buildDeviceSummary(id) }
                _uiState.update { it.copy(devices = summaries) }
            }
        }

        scope.launch {
            Wearables.registrationErrorStream.collect { error ->
                _uiState.update {
                    it.copy(lastStatusMessage = "Registration error: $error")
                }
            }
        }
    }

    private fun buildDeviceSummary(id: DeviceIdentifier): ConnectedDeviceSummary {
        val metadata = Wearables.devicesMetadata[id]?.value
        return ConnectedDeviceSummary(
            id = id.toString(),
            name = metadata?.name ?: "Wearable Device",
            linkState = metadata?.linkState?.name ?: "UNKNOWN",
            deviceType = metadata?.deviceType?.name ?: "UNKNOWN",
        )
    }

    fun startRegistration(activity: Activity) {
        if (!_uiState.value.sdkInitialized) {
            updateStatus("Initialize DAT SDK before registering.")
            return
        }
        Wearables.startRegistration(activity)
        updateStatus("Started Meta Wearables registration flow.")
    }

    fun startUnregistration(activity: Activity) {
        if (!_uiState.value.sdkInitialized) return
        Wearables.startUnregistration(activity)
        updateStatus("Started unregistration flow.")
    }

    fun handleCallbackIntent(intent: Intent?) {
        if (intent == null || !_uiState.value.sdkInitialized) return
        val result = Wearables.handleIntent(intent) { request ->
            updateStatus("Handled DAT callback: $request")
        }
        if (result.isFailure) {
            val error = result.errorOrNull()?.toString() ?: result.exceptionOrNull()?.message
            updateStatus("Callback intent error: $error")
        }
    }

    fun enableMockRayBanDisplay() {
        val kit = mockDeviceKit ?: MockDeviceKit.getInstance(appContext).also {
            mockDeviceKit = it
        }
        if (!kit.isEnabled) {
            kit.enable()
        }
        kit.setRegistrationResult(true)

        val pairResult = kit.pairGlasses(GlassesModel.META_RAYBAN_DISPLAY)
        val glasses = pairResult.getOrNull()
        if (glasses != null) {
            mockGlasses = glasses
            glasses.powerOn()
            glasses.unfold()
            glasses.don()
            _uiState.update {
                it.copy(
                    mockEnabled = true,
                    mockPaired = true,
                    lastStatusMessage = "Mock Meta Ray-Ban Display paired, powered on, unfolded & donned.",
                )
            }
        } else {
            val err = pairResult.errorOrNull()?.toString() ?: pairResult.exceptionOrNull()?.message
            _uiState.update {
                it.copy(
                    mockEnabled = kit.isEnabled,
                    mockPaired = false,
                    lastStatusMessage = "Mock pair failed: $err",
                )
            }
        }
    }

    fun disableMockDevice() {
        val kit = mockDeviceKit ?: return
        mockGlasses?.let { glasses ->
            glasses.doff()
            glasses.powerOff()
            kit.unpairDevice(glasses)
        }
        mockGlasses = null
        kit.disable()
        _uiState.update {
            it.copy(
                mockEnabled = false,
                mockPaired = false,
                lastStatusMessage = "MockDeviceKit disabled.",
            )
        }
    }

    fun setServiceRunning(running: Boolean) {
        _uiState.update {
            it.copy(
                serviceRunning = running,
                lastStatusMessage = if (running) {
                    "Foreground service running (locked-phone ready)."
                } else {
                    "Foreground service stopped."
                },
            )
        }
    }

    private fun updateStatus(message: String) {
        _uiState.update { it.copy(lastStatusMessage = message) }
    }
}
