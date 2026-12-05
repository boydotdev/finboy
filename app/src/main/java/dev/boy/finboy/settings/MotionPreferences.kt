package dev.boy.finboy.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import dev.boy.finboy.core.data.AppSettings
import dev.boy.finboy.core.ui.FinboyOptionRow
import dev.boy.finboy.core.ui.FinboyPreferenceRow
import dev.boy.finboy.core.ui.FinboySpacing
import dev.boy.finboy.core.ui.jelly.JellyButton
import dev.boy.finboy.core.ui.jelly.JellyButtonStyle
import dev.boy.finboy.core.ui.jelly.JellyDialog
import dev.boy.finboy.core.ui.jelly.JellyDivider
import dev.boy.finboy.core.ui.jelly.JellyMotionLevel
import dev.boy.finboy.core.ui.jelly.JellySwitch
import dev.boy.finboy.core.ui.rememberPlatformReduceMotion

@Composable
internal fun MotionPreferences(settings: AppSettings, actions: SettingsActions, rowPadding: PaddingValues) {
    var open by rememberSaveable { mutableStateOf(false) }
    val systemDisabled = rememberPlatformReduceMotion()
    val level = settings.motionLevel
    FinboyPreferenceRow(
        title = "Motion",
        subtitle = if (systemDisabled) "Off — Remove animations is on in system settings" else motionDetail(level),
        value = if (systemDisabled) null else level.name,
        onClick = if (systemDisabled) null else ({ open = true }),
        contentPadding = rowPadding,
        modifier = Modifier.semantics {
            contentDescription = "Motion"
            stateDescription = if (systemDisabled) "Off" else level.name
            if (systemDisabled) disabled()
        },
    )
    JellyDivider()
    FinboyPreferenceRow(
        title = "Tilt effects",
        subtitle = "Gel highlights follow the angle of your phone",
        contentPadding = rowPadding,
        trailing = {
            JellySwitch(
                settings.tiltEffects,
                actions::onTiltEffects,
                Modifier.semantics { contentDescription = "Tilt effects" },
            )
        },
    )
    if (open && !systemDisabled) {
        val close = { open = false }
        JellyDialog(
            onDismissRequest = close,
            title = { Text("Motion") },
            confirmButton = { JellyButton("Cancel", close, style = JellyButtonStyle.Ghost) },
            text = {
                Column(
                    Modifier.fillMaxWidth().selectableGroup(),
                    verticalArrangement = Arrangement.spacedBy(FinboySpacing.small),
                ) {
                    JellyMotionLevel.entries.forEach { option ->
                        FinboyOptionRow(
                            title = option.name,
                            detail = motionDetail(option),
                            selected = option == level,
                            onClick = {
                                close()
                                if (option != level) actions.onMotionLevel(option)
                            },
                        )
                    }
                }
            },
        )
    }
}
