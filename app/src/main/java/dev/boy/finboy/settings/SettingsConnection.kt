package dev.boy.finboy.settings

import dev.boy.finboy.core.api.JellyfinApiException
import dev.boy.finboy.core.api.ServerProfile
import dev.boy.finboy.core.data.AuthRepository
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.serialization.SerializationException

internal class SettingsConnection(private val auth: AuthRepository) {
    suspend fun test(serverId: String, endpoints: SettingsEndpoints): ConnectionProbeState {
        val direct = endpoints.directUrl?.let { probe(it, serverId, primary = false) }
        if (direct is Probe.Verified) return ConnectionProbeState.Success(ConnectionRoute.DIRECT, direct.latencyMs)

        val primary = probe(endpoints.primaryUrl, serverId, primary = true)
        return when {
            primary is Probe.Verified -> ConnectionProbeState.Success(ConnectionRoute.REMOTE, primary.latencyMs)
            primary == Probe.WrongIdentity || direct == Probe.WrongIdentity ->
                ConnectionProbeState.Error("An endpoint answered for a different Jellyfin server.")
            else -> ConnectionProbeState.Error("Couldn’t reach this Jellyfin server. Check the endpoint URLs and try again.")
        }
    }

    /** Returns an inline error, or null after the verified endpoints have been persisted. */
    suspend fun save(accountKey: String, server: ServerProfile, endpoints: SettingsEndpoints): String? {
        if (auth.session.value?.accountKey != accountKey || auth.session.value?.server != server) {
            return "The active server changed. Reopen the endpoint editor and try again."
        }

        when (probe(endpoints.primaryUrl, server.serverId, primary = true)) {
            is Probe.Verified -> Unit
            Probe.WrongIdentity -> return "The primary endpoint belongs to a different Jellyfin server."
            else -> return "Couldn’t verify the primary endpoint. Check the URL and try again."
        }

        if (endpoints.directUrl != null) {
            when (probe(endpoints.directUrl, server.serverId, primary = false)) {
                Probe.WrongIdentity -> return "The direct endpoint belongs to a different Jellyfin server."
                Probe.InvalidResponse -> return "The direct endpoint answered without a verifiable Jellyfin identity."
                Probe.Unavailable, is Probe.Verified -> Unit
            }
        }
        if (auth.session.value?.accountKey != accountKey || auth.session.value?.server != server) {
            return "The active server changed. Reopen the endpoint editor and try again."
        }
        auth.updateServer(server.copy(primaryUrl = endpoints.primaryUrl, directUrl = endpoints.directUrl))
        return null
    }

    private suspend fun probe(url: String, serverId: String, primary: Boolean): Probe {
        val started = System.nanoTime()
        return try {
            if (primary) auth.probePrimaryUrl(url, expectedServerId = serverId)
            else auth.probeDirectUrl(url, expectedServerId = serverId)
            Probe.Verified(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started))
        } catch (_: JellyfinApiException) {
            Probe.InvalidResponse
        } catch (_: SerializationException) {
            Probe.InvalidResponse
        } catch (_: IllegalArgumentException) {
            Probe.WrongIdentity
        } catch (_: IOException) {
            Probe.Unavailable
        }
    }

    private sealed interface Probe {
        data class Verified(val latencyMs: Long) : Probe
        data object Unavailable : Probe
        data object WrongIdentity : Probe
        data object InvalidResponse : Probe
    }
}
