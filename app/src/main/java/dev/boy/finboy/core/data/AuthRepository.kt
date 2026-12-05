package dev.boy.finboy.core.data

import dev.boy.finboy.core.api.*
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable

@Serializable
data class AuthSession(val server: ServerProfile, val userId: String, val userName: String, val accessToken: String) {
    val accountKey: String get() = "${server.serverId}:$userId"
    override fun toString(): String = "AuthSession(server=$server, userId=$userId, userName=$userName, accessToken=<redacted>)"
}

@Serializable
private data class AuthState(val activeAccountKey: String? = null, val sessions: List<AuthSession> = emptyList(), val servers: List<ServerProfile> = emptyList())

data class SavedAccount(val accountKey: String, val server: ServerProfile, val userId: String, val userName: String)
private data class AuthContext(val session: AuthSession?, val route: RouteState)
private class QuickConnectChallenge(val server: ServerProfile, val url: String, val secret: String)

class AuthRepository(private val file: File, private val api: JellyfinApi, private val resolver: ServerEndpointResolver) {
    private val store = DiskStore(file, AuthState.serializer(), AuthState())
    private var saved = store.read()
    private val mutex = Mutex()
    private val quickConnectChallenge = AtomicReference<QuickConnectChallenge?>(null)
    private val mutableSession = MutableStateFlow(saved.sessions.firstOrNull { it.accountKey == saved.activeAccountKey })
    private val mutableServers = MutableStateFlow(saved.servers)
    private val mutableRoute = MutableStateFlow(RouteState(serverId = mutableSession.value?.server?.serverId))
    @Volatile private var activeContext = AuthContext(mutableSession.value, mutableRoute.value)
    private val mutableAccounts = MutableStateFlow(saved.sessions.map { SavedAccount(it.accountKey, it.server, it.userId, it.userName) })
    val accounts: StateFlow<List<SavedAccount>> = mutableAccounts.asStateFlow()
    val session: StateFlow<AuthSession?> = mutableSession.asStateFlow()
    val servers: StateFlow<List<ServerProfile>> = mutableServers.asStateFlow()
    val routeState: StateFlow<RouteState> = mutableRoute.asStateFlow()

    suspend fun discover(primaryUrl: String, directUrl: String? = null): ServerProfile {
        val primary = EndpointSecurity.baseUrl(primaryUrl)
        require(EndpointSecurity.allowsPrimary(primary)) { "Primary server URL must use HTTPS or a private network address" }
        val info = api.publicInfo(primary.toString(), timeoutMillis = DISCOVERY_TIMEOUT_MILLIS)
        require(info.id.isNotBlank()) { "Server did not provide an identity" }
        val direct = directUrl?.takeIf { it.isNotBlank() }?.let { EndpointSecurity.baseUrl(it).toString() }
        if (direct != null) {
            try { resolver.probeDirectUrl(direct, info.id) }
            catch (e: CancellationException) { throw e }
            catch (_: IOException) { /* Optional direct transport can be unavailable away from LAN/tailnet. */ }
        }
        return ServerProfile(info.id, primary.toString().trimEnd('/'), direct?.trimEnd('/'), info.id, info.serverName)
    }

    suspend fun probeDirectUrl(url: String, expectedServerId: String? = null): PublicSystemInfo = resolver.probeDirectUrl(url, expectedServerId)
    suspend fun probePrimaryUrl(url: String, expectedServerId: String? = null): PublicSystemInfo = resolver.probePrimaryUrl(url, expectedServerId)
    suspend fun quickConnectEnabled(server: ServerProfile): Boolean = api.quickConnectEnabled(authUrl(server))
    suspend fun startQuickConnect(server: ServerProfile): QuickConnectResult = mutex.withLock {
        quickConnectChallenge.set(null)
        val url = authUrl(server)
        val result = api.initiateQuickConnect(url)
        require(result.secret.isNotBlank() && result.code.isNotBlank()) { "Server returned an incomplete Quick Connect code" }
        quickConnectChallenge.set(QuickConnectChallenge(server, url, result.secret))
        result
    }

    suspend fun pollQuickConnect(server: ServerProfile, secret: String): QuickConnectResult {
        val challenge = requireQuickConnectChallenge(server, secret)
        return api.connectQuickConnect(challenge.url, challenge.secret)
    }

    suspend fun authenticateWithQuickConnect(server: ServerProfile, secret: String): AuthSession = mutex.withLock {
        val challenge = requireQuickConnectChallenge(server, secret)
        try {
            saveAuthentication(challenge.server, api.authenticateWithQuickConnect(challenge.url, challenge.secret), challenge.url)
        } finally {
            quickConnectChallenge.compareAndSet(challenge, null)
        }
    }

