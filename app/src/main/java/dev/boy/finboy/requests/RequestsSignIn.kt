package dev.boy.finboy.requests

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.boy.finboy.auth.SignInTextField
import dev.boy.finboy.core.ui.ErrorState
import dev.boy.finboy.core.ui.FinboySpacing
import dev.boy.finboy.core.ui.LoadingState
import dev.boy.finboy.core.ui.jelly.Fin
import dev.boy.finboy.core.ui.jelly.FinMood
import dev.boy.finboy.core.ui.jelly.JellyButton
import dev.boy.finboy.core.ui.jelly.JellyButtonStyle
import dev.boy.finboy.core.ui.jelly.JellyChip
import dev.boy.finboy.core.ui.jelly.LocalJellyShellBottomInset
import java.net.URI

private enum class LoginMethod(val label: String) { JELLYFIN("Jellyfin"), LOCAL("Local") }

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RequestsSignInContent(
    baseUrl: String,
    suggestedUsername: String?,
    loginName: String?,
    preferLocalLogin: Boolean,
    settings: JellyseerrPublicSettingsDto?,
    offline: Boolean,
    error: String?,
    busy: Boolean,
    callbacks: RequestsCallbacks,
) {
    var method by remember(settings?.mediaServerLogin, settings?.localLogin, preferLocalLogin) {
        mutableStateOf(
            if (settings?.mediaServerLogin == false || (settings?.localLogin == true && preferLocalLogin)) {
                LoginMethod.LOCAL
            } else {
                LoginMethod.JELLYFIN
            },
        )
    }
    val host = remember(baseUrl) { runCatching { URI(baseUrl).host }.getOrNull() ?: baseUrl }
    val colors = MaterialTheme.colorScheme
    val largeText = LocalDensity.current.fontScale >= 1.5f
    Column(
        modifier = Modifier
            .fillMaxSize()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(
                start = FinboySpacing.lg,
                top = if (largeText) FinboySpacing.sm else 40.dp,
                end = FinboySpacing.lg,
                bottom = FinboySpacing.large + LocalJellyShellBottomInset.current,
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(if (largeText) FinboySpacing.small else FinboySpacing.medium),
    ) {
        Fin(mood = when {
            offline || error != null -> FinMood.Droop
            busy -> FinMood.Swim
            else -> FinMood.Float
        }, size = 96.dp)
        Column(
            modifier = Modifier
                .widthIn(max = 460.dp)
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(if (largeText) FinboySpacing.small else FinboySpacing.medium),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(FinboySpacing.xs),
            ) {
                Text(
                    text = "Request movies & shows",
                    modifier = Modifier.semantics { heading() },
                    style = MaterialTheme.typography.headlineSmall,
                    color = colors.onSurface,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = "Sign in to $host",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
            when {
                settings == null && !offline && error == null -> LoadingState("Checking sign-in options…")
                settings == null && offline && error == null -> Text(
                    text = "Connect to the internet to check sign-in options.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                )
                settings == null -> Unit
                !settings.mediaServerLogin && !settings.localLogin -> Text(
                    text = "Sign-in is disabled on this Jellyseerr server. Contact your server administrator.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                )
                else -> {
                    if (settings.mediaServerLogin && settings.localLogin) {
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(FinboySpacing.small, Alignment.CenterHorizontally),
                            verticalArrangement = Arrangement.spacedBy(FinboySpacing.xs),
                        ) {
                            LoginMethod.entries.forEach { option ->
                                JellyChip(
                                    selected = method == option,
                                    onClick = { method = option },
                                    enabled = !busy,
                                    label = option.label,
                                    role = Role.Checkbox,
                                )
                            }
                        }
                    }
                    val identifier = if (method == LoginMethod.LOCAL) loginName.takeIf { preferLocalLogin }
                        else loginName.takeUnless { preferLocalLogin } ?: suggestedUsername
                    key(baseUrl, identifier, method) {
                        LoginFields(method, identifier, busy, !offline, callbacks, largeText)
                    }
                }
            }
            error?.let {
                ErrorState(
                    message = it,
                    modifier = Modifier.fillMaxWidth(),
                    actionLabel = if (settings == null && !offline) "Retry connection" else null,
                    onRetry = callbacks.onRetry,
                    compact = true,
                )
            }
            JellyButton(
                label = "Change server URL",
                onClick = callbacks.onOpenSettings,
                modifier = Modifier.align(Alignment.CenterHorizontally),
                style = JellyButtonStyle.Ghost,
            )
        }
    }
}

@Composable
private fun LoginFields(
    method: LoginMethod,
    initialIdentifier: String?,
    busy: Boolean,
    online: Boolean,
    callbacks: RequestsCallbacks,
    largeText: Boolean,
) {
    val jellyfin = method == LoginMethod.JELLYFIN
    var identifier by remember { mutableStateOf(initialIdentifier.orEmpty()) }
    var password by remember { mutableStateOf("") }
    var revealed by remember { mutableStateOf(false) }
    val enabled = online && !busy
    val canSubmit = enabled && identifier.isNotBlank() && password.isNotEmpty()
    fun submit() {
        if (!canSubmit) return
        val login = if (jellyfin) callbacks.onSignInJellyfin else callbacks.onSignInLocal
        login(identifier.trim(), password)
    }
    Column(verticalArrangement = Arrangement.spacedBy(if (largeText) FinboySpacing.small else FinboySpacing.sm)) {
        SignInTextField(
            value = identifier,
            onValueChange = { identifier = it },
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .semantics {
                    contentType = if (jellyfin) ContentType.Username else ContentType.EmailAddress + ContentType.Username
                },
            enabled = enabled,
            label = { Text(if (jellyfin) "Username" else "Email") },
            keyboardOptions = KeyboardOptions(
                keyboardType = if (jellyfin) KeyboardType.Text else KeyboardType.Email,
                autoCorrectEnabled = false,
                imeAction = ImeAction.Next,
            ),
        )
        // Keep the text field's internal editing buffer out of the Activity's saved state too.
        CompositionLocalProvider(LocalSaveableStateRegistry provides null) {
            SignInTextField(
                value = password,
                onValueChange = { password = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .semantics { contentType = ContentType.Password },
                enabled = enabled,
                label = { Text("Password") },
                visualTransformation = if (revealed) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { submit() }),
                trailingIcon = {
                    JellyButton(
                        label = if (revealed) "Hide" else "Show",
                        onClick = { revealed = !revealed },
                        style = JellyButtonStyle.Ghost,
                        compact = true,
                        singleLine = true,
                        contentDescription = if (revealed) "Hide password" else "Show password",
                    )
                },
            )
        }
        JellyButton(
            label = if (busy) "Signing in…" else "Sign in to Requests",
            onClick = ::submit,
            enabled = canSubmit || busy,
            loading = busy,
            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
            disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Shown until the active account saves a Jellyseerr URL. Requests are optional, so this stays friendly. */
@Composable
internal fun RequestsSetupContent(
    offline: Boolean,
    error: String?,
    busy: Boolean,
    callbacks: RequestsCallbacks,
) {
    var url by remember { mutableStateOf("") }
    val colors = MaterialTheme.colorScheme
    val largeText = LocalDensity.current.fontScale >= 1.5f
    val canSave = !offline && !busy && url.isNotBlank()
    fun save() {
        if (canSave) callbacks.onSaveServerUrl(url.trim())
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(
                start = FinboySpacing.lg,
                top = if (largeText) FinboySpacing.sm else 40.dp,
                end = FinboySpacing.lg,
                bottom = FinboySpacing.large + LocalJellyShellBottomInset.current,
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(if (largeText) FinboySpacing.small else FinboySpacing.medium),
    ) {
        Fin(mood = when {
            error != null -> FinMood.Droop
            busy -> FinMood.Swim
            else -> FinMood.Float
        }, size = 96.dp)
        Column(
            modifier = Modifier.widthIn(max = 460.dp).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(if (largeText) FinboySpacing.small else FinboySpacing.medium),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(FinboySpacing.xs),
            ) {
                Text(
                    text = "Request movies & shows",
                    modifier = Modifier.semantics { heading() },
                    style = MaterialTheme.typography.headlineSmall,
                    color = colors.onSurface,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = "Connect your Jellyseerr server to browse and request new titles. This is optional.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
            SignInTextField(
                value = url,
                onValueChange = { url = it },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                enabled = !offline && !busy,
                label = { Text("Jellyseerr URL") },
                placeholder = { Text("https://requests.example.com") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { save() }),
            )
            Text(
                text = "Use HTTPS, or HTTP on your local network or Tailscale.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
            )
            if (offline) {
                Text(
                    text = "Connect to the internet to set up Requests.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                )
            }
            error?.let { ErrorState(message = it, modifier = Modifier.fillMaxWidth(), compact = true) }
            JellyButton(
                label = if (busy) "Connecting…" else "Connect",
                onClick = ::save,
                enabled = canSave || busy,
                loading = busy,
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                disabledContentColor = colors.onSurfaceVariant,
            )
            JellyButton(
                label = "Open Settings",
                onClick = callbacks.onOpenSettings,
                modifier = Modifier.align(Alignment.CenterHorizontally),
                style = JellyButtonStyle.Ghost,
            )
        }
    }
}
