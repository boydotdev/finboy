package dev.boy.finboy.core.data

import dev.boy.finboy.core.ui.jelly.JellyMotionLevel
import java.io.File
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable

@Serializable enum class ThemeMode { SYSTEM, DARK, LIGHT }
@Serializable enum class AutoDeleteWatched { NEVER, IMMEDIATELY, AFTER_24_HOURS }
@Serializable enum class StreamingQuality { AUTO, FHD_1080, HD_720, SD_480, LOW_360 }

@Serializable
data class AppSettings(
    val theme: ThemeMode = ThemeMode.DARK,
    val defaultVideoProfile: QualityProfile = QualityProfile.COMPACT,
    val defaultAudioProfile: QualityProfile = QualityProfile.COMPACT_AUDIO,
    val alwaysUseDefaultProfile: Boolean = false,
    val wifiOnly: Boolean = true,
    val storageCapBytes: Long? = null,
    val autoDeleteWatched: AutoDeleteWatched = AutoDeleteWatched.NEVER,
    val skipSeconds: Int = 10,
    val autoPlayNext: Boolean = true,
    val subtitleScale: Float = 1f,
    val hevcTipDismissed: Boolean = false,
    val defaultStreamQuality: StreamingQuality = StreamingQuality.AUTO,
    val autoCheckUpdates: Boolean = true,
    val motionLevel: JellyMotionLevel = JellyMotionLevel.Lively,
    val tiltEffects: Boolean = true,
) {
    fun validated(): AppSettings {
        require(!defaultVideoProfile.isAudio && defaultAudioProfile.isAudio) { "Profile does not match media type" }
        require(storageCapBytes == null || storageCapBytes >= 0) { "Storage cap must be nonnegative" }
        require(skipSeconds in 1..120 && subtitleScale.isFinite() && subtitleScale in 0.5f..3f) { "Invalid player settings" }
        return this
    }
}

class SettingsRepository(file: File) {
    private val store = DiskStore(file, AppSettings.serializer(), AppSettings())
    private val mutableSettings = MutableStateFlow(runCatching { store.read().validated() }.getOrDefault(AppSettings()))
    private val mutex = Mutex()
    val settings: StateFlow<AppSettings> = mutableSettings.asStateFlow()
    suspend fun update(transform: (AppSettings) -> AppSettings) = mutex.withLock {
        val next = transform(mutableSettings.value).validated()
        withContext(NonCancellable) {
            store.write(next)
            mutableSettings.value = next
        }
    }
    suspend fun set(settings: AppSettings) = update { settings }
    suspend fun setAutoCheckUpdates(enabled: Boolean) = update { it.copy(autoCheckUpdates = enabled) }
}

typealias SettingsStore = SettingsRepository
