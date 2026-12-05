package dev.boy.finboy.auth

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.boy.finboy.core.ui.ErrorState
import dev.boy.finboy.core.ui.FinboyIconKind
import dev.boy.finboy.core.ui.FinboyShapes
import dev.boy.finboy.core.ui.FinboySpacing
import dev.boy.finboy.core.ui.FinboySurfaceCard
import dev.boy.finboy.core.ui.FinboyTheme
import dev.boy.finboy.core.ui.FinboyWordmarkFamily
import dev.boy.finboy.core.ui.LocalReduceMotion
import dev.boy.finboy.core.ui.jelly.Fin
import dev.boy.finboy.core.ui.jelly.FinMood
import dev.boy.finboy.core.ui.jelly.JellyBackdrop
import dev.boy.finboy.core.ui.jelly.JellyButton
import dev.boy.finboy.core.ui.jelly.JellyButtonStyle
import dev.boy.finboy.core.ui.jelly.JellyDepth
import dev.boy.finboy.core.ui.jelly.JellyLoader
import dev.boy.finboy.core.ui.jelly.LocalJellyShellBackdrop
import dev.boy.finboy.core.ui.jelly.jelly
import dev.boy.finboy.core.ui.jelly.jellyBody
import dev.boy.finboy.core.ui.jelly.jellySurfaceCard
import dev.boy.finboy.core.ui.tabular
import kotlinx.coroutines.delay

/** Optional quick-fill addresses for a custom build. Blank hides the matching suggestion chip. */
const val SUGGESTED_SERVER = ""
const val SUGGESTED_DIRECT = ""

enum class AuthStep { SERVER, QUICK_CONNECT, PASSWORD }

data class AuthUiState(
    val step: AuthStep = AuthStep.SERVER,
    val serverUrl: String = "",
    val directUrl: String = "",
    val directExpanded: Boolean = false,
    val serverName: String = "Jellyfin",
    val username: String = "",
    val password: String = "",
    val passwordVisible: Boolean = false,
    val quickConnectCode: String = "",
    val busy: Boolean = false,
    val error: String? = null,
    val expired: Boolean = false,
) {
    override fun toString(): String =
        "AuthUiState(step=$step, serverName=$serverName, busy=$busy, password=<redacted>)"
}

/** Callbacks contain user intent only. No repository, network, clock, or navigation dependency. */
data class AuthActions(
    val onServerUrlChange: (String) -> Unit = {},
    val onDirectUrlChange: (String) -> Unit = {},
    val onToggleDirect: () -> Unit = {},
    val onQuickConnect: () -> Unit = {},
    val onPasswordSignIn: () -> Unit = {},
    val onUsernameChange: (String) -> Unit = {},
    val onPasswordChange: (String) -> Unit = {},
    val onTogglePasswordVisibility: () -> Unit = {},
    val onSubmitPassword: () -> Unit = {},
    val onBack: () -> Unit = {},
    val onConnect: () -> Unit = onPasswordSignIn,
)

@Composable
fun AuthContent(
    state: AuthUiState,
    actions: AuthActions = AuthActions(),
    modifier: Modifier = Modifier,
    onCancel: (() -> Unit)? = null,
) {
    Box(modifier.fillMaxSize()) {
        if (!LocalJellyShellBackdrop.current) JellyBackdrop(Modifier.matchParentSize())
        CompositionLocalProvider(LocalJellyShellBackdrop provides true) {
            Column(Modifier.fillMaxSize()) {
                if (onCancel != null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = FinboySpacing.large, end = FinboySpacing.sm)
                            .heightIn(min = 56.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(FinboySpacing.small),
                    ) {
                        Text(
                            text = "Add account or server",
                            modifier = Modifier.weight(1f).semantics { heading() },
                            style = MaterialTheme.typography.titleMedium,
                        )
                        JellyButton("Cancel", onCancel, style = JellyButtonStyle.Ghost)
                    }
                }
                when (state.step) {
                    AuthStep.SERVER -> ServerSetupContent(state, actions)
                    AuthStep.QUICK_CONNECT -> QuickConnectContent(state, actions)
                    AuthStep.PASSWORD -> PasswordSignInContent(state, actions)
                }
            }
        }
    }
}

