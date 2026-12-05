package dev.boy.finboy.player

import dev.boy.finboy.core.api.ApiCredentials
import dev.boy.finboy.core.api.EndpointSecurity
import dev.boy.finboy.core.api.JellyfinApi
import java.io.IOException
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.junit.Assert.*
import org.junit.Test

class MediaTransportPolicyTest {
    @Test fun cleartextMediaIsLimitedToPrivateNetworkHosts() {
        val hosts = setOf("localhost", "127.0.0.1", "10.0.2.2", "192.168.1.20", "10.0.0.5", "172.16.4.2", "100.101.102.103", "jellyfin.local")
        for (host in hosts) {
            assertTrue(host, EndpointSecurity.allowsCleartext(host))
            val baseUrl = "http://$host:8096"
            val credentials = ApiCredentials(baseUrl, "test-token", "test-user")
            assertEquals("$baseUrl/Videos/movie/stream".toHttpUrl(),
                JellyfinApi().mediaRequest(credentials, "Videos/movie/stream").url)
        }
        assertThrows(IllegalArgumentException::class.java) {
            EndpointSecurity.validate("http://203.0.113.27:8096/".toHttpUrl())
        }
        assertThrows(IllegalArgumentException::class.java) {
            EndpointSecurity.validate("http://media.example.com:8096/".toHttpUrl())
        }
    }

    @Test fun mediaRequestKeepsRangeAndDropsDuplicateCredentialFields() {
        val api = JellyfinApi()
        val account = ApiCredentials("https://media.example.invalid/jellyfin", "test-token", "test-user")
        val factory = AuthorizedMediaCallFactory(api) { account }
        val request = factory.newCall(Request.Builder()
            .url("${account.baseUrl}/piece?API_KEY=sample&ApiKey=sample&access_token=sample&x-emby-token=sample&x-mediabrowser-token=sample&Part=1#part")
            .header("Range", "bytes=12-23")
            .header("X-Emby-Token", "unused-fixture")
            .header("X-MediaBrowser-Token", "unused-fixture")
            .header("X-Emby-Authorization", "unused-fixture")
            .build()).request()
        assertEquals("${account.baseUrl}/piece?Part=1", request.url.toString())
        assertEquals("bytes=12-23", request.header("Range"))
        assertEquals(api.authorization(account.accessToken), request.header("Authorization"))
        assertNull(request.header("X-Emby-Token"))
        assertNull(request.header("X-MediaBrowser-Token"))
        assertNull(request.header("X-Emby-Authorization"))
        assertFalse(api.httpClient.followRedirects)
        assertFalse(api.httpClient.followSslRedirects)
    }

    @Test fun mediaCallsRequireTheActiveServerMount() {
        val api = JellyfinApi()
        var account: ApiCredentials? = ApiCredentials("https://media.example.invalid/jellyfin", "test-token", "test-user")
        val factory = AuthorizedMediaCallFactory(api) { account }
        val media = Request.Builder().url("https://media.example.invalid/jellyfin/video").build()
        assertEquals(media.url, factory.newCall(media).request().url)
        val unrelated = Request.Builder().url("https://media.example.invalid/another-service/video").build()
        assertThrows(IOException::class.java) { factory.newCall(unrelated) }
        account = null
        assertThrows(IOException::class.java) { factory.newCall(media) }
    }
}
