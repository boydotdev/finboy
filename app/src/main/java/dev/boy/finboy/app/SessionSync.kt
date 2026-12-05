package dev.boy.finboy.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import dev.boy.finboy.core.api.Route
import dev.boy.finboy.core.api.RouteState
import dev.boy.finboy.core.data.PendingPlaybackEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch

/** Revalidates the active account and drains playback reports for the lifetime of the process. */
@OptIn(FlowPreview::class)
internal class SessionSync(
    scope: CoroutineScope,
    connectivityEvents: Flow<Unit>,
    accountKeys: Flow<String?>,
    activeAccountKey: () -> String?,
    route: StateFlow<RouteState>,
    pending: StateFlow<List<PendingPlaybackEvent>>,
    refreshSession: suspend (String) -> Unit,
    flushPending: suspend () -> Unit,
    refreshHome: suspend () -> Unit,
) {
    constructor(container: AppContainer, connectivityEvents: Flow<Unit>, scope: CoroutineScope) : this(
        scope, connectivityEvents, container.auth.session.map { it?.accountKey },
        { container.auth.session.value?.accountKey }, container.auth.routeState, container.playbackSyncOutbox.pending,
        { owner -> container.refreshSession(owner) }, container.playbackSyncOutbox::flushPending, container.library::refreshHome,
    )

    init {
        scope.launch {
            accountKeys.distinctUntilChanged().collectLatest { owner ->
                if (owner == null) return@collectLatest
                coroutineScope {
                    launch {
                        connectivityEvents.onStart { emit(Unit) }.debounce(300).collectLatest {
                            if (activeAccountKey() == owner) refreshSession(owner)
                        }
                    }
                    launch {
                        fun hasPending() = activeAccountKey() == owner &&
                            hasPendingPlaybackSync(owner, pending.value)
                        pending.collect {
                            if (hasPending()) retryPlaybackWithBackoff(
                                hasPending = ::hasPending,
                                replay = {
                                    if (route.value.route == Route.OFFLINE) {
                                        refreshSession(owner)
                                    } else {
                                        flushPending()
                                        if (activeAccountKey() == owner && !hasPending()) refreshHome()
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

internal fun defaultNetworkEvents(context: Context): Flow<Unit> = callbackFlow {
    val connectivity = requireNotNull(context.getSystemService(ConnectivityManager::class.java))
    val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) { trySend(Unit) }
        override fun onLost(network: Network) { trySend(Unit) }
    }
    connectivity.registerDefaultNetworkCallback(callback)
    awaitClose { connectivity.unregisterNetworkCallback(callback) }
}
