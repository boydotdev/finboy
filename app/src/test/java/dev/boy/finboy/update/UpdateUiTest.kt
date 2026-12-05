package dev.boy.finboy.update

import android.app.Application
import android.provider.Settings
import android.text.format.Formatter
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import dev.boy.finboy.BuildConfig
import dev.boy.finboy.app.AppContainer
import dev.boy.finboy.app.FinboyApp
import dev.boy.finboy.core.data.DiskStore
import dev.boy.finboy.core.data.NoOpDownloadManager
import dev.boy.finboy.core.ui.FinboyTheme
import dev.boy.finboy.settings.SampleSettingsActions
import dev.boy.finboy.settings.SettingsContent
import dev.boy.finboy.settings.SettingsUiState
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w412dp-h892dp-420dpi", application = Application::class)
class UpdateUiTest {
    // These flows cover self-hosted builds; public builds leave UPDATE_ORIGIN blank.
    @Before fun configureUpdates() { updateOriginOverride = "https://updates.example.invalid" }
    @After fun resetUpdates() { updateOriginOverride = null }

    @get:Rule val compose = createComposeRule()

    private val feed = release(3, byteArrayOf(3))

    @Test fun offersAndReadyBannersDispatchDirectActions() {
        val sizeBytes = 12_800_000L
        val state = mutableStateOf(UpdateUiState("0.2.0", 2, UpdateStatus.Available(feed, sizeBytes)))
        val sizeLabel = Formatter.formatShortFileSize(ApplicationProvider.getApplicationContext<Application>(), sizeBytes)
        val events = mutableListOf<String>()
        compose.setContent {
            FinboyTheme(reduceMotion = true) {
                UpdateBanner(
                    state.value,
                    onDownload = { events += "download" },
                    onInstall = { events += "install" },
                    onDismiss = { events += "dismiss" },
                )
            }
        }

        compose.onNodeWithText("Finboy 0.3.0 available").assertIsDisplayed()
        compose.onNodeWithText(sizeLabel).assertIsDisplayed()
        compose.runOnIdle { state.value = state.value.copy(status = UpdateStatus.Available(feed, null)) }
        compose.onNodeWithText(sizeLabel).assertDoesNotExist()
        compose.onNodeWithText("Up to ", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Download").assertHeightIsAtLeast(48.dp).performClick()
        compose.runOnIdle { state.value = state.value.copy(status = UpdateStatus.ReadyToInstall(feed)) }
        compose.onNodeWithText("Update ready").assertIsDisplayed()
        compose.onNodeWithText("Finboy closes briefly to finish").assertIsDisplayed()
        compose.onNodeWithText("Install").assertHeightIsAtLeast(48.dp).performClick()
        compose.onNodeWithContentDescription("Dismiss").performClick()

        compose.runOnIdle { assertEquals(listOf("download", "install", "dismiss"), events) }
    }

    @Test fun signedOutUserCanInstallAPreviouslyDismissedUpdateAndCannotDismissIt() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val installedVersion = BuildConfig.VERSION_CODE.toLong()
        val bytes = byteArrayOf(1, 2, 3)
        val update = release(installedVersion + 1, bytes)
        val apk = app.cacheDir.resolve("updates/Finboy.apk").apply {
            parentFile?.mkdirs()
            writeBytes(bytes)
        }
        val packages = shadowOf(app.packageManager)
        packages.setCanRequestPackageInstalls(false)
        packages.installPackage(packageInfo(app.packageName, installedVersion, "aabb"))
        packages.setPackageArchiveInfo(apk.absolutePath, packageInfo(app.packageName, update.versionCode, "aabb"))
        val container = AppContainer(app, downloadFactory = { NoOpDownloadManager() })
        try {
            runBlocking {
                container.settings.setAutoCheckUpdates(false)
                DiskStore(app.filesDir.resolve("updates.json"), UpdateStoreData.serializer(), UpdateStoreData())
                    .write(UpdateStoreData(offer = update, verifiedFeed = update, dismissedReadyVersionCode = update.versionCode))
                container.updateRepository.runAutomatic()
            }

            compose.setContent { FinboyApp(container) }
            compose.onNodeWithText("Server URL").assertIsDisplayed()
            compose.onNodeWithText("Update ready").assertIsDisplayed()
            compose.onNodeWithContentDescription("Dismiss").assertDoesNotExist()
            compose.onNodeWithText("Install").performClick()

            val intent = shadowOf(app).nextStartedActivity
            assertEquals(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, intent.action)
            assertEquals(app.packageName, intent.data?.schemeSpecificPart)
        } finally {
            container.library.close()
            container.imageLoader.shutdown()
        }
    }

