package eu.elraro.babytracker.ui.settings

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import eu.elraro.babytracker.R
import eu.elraro.babytracker.data.remote.ApiError
import eu.elraro.babytracker.data.remote.ApiResult
import eu.elraro.babytracker.data.remote.FamilyDeviceDto
import eu.elraro.babytracker.data.repository.AuthRepository
import eu.elraro.babytracker.ui.common.messageRes
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.Instant
import javax.inject.Inject

/** One signed-in device as the list shows it. */
data class DeviceRow(
    val id: String,
    val name: String,
    val appVersion: String,
    val lastSeen: Instant,
    val isThisPhone: Boolean,
)

data class DevicesUiState(
    val loading: Boolean = true,
    /** This phone first, then the most recently seen. Revoked devices are left out. */
    val devices: List<DeviceRow> = emptyList(),
    /** A device is being signed out. */
    val working: Boolean = false,
    @param:StringRes val error: Int? = null,
)

data class PasswordUiState(
    val saving: Boolean = false,
    @param:StringRes val error: Int? = null,
    /** The server accepted the new password. */
    val done: Boolean = false,
)

/**
 * The account's online-only operations: the family's devices and changing the password.
 * Both need the server; nothing is queued (docs/ARCHITECTURE.md §5).
 */
@HiltViewModel
class AccountViewModel
    @Inject
    constructor(
        private val auth: AuthRepository,
    ) : ViewModel() {
        private val _devices = MutableStateFlow<DevicesUiState?>(null)

        /** null while the device list is closed. */
        val devices: StateFlow<DevicesUiState?> = _devices.asStateFlow()

        private val _password = MutableStateFlow<PasswordUiState?>(null)

        /** null while the password dialog is closed. */
        val password: StateFlow<PasswordUiState?> = _password.asStateFlow()

        fun openDevices() {
            _devices.value = DevicesUiState()
            loadDevices()
        }

        private fun loadDevices() {
            viewModelScope.launch {
                _devices.value =
                    when (val result = auth.devices()) {
                        is ApiResult.Failure -> DevicesUiState(loading = false, error = result.error.messageRes())
                        is ApiResult.Ok ->
                            DevicesUiState(
                                loading = false,
                                devices = rows(result.value.devices, result.value.current),
                            )
                    }
            }
        }

        /** Signs [id] out; for this phone that is signing out, which leaves Settings. */
        fun revoke(id: String) {
            val current = _devices.value ?: return
            _devices.value = current.copy(working = true, error = null)
            viewModelScope.launch {
                when (val result = auth.revokeDevice(id)) {
                    is ApiResult.Failure ->
                        _devices.value = current.copy(working = false, error = result.error.messageRes())
                    is ApiResult.Ok -> loadDevices()
                }
            }
        }

        fun closeDevices() {
            _devices.value = null
        }

        fun openPassword() {
            _password.value = PasswordUiState()
        }

        fun changePassword(
            current: String,
            new: String,
        ) {
            _password.value = PasswordUiState(saving = true)
            viewModelScope.launch {
                _password.value =
                    when (val result = auth.changePassword(current, new)) {
                        is ApiResult.Ok -> PasswordUiState(done = true)
                        is ApiResult.Failure -> PasswordUiState(error = passwordError(result.error))
                    }
            }
        }

        fun closePassword() {
            _password.value = null
        }

        companion object {
            const val MIN_PASSWORD = 10
            const val MAX_PASSWORD = 128

            fun rows(
                devices: List<FamilyDeviceDto>,
                current: String,
            ): List<DeviceRow> =
                devices
                    .filter { it.revokedAt == null }
                    .map {
                        DeviceRow(
                            id = it.id,
                            name = it.name,
                            appVersion = it.appVersion,
                            lastSeen = Instant.parse(it.lastSeenAt),
                            isThisPhone = it.id == current,
                        )
                    }.sortedWith(compareByDescending<DeviceRow> { it.isThisPhone }.thenByDescending { it.lastSeen })

            @StringRes
            fun passwordError(error: ApiError): Int =
                when {
                    error is ApiError.Server && error.code == "invalid_credentials" -> R.string.error_current_password
                    error is ApiError.Server && error.code == "validation_failed" -> R.string.error_password_length
                    else -> error.messageRes()
                }
        }
    }
