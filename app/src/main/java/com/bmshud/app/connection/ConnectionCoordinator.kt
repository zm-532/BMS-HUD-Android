package com.bmshud.app.connection

import com.bmshud.app.model.AppSettings
import com.bmshud.app.model.ControllerProfile

enum class DeviceRole { BATTERY, CONTROLLER }

data class DeviceBinding(val address: String, val name: String, val enabled: Boolean) {
    fun matches(candidate: String) = address.isNotBlank() && address.equals(candidate, ignoreCase = true)
}

fun AppSettings.binding(role: DeviceRole) = when (role) {
    DeviceRole.BATTERY -> DeviceBinding(lastDeviceAddress, lastDeviceName, resumeConnection)
    DeviceRole.CONTROLLER -> DeviceBinding(controllerLastDeviceAddress, controllerLastDeviceName, resumeControllerConnection)
}

fun AppSettings.withBinding(role: DeviceRole, device: DeviceBinding) = when (role) {
    DeviceRole.BATTERY -> copy(lastDeviceAddress = device.address, lastDeviceName = device.name, resumeConnection = device.enabled)
    DeviceRole.CONTROLLER -> copy(controllerLastDeviceAddress = device.address, controllerLastDeviceName = device.name,
        resumeControllerConnection = device.enabled)
}

fun AppSettings.canRestore(role: DeviceRole) = binding(role).let {
    it.enabled && it.address.isNotBlank() && (role == DeviceRole.BATTERY || controllerProfile != ControllerProfile.NONE)
}

/** One instance per link. All events run on the service's serial dispatcher. */
class ConnectionCoordinator {
    var failures = 0
        private set
    var paused = false
        private set
    var busy = false
        private set
    var waiting = false
        private set
    var candidate: String? = null
        private set

    fun begin(manual: Boolean = false, selected: String? = null): Boolean {
        if (busy || (paused && !manual)) return false
        if (manual) reset()
        busy = true
        waiting = false
        candidate = selected
        return true
    }

    fun validData(binding: DeviceBinding, address: String, name: String): DeviceBinding? {
        cancelWait()
        val selected = candidate ?: return null
        if (!busy || !selected.equals(address, ignoreCase = true)) return null
        candidate = null
        return DeviceBinding(address, name, binding.address.isBlank() || binding.enabled)
    }

    fun failed(eligible: Boolean): Long? {
        if (!busy) return null
        busy = false
        candidate = null
        if (!eligible || paused) return null
        val delay = DELAYS.getOrNull(failures)
        if (delay == null) waiting = true else failures++
        return delay
    }

    fun cancelWait() {
        waiting = false
        failures = 0
    }

    fun reset(pause: Boolean = false) {
        cancelWait()
        candidate = null
        paused = pause
        busy = false
    }

    companion object {
        private val DELAYS = listOf(1_000L, 2_000L, 4_000L, 8_000L, 12_000L, 20_000L)
    }
}
