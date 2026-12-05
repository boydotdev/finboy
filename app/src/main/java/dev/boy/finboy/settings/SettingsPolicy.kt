package dev.boy.finboy.settings

import dev.boy.finboy.core.api.EndpointSecurity
import dev.boy.finboy.core.api.Route
import dev.boy.finboy.core.data.AutoDeleteWatched
import dev.boy.finboy.core.data.ThemeMode
import dev.boy.finboy.core.ui.jelly.JellyMotionLevel
import dev.boy.finboy.core.ui.jelly.JellyPerformanceTier
import dev.boy.finboy.downloads.ui.formatBytes
import dev.boy.finboy.player.SUBTITLE_SCALES
import java.util.concurrent.TimeUnit

internal data class SettingsEndpoints(val primaryUrl: String, val directUrl: String?)

internal sealed interface EndpointValidation {
    data class Valid(val endpoints: SettingsEndpoints) : EndpointValidation
    data class Invalid(val message: String) : EndpointValidation
}

internal fun validateEndpoints(primaryUrl: String, directUrl: String): EndpointValidation {
    val primary = try {
        EndpointSecurity.baseUrl(primaryUrl)
    } catch (_: IllegalArgumentException) {
        return EndpointValidation.Invalid("Enter a valid primary HTTPS URL without credentials, a query, or a fragment.")
    }
    if (!EndpointSecurity.allowsPrimary(primary)) {
        return EndpointValidation.Invalid("The primary server URL must use HTTPS, or HTTP on a local network or Tailscale address.")
    }
    val direct = try {
        directUrl.takeIf { it.isNotBlank() }?.let(EndpointSecurity::baseUrl)
    } catch (_: IllegalArgumentException) {
        return EndpointValidation.Invalid("Enter a supported direct URL without credentials, a query, or a fragment.")
    }
    return EndpointValidation.Valid(
        SettingsEndpoints(primary.toString().trimEnd('/'), direct?.toString()?.trimEnd('/')),
    )
}

private const val GIBIBYTE = 1L shl 30
internal val storageCapOptions: List<Long?> = listOf(5 * GIBIBYTE, 10 * GIBIBYTE, 20 * GIBIBYTE, 50 * GIBIBYTE, null)

internal fun storageCapLabel(bytes: Long?): String = when {
    bytes == null -> "Unlimited"
    bytes in storageCapOptions -> "${bytes / GIBIBYTE} GB"
    else -> formatBytes(bytes)
}

internal fun showHevcTip(codec: String?, dismissed: Boolean): Boolean = codec == "h264" && !dismissed

internal fun hevcStatus(codec: String?): String = when (codec) {
    "hevc" -> "Last video transcode used HEVC."
    "h264" -> "Last video transcode used H.264."
    else -> "No video transcode observed yet."
}

internal fun autoDeleteLabel(mode: AutoDeleteWatched): String = when (mode) {
    AutoDeleteWatched.NEVER -> "Off"
    AutoDeleteWatched.IMMEDIATELY -> "Immediate"
    AutoDeleteWatched.AFTER_24_HOURS -> "24 hours"
}

internal fun themeLabel(mode: ThemeMode): String = when (mode) {
    ThemeMode.DARK -> "Dark"
    ThemeMode.LIGHT -> "Light"
    ThemeMode.SYSTEM -> "System"
}

internal val subtitleScaleOptions = SUBTITLE_SCALES.filter { it <= 1.5f }

internal fun subtitleScaleLabel(scale: Float): String = when (scale) {
    0.75f -> "Tiny"
    1f -> "Small"
    1.25f -> "Medium"
    1.5f -> "Large"
    else -> "${scale}×"
}

internal fun latencyLabel(milliseconds: Long): String = "$milliseconds ms"

internal fun updateCheckLabel(checkedAtMs: Long, now: Long = System.currentTimeMillis()): String {
    if (checkedAtMs <= 0) return "Never"
    val minutes = TimeUnit.MILLISECONDS.toMinutes((now - checkedAtMs).coerceAtLeast(0))
    val (count, unit) = when {
        minutes == 0L -> return "Just now"
        minutes < 60 -> minutes to "minute"
        minutes < 1_440 -> minutes / 60 to "hour"
        else -> minutes / 1_440 to "day"
    }
    return "$count $unit${if (count == 1L) "" else "s"} ago"
}

internal fun routeLabel(route: ConnectionRoute): String = when (route) {
    ConnectionRoute.DIRECT -> "Direct"
    ConnectionRoute.REMOTE -> "Remote"
    ConnectionRoute.ERROR -> "Error"
}

internal fun routeLabel(route: Route): String = when (route) {
    Route.DIRECT -> "Direct"
    Route.REMOTE -> "Remote"
    Route.OFFLINE -> "Offline"
}

internal fun diagnosticsRows(
    device: SettingsDiagnostics,
    storage: SettingsStorageState,
    effects: JellyPerformanceTier,
): List<Pair<String, String>> = listOf(
    "Version" to "${device.versionName} (${device.versionCode})",
    "Package" to device.packageName,
    "Device" to device.deviceModel,
    "Android" to "${device.androidRelease} (API ${device.androidApi})",
    "Effects" to effects.name,
    "Route" to routeLabel(device.route),
    "Server" to (device.serverName ?: "—"),
    "Server ID" to (device.serverId ?: "—"),
    "Signed-in account" to (device.accountName ?: "—"),
    "Finboy storage" to formatBytes(storage.finboyBytes),
    "Device free space" to formatBytes(storage.deviceFreeBytes),
    "Device total space" to formatBytes(storage.deviceTotalBytes),
    "Storage cap" to storageCapLabel(storage.capBytes),
)


internal fun motionDetail(level: JellyMotionLevel): String = when (level) {
    JellyMotionLevel.Lively -> "Fin floats, light drifts, and controls spring to the touch"
    JellyMotionLevel.Calm -> "Touch feedback and gentle tilt, with still water"
    JellyMotionLevel.Still -> "No animation"
}