    internal fun discardQuickConnect(server: ServerProfile, secret: String) {
        matchingQuickConnectChallenge(server, secret)?.let {
            quickConnectChallenge.compareAndSet(it, null)
        }
    }

    private fun requireQuickConnectChallenge(server: ServerProfile, secret: String): QuickConnectChallenge =
        requireNotNull(matchingQuickConnectChallenge(server, secret)) {
            "Quick Connect challenge is no longer active"
        }

    private fun matchingQuickConnectChallenge(server: ServerProfile, secret: String): QuickConnectChallenge? =
        quickConnectChallenge.get()?.takeIf { it.server == server && it.secret == secret }

    suspend fun authenticateWithPassword(server: ServerProfile, username: String, password: String): AuthSession = mutex.withLock {
        val url = authUrl(server)
        saveAuthentication(server, api.authenticateByName(url, username, password), url)
    }

    private suspend fun authUrl(server: ServerProfile): String {
        val route = resolver.resolve(server)
        return route.url ?: throw IOException("Server is offline")
    }

    private suspend fun saveAuthentication(server: ServerProfile, result: AuthenticationResult, url: String): AuthSession {
        require(result.serverId == server.serverId && result.accessToken.isNotBlank() && result.user.id.isNotBlank()) { "Authentication response identity is invalid" }
        val session = AuthSession(server, result.user.id, result.user.name, result.accessToken)
        val next = saved.copy(activeAccountKey = session.accountKey,
            sessions = saved.sessions.filterNot { it.accountKey == session.accountKey } + session,
            servers = saved.servers.filterNot { it.serverId == server.serverId } + server)
        commit(next, RouteState(if (url == server.directUrl) Route.DIRECT else Route.REMOTE, url, server.serverId))
        return session
    }

    suspend fun switchServer(serverId: String) = mutex.withLock {
        val selected = saved.sessions.lastOrNull { it.server.id == serverId || it.server.serverId == serverId || it.accountKey == serverId }
            ?: throw IllegalArgumentException("No saved account for this server")
        commit(saved.copy(activeAccountKey = selected.accountKey), RouteState(serverId = selected.server.serverId))
        publishRoute(resolver.resolve(selected.server))
    }

    suspend fun switchAccount(accountKey: String) = switchServer(accountKey)

    /** Update dual endpoints for a saved identity without removing its accounts or downloads. */
    suspend fun updateServer(server: ServerProfile) = mutex.withLock {
        require(saved.servers.any { it.serverId == server.serverId }) { "Unknown server" }
        val resolved = resolver.resolve(server)
        val route = if (session.value?.server?.serverId == server.serverId) resolved else activeContext.route
        commit(saved.copy(servers = saved.servers.map { if (it.serverId == server.serverId) server else it },
            sessions = saved.sessions.map { if (it.server.serverId == server.serverId) it.copy(server = server) else it }), route)
    }

    suspend fun signOut() = mutex.withLock {
        commit(saved.copy(activeAccountKey = null, sessions = saved.sessions.filterNot { it.accountKey == saved.activeAccountKey }), RouteState())
    }

    suspend fun resolveEndpoint(): RouteState = mutex.withLock {
        val active = session.value
        val next = if (active == null) RouteState() else resolver.resolve(active.server)
        publishRoute(next)
        next
    }

    /** Does not initiate network calls. Call resolveEndpoint on startup/connectivity changes. */
    fun credentials(): ApiCredentials = credentials(activeContext)

    private fun credentials(context: AuthContext): ApiCredentials {
        val active = context.session ?: throw IOException("Not signed in")
        val route = context.route
        if (route.serverId != active.server.serverId || route.route == Route.OFFLINE || route.url == null) throw IOException("Server is offline")
        return ApiCredentials(route.url, active.accessToken, active.userId, route.route)
    }

    /** Snapshot identity and credentials together; no second read can cross an account switch. */
    fun credentialsFor(accountKey: String): ApiCredentials? {
        val context = activeContext
        return if (context.session?.accountKey == accountKey) runCatching { credentials(context) }.getOrNull() else null
    }

    private fun publishRoute(route: RouteState) {
        activeContext = AuthContext(mutableSession.value, route)
        mutableRoute.value = route
    }

    private suspend fun commit(next: AuthState, route: RouteState) = withContext(NonCancellable) {
        store.write(next)
        saved = next
        val selected = next.sessions.firstOrNull { it.accountKey == next.activeAccountKey }
        activeContext = AuthContext(selected, route)
        mutableRoute.value = route
        mutableServers.value = next.servers
        mutableAccounts.value = next.sessions.map { SavedAccount(it.accountKey, it.server, it.userId, it.userName) }
        mutableSession.value = selected
    }
}
