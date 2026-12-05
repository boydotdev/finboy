package dev.boy.finboy.core.api

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable

@Serializable
data class ServerProfile(val id: String, val primaryUrl: String, val directUrl: String? = null, val serverId: String, val name: String = "Jellyfin")

enum class Route { DIRECT, REMOTE, OFFLINE }
data class RouteState(val route: Route = Route.OFFLINE, val url: String? = null, val serverId: String? = null)

class ServerEndpointResolver(private val api: JellyfinApi) {
    private val mutableState = MutableStateFlow(RouteState())
    val state: StateFlow<RouteState> = mutableState.asStateFlow()

    suspend fun probeDirectUrl(url: String, expectedServerId: String? = null): PublicSystemInfo =
        probe(url, expectedServerId, DIRECT_PROBE_TIMEOUT_MILLIS)

    internal suspend fun probePrimaryUrl(url: String, expectedServerId: String?): PublicSystemInfo {
        require(EndpointSecurity.allowsPrimary(EndpointSecurity.baseUrl(url))) { "Primary server URL must use HTTPS or a private network address" }
        return probe(url, expectedServerId, PRIMARY_PROBE_TIMEOUT_MILLIS)
    }

    private suspend fun probe(url: String, expectedServerId: String?, timeoutMillis: Long): PublicSystemInfo {
        val info = api.publicInfo(url, timeoutMillis = timeoutMillis)
        require(info.id.isNotBlank() && (expectedServerId == null || info.id == expectedServerId)) { "Server identity did not match" }
        return info
    }

    suspend fun resolve(profile: ServerProfile): RouteState {
        require(profile.serverId.isNotBlank()) { "A verified server identity is required" }
        val primary = EndpointSecurity.baseUrl(profile.primaryUrl)
        require(EndpointSecurity.allowsPrimary(primary)) { "Primary server URL must use HTTPS or a private network address" }
        val direct = profile.directUrl
        val result = when {
            direct != null && matches(direct, profile.serverId, DIRECT_PROBE_TIMEOUT_MILLIS) ->
                RouteState(Route.DIRECT, direct, profile.serverId)
            matches(profile.primaryUrl, profile.serverId, PRIMARY_PROBE_TIMEOUT_MILLIS) ->
                RouteState(Route.REMOTE, profile.primaryUrl, profile.serverId)
            else -> RouteState(Route.OFFLINE, serverId = profile.serverId)
        }
        mutableState.value = result
        return result
    }

    private suspend fun matches(url: String, id: String, timeoutMillis: Long): Boolean = try {
        probe(url, id, timeoutMillis)
        true
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        false
    }
}
