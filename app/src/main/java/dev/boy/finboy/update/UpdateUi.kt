package dev.boy.finboy.update

import android.content.ActivityNotFoundException
import android.text.format.Formatter
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.boy.finboy.core.ui.FinboyIcon
import dev.boy.finboy.core.ui.FinboyIconKind
import dev.boy.finboy.core.ui.FinboySpacing
import dev.boy.finboy.core.ui.FinboySurfaceCard
import dev.boy.finboy.core.ui.FinboyTheme
import dev.boy.finboy.core.ui.jelly.Fin
import dev.boy.finboy.core.ui.jelly.FinMood
import dev.boy.finboy.core.ui.jelly.JellyBubbles
import dev.boy.finboy.core.ui.jelly.JellyButton
import dev.boy.finboy.core.ui.jelly.JellyButtonStyle
import dev.boy.finboy.core.ui.jelly.JellyDialog
import dev.boy.finboy.core.ui.jelly.JellyIconButton
import dev.boy.finboy.core.ui.jelly.JellyIconButtonStyle
import dev.boy.finboy.core.ui.jelly.LiquidProgress
import dev.boy.finboy.core.ui.jelly.LiquidProgressIndeterminate
import dev.boy.finboy.core.ui.jelly.LiquidTone
import dev.boy.finboy.core.ui.jelly.rememberBubblePop
import dev.boy.finboy.core.ui.tabular
import kotlinx.coroutines.launch

@Composable
internal fun rememberUpdateInstallAction(repository: UpdateRepository): () -> Unit {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val grant = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (repository.installer.canInstall()) scope.launch { repository.installManually() }
    }
    return {
        if (repository.installer.canInstall()) {
            scope.launch { repository.installManually() }
        } else {
            try {
                grant.launch(installPermissionIntent(context))
            } catch (_: ActivityNotFoundException) {
                Toast.makeText(context, "Android couldn’t open install permission settings.", Toast.LENGTH_SHORT).show()
            } catch (_: SecurityException) {
                Toast.makeText(context, "Android blocked access to install permission settings.", Toast.LENGTH_SHORT).show()
            }
        }
    }
}

@Composable
fun UpdateBanner(
    state: UpdateUiState,
    onDownload: () -> Unit,
    onInstall: () -> Unit,
    onDismiss: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val feed = state.bannerFeed(honorDismissal = onDismiss != null) ?: return
    val extended = FinboyTheme.colors
    when (val status = state.status) {
        is UpdateStatus.Available -> UpdateNotice(
            title = "Finboy ${feed.versionName} available",
            supporting = status.sizeBytes?.let { updateSizeLabel(it) },
            accentColor = extended.accentInfo,
            actionLabel = "Download",
            actionContentDescription = "Download Finboy ${feed.versionName}",
            onAction = onDownload,
            onDismiss = onDismiss,
            modifier = modifier,
        )
        is UpdateStatus.ReadyToInstall -> UpdateNotice(
            title = "Update ready",
            supporting = "Finboy closes briefly to finish",
            accentColor = extended.accentSuccess,
            actionLabel = "Install",
            actionContentDescription = "Install Finboy ${feed.versionName}",
            onAction = onInstall,
            style = JellyButtonStyle.Primary,
            onDismiss = onDismiss,
            modifier = modifier,
        )
        is UpdateStatus.AwaitingConfirmation -> UpdateNotice(
            title = "Finish updating",
            supporting = "Confirm in Android",
            accentColor = extended.accentInfo,
            actionLabel = "Continue",
            actionContentDescription = "Continue installing Finboy ${feed.versionName}",
            onAction = onInstall,
            style = JellyButtonStyle.Primary,
            onDismiss = onDismiss,
            modifier = modifier,
        )
        else -> Unit
    }
}

@Composable
private fun UpdateNotice(
    title: String,
    supporting: String?,
    accentColor: Color,
    actionLabel: String,
    actionContentDescription: String,
    onAction: () -> Unit,
    onDismiss: (() -> Unit)?,
    modifier: Modifier,
    style: JellyButtonStyle = JellyButtonStyle.Tonal,
) {
    val stacked = LocalDensity.current.fontScale >= 1.5f
    val action: @Composable () -> Unit = {
        JellyButton(actionLabel, onAction, style = style, compact = true, contentDescription = actionContentDescription)
    }
    FinboySurfaceCard(
        modifier.fillMaxWidth(),
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FinboyIcon(FinboyIconKind.UPDATE, Modifier.size(20.dp), tint = accentColor)
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                if (supporting != null) Text(
                    supporting, style = MaterialTheme.typography.bodySmall.tabular(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (!stacked) action()
            if (onDismiss != null) {
                JellyIconButton(FinboyIconKind.CLOSE, "Dismiss", onDismiss, style = JellyIconButtonStyle.Ghost)
            }
        }
        if (stacked) action()
    }
}

@Composable
internal fun UpdateDownloadProgressBar(
    modifier: Modifier = Modifier,
    progress: Float? = null,
) {
    if (progress == null) {
        LiquidProgressIndeterminate(modifier, height = 5.dp, tone = LiquidTone.Transfer)
    } else {
        LiquidProgress({ progress }, modifier, height = 5.dp, tone = LiquidTone.Transfer)
    }
}

@Composable
internal fun updateSizeLabel(bytes: Long): String =
    Formatter.formatShortFileSize(LocalContext.current, bytes)

@Composable
internal fun WhatsNewDialog(feed: UpdateFeed, onDismiss: () -> Unit) {
    val pop = rememberBubblePop()
    LaunchedEffect(pop) {
        withFrameNanos { }
        pop.fire()
    }
    val notes: (@Composable () -> Unit)? = if (feed.notes.isBlank()) null else ({ Text(feed.notes) })
    JellyDialog(
        onDismissRequest = onDismiss,
        confirmButton = { JellyButton("Done", onDismiss, Modifier.fillMaxWidth()) },
        title = {
            Column(
                Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(FinboySpacing.small),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Fin(FinMood.Happy, size = 72.dp)
                    JellyBubbles(pop)
                }
                Text("Updated to ${feed.versionName}", textAlign = TextAlign.Center)
            }
        },
        text = notes,
        maxContentHeight = 320.dp,
    )
}
