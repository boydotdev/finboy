package dev.boy.finboy.settings

import dev.boy.finboy.core.api.JellyfinJson
import dev.boy.finboy.core.api.Route
import dev.boy.finboy.core.data.AppSettings
import dev.boy.finboy.core.ui.jelly.JellyMotionLevel
import dev.boy.finboy.core.ui.jelly.JellyPerformanceTier
import dev.boy.finboy.core.data.AutoDeleteWatched
import dev.boy.finboy.core.data.StreamingQuality
import dev.boy.finboy.core.data.ThemeMode
import dev.boy.finboy.player.StreamQuality
import dev.boy.finboy.player.toStreamQuality
import dev.boy.finboy.player.SUBTITLE_SCALES
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsPolicyTest {
    @Test fun validEndpointsAreNormalizedAndBlankDirectBecomesNull() {
        assertEquals(
            EndpointValidation.Valid(SettingsEndpoints("https://media.example/jellyfin", null)),
            validateEndpoints("  https://MEDIA.example:443/jellyfin/  ", "  "),
        )
        for (direct in listOf("http://127.0.0.1:8096", "http://100.101.102.103:8096", "http://192.168.1.20:8096", "https://local.example")) {
            assertEquals(
                EndpointValidation.Valid(SettingsEndpoints("https://media.example", direct)),
                validateEndpoints("https://media.example/", " $direct/ "),
            )
        }
    }

    @Test fun rejectsUnsupportedProtocolsCredentialsQueriesAndFragmentsWithoutEchoingInput() {
        val primary = "https://media.example"
        for (invalid in listOf(
            "http://media.example",
            "https://fixture-user:fixture-secret@media.example",
            "https://media.example?token=fixture-secret",
            "https://media.example#fixture-secret",
            "media.example",
        )) {
            val result = validateEndpoints(invalid, "") as EndpointValidation.Invalid
            assertFalse(result.message.contains(invalid))
            assertFalse(result.message.contains("fixture-secret"))
        }
        for (invalid in listOf("http://media.example", "http://fixture-user:fixture-secret@localhost", "$primary?x=y", "$primary#hash")) {
            val result = validateEndpoints(primary, invalid) as EndpointValidation.Invalid
            assertFalse(result.message.contains(invalid))
            assertFalse(result.message.contains("fixture-secret"))
        }
        assertTrue(validateEndpoints("http://media.example:8096", "") is EndpointValidation.Invalid)
        assertTrue(validateEndpoints("http://8.8.8.8:8096", "") is EndpointValidation.Invalid)
        assertTrue(validateEndpoints("http://192.168.1.20:8096", "") is EndpointValidation.Valid)
    }

    @Test fun labelsPreserveStorageCapsAndPlaybackChoices() {
        assertEquals(listOf(5L shl 30, 10L shl 30, 20L shl 30, 50L shl 30, null), storageCapOptions)
        assertEquals(listOf("5 GB", "10 GB", "20 GB", "50 GB", "Unlimited"), storageCapOptions.map(::storageCapLabel))
        assertEquals(listOf("Off", "Immediate", "24 hours"), AutoDeleteWatched.entries.map(::autoDeleteLabel))
        assertEquals(listOf("System", "Dark", "Light"), ThemeMode.entries.map(::themeLabel))
        assertEquals(listOf(0.75f, 1f, 1.25f, 1.5f), subtitleScaleOptions)
        assertTrue(SUBTITLE_SCALES.containsAll(subtitleScaleOptions))
        assertEquals("2.0×", subtitleScaleLabel(2f))
        assertEquals(StreamQuality.entries, StreamingQuality.entries.map { it.toStreamQuality() })
        assertEquals("42 ms", latencyLabel(42))
        assertEquals(listOf("Direct", "Remote", "Error"), ConnectionRoute.entries.map(::routeLabel))
        assertEquals(listOf("Direct", "Remote", "Offline"), Route.entries.map(::routeLabel))
    }

    @Test fun hevcTipOnlyAppearsForObservedH264UntilDismissed() {
        assertTrue(showHevcTip("h264", false))
        assertFalse(showHevcTip("h264", true))
        assertFalse(showHevcTip("hevc", false))
        assertFalse(showHevcTip(null, false))
        assertEquals("Last video transcode used HEVC.", hevcStatus("hevc"))
        assertEquals("Last video transcode used H.264.", hevcStatus("h264"))
        assertEquals("No video transcode observed yet.", hevcStatus(null))
    }

    @Test fun diagnosticsUseOnlyDisplayFields() {
        val rows = diagnosticsRows(
            SettingsDiagnostics("1.2.3", 42, "dev.boy.finboy.debug", "Fixture phone", "15", 35,
                Route.REMOTE, "Fixture Fin", "fixture-server", "Fixture User"),
            SettingsStorageState(1_200_000_000, 8_000_000_000, 12_000_000_000, 5L shl 30),
            JellyPerformanceTier.Reduced,
        )
        assertEquals(listOf(
            "Version" to "1.2.3 (42)",
            "Package" to "dev.boy.finboy.debug",
            "Device" to "Fixture phone",
            "Android" to "15 (API 35)",
            "Effects" to "Reduced",
            "Route" to "Remote",
            "Server" to "Fixture Fin",
            "Server ID" to "fixture-server",
            "Signed-in account" to "Fixture User",
            "Finboy storage" to "1.2 GB",
            "Device free space" to "8.0 GB",
            "Device total space" to "12.0 GB",
            "Storage cap" to "5 GB",
        ), rows)
        val text = rows.joinToString()
        for (secret in listOf("token", "password", "https://", "authorization")) {
            assertFalse(text.contains(secret, ignoreCase = true))
        }
    }

    @Test fun legacySettingsDefaultToLivelyWithTilt() {
        val legacy = JellyfinJson.decodeFromString<AppSettings>("""{"theme":"LIGHT"}""")
        assertEquals(JellyMotionLevel.Lively, legacy.motionLevel)
        assertEquals(true, legacy.tiltEffects)
    }

    @Test fun previousSettingsDefaultToAutoAndNewQualityRoundTrips() {
        val oldSettings = JellyfinJson.decodeFromString<AppSettings>("""{"wifiOnly":false,"skipSeconds":30}""")
        assertEquals(StreamingQuality.AUTO, oldSettings.defaultStreamQuality)
        assertEquals(30, oldSettings.skipSeconds)
        assertFalse(oldSettings.wifiOnly)
        val custom = oldSettings.copy(defaultStreamQuality = StreamingQuality.HD_720)
        assertEquals(custom, JellyfinJson.decodeFromString<AppSettings>(JellyfinJson.encodeToString(AppSettings.serializer(), custom)))
    }
}
