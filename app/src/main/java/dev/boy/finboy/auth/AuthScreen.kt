package dev.boy.finboy.auth

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import dev.boy.finboy.core.api.JellyfinApiException
import dev.boy.finboy.core.api.ServerProfile
import dev.boy.finboy.core.data.AuthRepository
import kotlinx.coroutines.*

/** Repository-bound adapter. Navigators replace onAuthenticated; renderers use AuthContent. */
@Composable fun AuthScreen(repository: AuthRepository, onAuthenticated: () -> Unit = {}) {
 AuthScreen(repository, onCancel = null, onAuthenticated = onAuthenticated)
}

@Composable fun AuthScreen(repository: AuthRepository, onCancel: (() -> Unit)?, onAuthenticated: () -> Unit = {}) {
 var serverUrl by rememberSaveable { mutableStateOf("") }
 var directOverride by rememberSaveable { mutableStateOf<String?>(null) }
 val suggestedDirect = SUGGESTED_DIRECT.takeIf {
  it.isNotBlank() && SUGGESTED_SERVER.isNotBlank() && serverUrl.trim().trimEnd('/').equals(SUGGESTED_SERVER, ignoreCase = true)
 }
 val directUrl = directOverride ?: suggestedDirect.orEmpty()
 var expanded by rememberSaveable { mutableStateOf(false) }
 var state by remember { mutableStateOf(AuthUiState()) }
 var server by remember { mutableStateOf<ServerProfile?>(null) }
 val scope = rememberCoroutineScope()
 var operation by remember { mutableStateOf<Job?>(null) }
 var operationEpoch by remember { mutableIntStateOf(0) }
 val currentAuthenticated by rememberUpdatedState(onAuthenticated)
 fun errorMessage(error: Exception): String = when (error) {
  is IllegalArgumentException -> "Check your server URL. Use HTTPS, or HTTP on a local network or Tailscale address."
  is JellyfinApiException -> when (error.statusCode) {
   401, 403 -> "Sign-in wasn’t accepted. Check your username and password, then try again."
   404 -> "Quick Connect isn’t available here. Try username & password instead."
   else -> "Your server couldn’t complete sign-in. Please try again."
  }
  else -> "We couldn’t reach your server. Check the address and your connection, then try again."
 }
 fun launchOperation(block: suspend () -> Unit) {
  operation?.cancel()
  val epoch = ++operationEpoch
  operation = scope.launch {
   state = state.copy(busy = true, error = null, expired = false)
   try { block() } catch (cancel: CancellationException) { throw cancel }
   catch (error: Exception) { state = state.copy(error = errorMessage(error)) }
   finally { if (epoch == operationEpoch) state = state.copy(busy = false) }
  }
 }
 suspend fun discover(): ServerProfile {
  val existing = server
  if (existing != null && existing.primaryUrl.trimEnd('/') == serverUrl.trim().trimEnd('/') && existing.directUrl.orEmpty().trimEnd('/') == directUrl.trim().trimEnd('/')) return existing
  val explicitDirect = directOverride?.trim()?.takeIf { it.isNotEmpty() }
  val discovered = repository.discover(serverUrl.trim(), explicitDirect)
  // Authenticate only after the resolver has checked the suggested endpoint against the HTTPS identity.
  return (if (directOverride == null) discovered.copy(directUrl = suggestedDirect) else discovered)
   .also { server = it; state = state.copy(serverName = it.name) }
 }
 fun quickConnect(fallbackToPassword: Boolean = false) = launchOperation {
  val selected = discover()
  if (!repository.quickConnectEnabled(selected)) {
   state = if (fallbackToPassword) {
    state.copy(step = AuthStep.PASSWORD, password = "", passwordVisible = false)
   } else {
    state.copy(error = "Quick Connect is disabled on this server. Use username & password instead.")
   }
   return@launchOperation
  }
  val result = try { repository.startQuickConnect(selected) } catch (_: IllegalArgumentException) {
   state = state.copy(error = "Your server returned an incomplete sign-in code. Try again or use username & password.")
   return@launchOperation
  }
  if (result.secret.isBlank() || result.code.length != 6 || !result.code.all { it in '0'..'9' }) {
   repository.discardQuickConnect(selected, result.secret)
   state = state.copy(error = "Your server returned an incomplete sign-in code. Try again or use username & password.")
   return@launchOperation
  }
  try {
   state = state.copy(step = AuthStep.QUICK_CONNECT, quickConnectCode = result.code, password = "", passwordVisible = false, busy = false)
   val approved = withTimeoutOrNull(120_000) {
    while (true) {
     delay(2_000)
     if (repository.pollQuickConnect(selected, result.secret).authenticated) break
    }
    repository.authenticateWithQuickConnect(selected, result.secret)
   }
   if (approved == null) state = state.copy(expired = true) else currentAuthenticated()
  } finally { repository.discardQuickConnect(selected, result.secret) }
 }
 fun back() {
  operationEpoch++
  operation?.cancel()
  state = state.copy(step = AuthStep.SERVER, password = "", passwordVisible = false, quickConnectCode = "", error = null, busy = false)
 }
 val cancelFlow = onCancel?.let { close ->
  { operation?.cancel(); close() }
 }
 BackHandler(cancelFlow != null || state.step != AuthStep.SERVER) {
  if (cancelFlow != null) cancelFlow() else back()
 }
 AuthContent(state.copy(serverUrl = serverUrl, directUrl = directUrl, directExpanded = expanded), AuthActions(
  onConnect = { quickConnect(fallbackToPassword = true) },
  onServerUrlChange = { serverUrl = it; server = null; state = state.copy(error = null) },
  onDirectUrlChange = { directOverride = it; server = null; state = state.copy(error = null) },
  onToggleDirect = { expanded = !expanded }, onQuickConnect = { quickConnect() },
  onPasswordSignIn = { launchOperation { discover(); state = state.copy(step = AuthStep.PASSWORD, password = "", passwordVisible = false) } },
  onUsernameChange = { state = state.copy(username = it, error = null) },
  onPasswordChange = { state = state.copy(password = it, error = null) },
  onTogglePasswordVisibility = { state = state.copy(passwordVisible = !state.passwordVisible) },
  onSubmitPassword = { launchOperation {
   repository.authenticateWithPassword(discover(), state.username.trim(), state.password)
   state = state.copy(password = "", passwordVisible = false)
   currentAuthenticated()
  } }, onBack = { back() },
 ), onCancel = cancelFlow)
}