    @Test fun pendingConfirmationHasOneContinueAction() {
        var continued = 0
        compose.setContent {
            FinboyTheme(reduceMotion = true) {
                UpdateBanner(
                    UpdateUiState("0.2.0", 2, UpdateStatus.AwaitingConfirmation(feed)),
                    onDownload = {},
                    onInstall = { continued++ },
                    onDismiss = {},
                )
            }
        }
        compose.onNodeWithText("Finish updating").assertIsDisplayed()
        compose.onNodeWithText("Confirm in Android").assertIsDisplayed()
        compose.onNodeWithText("Continue").performClick()
        compose.runOnIdle { assertEquals(1, continued) }
    }

    @Test fun downloadingStateRendersNoBanner() {
        compose.setContent {
            FinboyTheme(reduceMotion = true) {
                UpdateBanner(
                    UpdateUiState("0.2.0", 2, UpdateStatus.Downloading(feed)),
                    onDownload = {},
                    onInstall = {},
                    onDismiss = {},
                )
            }
        }
        compose.onNodeWithText("Downloading", substring = true).assertDoesNotExist()
        compose.onNodeWithText("0.3.0", substring = true).assertDoesNotExist()
        compose.onNodeWithContentDescription("Dismiss").assertDoesNotExist()
    }

    @Test fun settingsUsesDeterminateProgressWhenTotalIsKnownAndKeepsDismissedActions() {
        val update = mutableStateOf(UpdateUiState("0.2.0", 2, UpdateStatus.Downloading(feed, 25, 100)))
        val actions = SampleSettingsActions()
        compose.setContent {
            FinboyTheme(reduceMotion = true) {
                SettingsContent(SettingsUiState(update = update.value), actions)
            }
        }
        fun progress(range: ProgressBarRangeInfo) = compose.onNode(
            SemanticsMatcher.expectValue(SemanticsProperties.ProgressBarRangeInfo, range),
        )
        progress(ProgressBarRangeInfo(0.25f, 0f..1f)).performScrollTo().assertIsDisplayed()
        compose.runOnIdle { update.value = update.value.copy(status = UpdateStatus.Downloading(feed, 25)) }
        progress(ProgressBarRangeInfo.Indeterminate).assertIsDisplayed()

        compose.runOnIdle {
            update.value = update.value.copy(
                status = UpdateStatus.ReadyToInstall(feed),
                dismissedReadyVersionCode = feed.versionCode,
            )
        }
        compose.onNodeWithText("Install update").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(listOf("install update" to null), actions.calls) }
    }

    @Test fun settingsOffersManualDownloadAlongsideAnOlderReadyInstall() {
        val newer = release(4, byteArrayOf(4))
        val status = UpdateStatus.ReadyToInstall(feed, UpdateStatus.Available(newer, null))
        val actions = SampleSettingsActions()
        compose.setContent {
            FinboyTheme(reduceMotion = true) {
                SettingsContent(SettingsUiState(update = UpdateUiState("0.2.0", 2, status)), actions)
            }
        }

        compose.onNodeWithText("Install update").performScrollTo().performClick()
        compose.onNodeWithText("Download Finboy ${newer.versionName}").performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals(listOf("install update" to null, "download update" to null), actions.calls)
        }
    }

    @Test fun whatsNewShowsTheInstalledReleaseAndCanBeDismissed() {
        val visible = mutableStateOf(true)
        compose.setContent {
            FinboyTheme(reduceMotion = true) {
                if (visible.value) WhatsNewDialog(feed) { visible.value = false }
            }
        }
        compose.onNodeWithText("Updated to 0.3.0").assertIsDisplayed()
        compose.onNodeWithText(feed.notes).assertIsDisplayed()
        compose.onNodeWithText("Done").performClick()
        compose.onNodeWithText("Updated to 0.3.0").assertDoesNotExist()
    }
}