@Composable
private fun AuthPage(
    modifier: Modifier,
    tagline: String,
    mood: FinMood,
    welcome: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    Box(modifier.fillMaxSize()) {
        if (!LocalJellyShellBackdrop.current) JellyBackdrop(Modifier.matchParentSize())
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .widthIn(max = 488.dp)
                .fillMaxSize()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = FinboySpacing.lg)
                .padding(top = if (welcome) 40.dp else 16.dp, bottom = FinboySpacing.page),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(FinboySpacing.lg),
        ) {
            if (welcome) Spacer(Modifier.weight(0.42f))
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                val palette = FinboyTheme.colors
                Box(
                    Modifier.fillMaxWidth().height(if (welcome) 176.dp else 100.dp)
                        .drawWithCache {
                            val glow = Brush.radialGradient(
                                listOf(palette.accentInfo.copy(alpha = 0.09f), palette.jellyGlow.copy(alpha = 0.10f), Color.Transparent),
                                radius = size.minDimension / 2f,
                            )
                            onDrawBehind { drawRect(glow) }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Fin(mood, size = if (welcome) 144.dp else 88.dp, interactive = true)
                }
                Text(
                    text = "Finboy",
                    style = MaterialTheme.typography.displaySmall.copy(fontFamily = FinboyWordmarkFamily, fontSize = 34.sp),
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Text(
                    text = tagline,
                    modifier = Modifier.semantics { heading() },
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
            if (welcome) content() else Column(
                Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(FinboySpacing.sm),
                content = content,
            )
        }
    }
}

@Composable
private fun AuthBack(label: String, onClick: () -> Unit, enabled: Boolean = true) {
    JellyButton(
        label = label,
        onClick = onClick,
        enabled = enabled,
        leadingIcon = FinboyIconKind.BACK,
        style = JellyButtonStyle.Ghost,
        compact = true,
    )
}

@Composable
private fun Intro(title: String, description: String) {
    Column(verticalArrangement = Arrangement.spacedBy(FinboySpacing.xs)) {
        Text(
            text = title,
            modifier = Modifier.semantics { heading() },
            style = MaterialTheme.typography.headlineSmall,
        )
        Text(
            text = description,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun AuthError(state: AuthUiState) {
    state.error?.let { ErrorState(it, Modifier.fillMaxWidth()) }
}

@Composable
private fun PrimaryAction(label: String, busy: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    JellyButton(
        label = label,
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
        enabled = enabled && (!busy || !LocalReduceMotion.current),
        loading = busy && !LocalReduceMotion.current,
    )
}

@Composable
fun ServerSetupContent(
    state: AuthUiState,
    actions: AuthActions = AuthActions(),
    modifier: Modifier = Modifier,
) {
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val hasAddress = state.serverUrl.isNotBlank()
    fun connect() {
        if (hasAddress) {
            actions.onConnect()
        } else {
            focus.requestFocus()
            keyboard?.show()
        }
    }
    AuthPage(modifier, "Your Jellyfin library, after dark.", state.finMood(), welcome = true) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Jellyfin server address", style = MaterialTheme.typography.labelLarge)
            SignInTextField(
                value = state.serverUrl,
                onValueChange = actions.onServerUrlChange,
                modifier = Modifier.fillMaxWidth().focusRequester(focus).semantics { text = AnnotatedString("Server URL") },
                enabled = !state.busy,
                placeholder = { Text("https://jellyfin.example.com") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { connect() }),
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                if (SUGGESTED_SERVER.isNotBlank()) {
                    Suggestion("Use suggested server", SUGGESTED_SERVER, !state.busy) { actions.onServerUrlChange(SUGGESTED_SERVER) }
                }
                JellyButton(
                    label = if (state.directExpanded) "Hide local URL" else "Direct / local URL (optional)",
                    onClick = actions.onToggleDirect,
                    enabled = !state.busy,
                    style = JellyButtonStyle.Ghost,
                    compact = true,
                )
            }
            if (state.directExpanded) {
                SignInTextField(
                    value = state.directUrl,
                    onValueChange = actions.onDirectUrlChange,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !state.busy,
                    label = { Text("Direct / local URL") },
                    placeholder = { Text("http://192.168.1.20:8096") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                )
                if (SUGGESTED_DIRECT.isNotBlank()) {
                    Suggestion("Use suggested direct URL", SUGGESTED_DIRECT, !state.busy) { actions.onDirectUrlChange(SUGGESTED_DIRECT) }
                }
            }
        }
        AuthError(state)
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            PrimaryAction("Connect", state.busy, onClick = ::connect)
            TextButton(
                onClick = actions.onQuickConnect,
                enabled = hasAddress && !state.busy,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text("Use ")
                Text("Quick Connect")
            }
            TextButton(onClick = actions.onPasswordSignIn, enabled = hasAddress && !state.busy) {
                Text("Use username & password")
            }
            if (state.busy) CodeStatus("Finding your server…")
        }
        Spacer(Modifier.weight(1f))
        Text(
            "Signs in directly to your server. No account with us.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

private fun AuthUiState.finMood(): FinMood = when {
    error != null || expired -> FinMood.Droop
    busy || step == AuthStep.QUICK_CONNECT -> FinMood.Swim
    step == AuthStep.PASSWORD -> FinMood.Happy
    else -> FinMood.Float
}

@Composable
private fun Suggestion(title: String, url: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.clickable(enabled = enabled, role = Role.Button, onClickLabel = "Use $url", onClick = onClick)
            .heightIn(min = 48.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            "$title  ↗",
            Modifier.jellySurfaceCard(FinboyShapes.pill).padding(horizontal = 14.dp, vertical = 6.dp),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

@Composable
fun QuickConnectContent(
    state: AuthUiState,
    actions: AuthActions = AuthActions(),
    modifier: Modifier = Modifier,
) {
    AuthPage(modifier, "Quick Connect", state.finMood()) {
        AuthBack("Change sign-in method", actions.onBack)
        Intro(
            title = "Approve sign-in",
            description = "Approve this code from a device already signed in to ${state.serverName}.",
        )
        QuickConnectCodeCard(state)
        Column(verticalArrangement = Arrangement.spacedBy(FinboySpacing.lg)) {
            Instruction("1", "Open Jellyfin", "On your TV, browser, or another signed-in device.")
            Instruction("2", "Approve the code", "Go to your profile → Quick Connect, then enter the code above.")
        }
        AuthError(state)
        if (state.expired || state.error != null) {
            PrimaryAction("Get a new code", state.busy, onClick = actions.onQuickConnect)
        }
        JellyButton(
            "Use username & password instead", actions.onPasswordSignIn,
            Modifier.fillMaxWidth(), style = JellyButtonStyle.Ghost,
        )
    }
}

@Suppress("DEPRECATION")
@Composable
private fun QuickConnectCodeCard(state: AuthUiState) {
    val clipboard = LocalClipboardManager.current
    val haptics = LocalHapticFeedback.current
    val code = state.quickConnectCode
    var copyCount by remember(code) { mutableIntStateOf(0) }
    LaunchedEffect(code, copyCount) {
        if (copyCount > 0) {
            delay(1600)
            copyCount = 0
        }
    }
    val primary = MaterialTheme.colorScheme.primary
    val canCopy = code.isNotBlank() && !state.expired
    val copyInteraction = remember { MutableInteractionSource() }
    FinboySurfaceCard(
        modifier = Modifier.fillMaxWidth(),
        shape = FinboyShapes.card,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        contentPadding = PaddingValues(horizontal = FinboySpacing.sm, vertical = FinboySpacing.lg),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(FinboySpacing.small),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(FinboySpacing.small),
            ) {
                Box(Modifier.size(6.dp).background(primary, FinboyShapes.pill))
                Text(
                    text = "Sign-in code",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .jelly(copyInteraction, canCopy, JellyDepth.Soft)
                    .clickable(
                        interactionSource = copyInteraction,
                        indication = null,
                        enabled = canCopy,
                        role = Role.Button,
                        onClickLabel = "Copy sign-in code",
                    ) {
                        clipboard.setText(AnnotatedString(code))
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        copyCount++
                    }
                    .heightIn(min = 48.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(FinboySpacing.xs),
            ) {
                QuickConnectDigits(code)
                if (canCopy) {
                    Text(
                        text = if (copyCount > 0) "Copied" else "Copy code",
                        modifier = Modifier.then(if (state.error == null) Modifier.jellyBody() else Modifier)
                            .padding(horizontal = 20.dp, vertical = 10.dp),
                        style = MaterialTheme.typography.labelLarge,
                        color = if (state.error == null) FinboyTheme.colors.onJelly else primary,
                    )
                }
            }
            val status = when {
                state.expired -> "This code has expired"
                state.error != null -> "Connection interrupted"
                else -> "Waiting for approval"
            }
            val waiting = !state.expired && state.error == null
            if (waiting && LocalDensity.current.fontScale >= 1.5f) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CodeStatus(status)
                    JellyLoader(Modifier.size(28.dp, 16.dp))
                }
            } else {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(FinboySpacing.small, Alignment.CenterHorizontally),
                ) {
                    if (waiting) JellyLoader(Modifier.size(28.dp, 16.dp))
                    CodeStatus(status)
                }
            }
        }
    }
}

@Composable
private fun CodeStatus(status: String) {
    Text(
        status,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
    )
}

@Composable
private fun QuickConnectDigits(code: String) {
    val digits = code.ifBlank { "••••••" }
    val semantics = Modifier.clearAndSetSemantics {
        contentDescription = "Sign-in code ${code.toCharArray().joinToString(" ")}"
    }
    Text(
        text = digits.chunked(3).joinToString(" "),
        modifier = semantics,
        style = MaterialTheme.typography.headlineLarge.tabular(),
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurface,
        textAlign = TextAlign.Center,
    )
}

@Composable
private fun Instruction(number: String, title: String, detail: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(FinboySpacing.sm)) {
        Surface(shape = FinboyShapes.pill, color = MaterialTheme.colorScheme.primaryContainer) {
            Text(
                text = number,
                modifier = Modifier.padding(horizontal = FinboySpacing.sm, vertical = FinboySpacing.xs),
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                style = MaterialTheme.typography.labelLarge.tabular(),
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(FinboySpacing.xs), modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun PasswordSignInContent(
    state: AuthUiState,
    actions: AuthActions = AuthActions(),
    modifier: Modifier = Modifier,
) {
    AuthPage(modifier, "Jellyfin account", state.finMood()) {
        AuthBack("Change server", actions.onBack, enabled = !state.busy)
        Intro(
            title = state.serverName,
            description = "Sign in with your Jellyfin username and password.",
        )
        Surface(
            shape = FinboyShapes.medium,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
            Text(
                text = state.serverUrl,
                modifier = Modifier.padding(FinboySpacing.medium),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(FinboySpacing.medium)) {
            SignInTextField(
                value = state.username,
                onValueChange = actions.onUsernameChange,
                modifier = Modifier.fillMaxWidth(),
                enabled = !state.busy,
                label = { Text("Username") },
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Next),
            )
            SignInTextField(
                value = state.password,
                onValueChange = actions.onPasswordChange,
                modifier = Modifier.fillMaxWidth(),
                enabled = !state.busy,
                label = { Text("Password") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(
                    onDone = { if (!state.busy && state.username.isNotBlank()) actions.onSubmitPassword() },
                ),
                visualTransformation = if (state.passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    JellyButton(
                        if (state.passwordVisible) "Hide" else "Show",
                        actions.onTogglePasswordVisibility, style = JellyButtonStyle.Ghost, compact = true,
                    )
                },
            )
        }
        AuthError(state)
        PrimaryAction("Sign in", state.busy, state.username.isNotBlank(), actions.onSubmitPassword)
        JellyButton(
            "Try Quick Connect instead", actions.onQuickConnect, Modifier.fillMaxWidth(),
            enabled = !state.busy, style = JellyButtonStyle.Ghost,
        )
        Text(
            text = "Your account is managed by your Jellyfin server. Ask your server administrator if you need help signing in.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
