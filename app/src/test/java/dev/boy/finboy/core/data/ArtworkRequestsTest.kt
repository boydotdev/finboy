package dev.boy.finboy.core.data

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import coil.request.CachePolicy
import dev.boy.finboy.core.api.FixtureServer
import dev.boy.finboy.core.api.JellyfinApi
import dev.boy.finboy.core.api.JellyfinJson
import dev.boy.finboy.core.api.MediaItem
import dev.boy.finboy.core.api.Route
import dev.boy.finboy.core.api.ServerEndpointResolver
import dev.boy.finboy.core.api.ServerProfile
import java.io.File
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ArtworkRequestsTest {
    @get:Rule val files = TemporaryFolder()

    @Test fun audioPrimaryUsesOwnThenAlbumThenParentAndMatchesTheTag() {
        val set = JellyfinJson.decodeFromString<MediaItem>(FixtureServer.fixture("audio-set.json"))
        val parent = set.copy(parentPrimaryImageItemId = "fixture-parent", parentPrimaryImageTag = "fixture-other-cover")
        val album = parent.primaryArtwork()!!
        assertEquals(ArtworkRef("fixture-dj-album", "Primary", "fixture-album-cover", "LEHV6nWB2yk8pyo0adR*.7kCMdnj"), album)
        assertEquals(ArtworkRef(set.id, "Primary", "fixture-other-cover", "LKO2?U%2Tw=w]~RBVZRi};RPxuwH"),
            parent.copy(imageTags = mapOf("Primary" to "fixture-other-cover")).primaryArtwork())
        assertEquals("fixture-parent", parent.copy(albumId = null).primaryArtwork()?.itemId)
        assertNull(set.copy(albumId = null).primaryArtwork())
    }

    @Test fun directRemoteAndOfflineShareKeysAndOnlyOnlineRequestsCarryAuthorization() = runBlocking<Unit> {
        FixtureServer().use { fixture ->
            val primary = "https://fixture.invalid"
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                val original = chain.request()
                val request = if (original.url.host == "fixture.invalid") {
                    original.newBuilder().url(fixture.server.url(original.url.encodedPath)).build()
                } else original
                chain.proceed(request)
            }.build()
            val api = JellyfinApi(client)
            val auth = AuthRepository(File(files.root, "auth.json"), api, ServerEndpointResolver(api))
            fixture.enqueueFixture("public-info.json")
            fixture.enqueueFixture("authentication.json")
            val session = auth.authenticateWithPassword(
                ServerProfile("fixture-server", primary, fixture.url, "fixture-server"), "fixture", "synthetic")
            val owner = session.accountKey
            val artwork = ArtworkRequests(ApplicationProvider.getApplicationContext(), api, auth)
            fun request() = requireNotNull(artwork.request(owner, "film", "Backdrop", "tag", 1200))
            fun logo() = requireNotNull(artwork.request(owner, "series", "Logo", "logo-tag", 720))
            val directLogo = logo()
            val direct = request()
            val set = JellyfinJson.decodeFromString<MediaItem>(FixtureServer.fixture("audio-set.json"))
            val cover = artwork.request(owner, set.primaryArtwork()!!, 600)!!
            val coverUrl = cover.data.toString().toHttpUrl()
            assertEquals("/Items/fixture-dj-album/Images/Primary", coverUrl.encodedPath)
            assertEquals("fixture-album-cover", coverUrl.queryParameter("tag"))
            assertEquals("$owner|fixture-dj-album|Primary|fixture-album-cover|600", cover.diskCacheKey)
            assertEquals(cover.diskCacheKey, cover.memoryCacheKey?.key)
            assertFalse(cover.data.toString().contains(session.accessToken))
            assertEquals(Route.DIRECT, auth.routeState.value.route)
            assertTrue(direct.headers["Authorization"] == api.authorization(session.accessToken))
            assertEquals(api.imageUrl(fixture.url, "film", "Backdrop", "tag", 1200), direct.data)

            fixture.enqueue("", 503)
            fixture.enqueueFixture("public-info.json")
            assertEquals(Route.REMOTE, auth.resolveEndpoint().route)
            val remote = request()
            assertTrue(remote.headers["Authorization"] == direct.headers["Authorization"])
            assertEquals(api.imageUrl(primary, "film", "Backdrop", "tag", 1200), remote.data)

            fixture.enqueue("", 503)
            fixture.enqueue("", 503)
            assertEquals(Route.OFFLINE, auth.resolveEndpoint().route)
            val offline = request()
            val offlineLogo = logo()
            val logoUrl = directLogo.data.toString().toHttpUrl()
            assertEquals("/Items/series/Images/Logo", logoUrl.encodedPath)
            assertEquals("Png", logoUrl.queryParameter("format"))
            assertEquals("720", logoUrl.queryParameter("maxWidth"))
            assertNull(logoUrl.queryParameter("fillWidth"))
            assertEquals("${owner}|series|Logo|logo-tag|720", directLogo.diskCacheKey)
            assertEquals(directLogo.diskCacheKey, offlineLogo.diskCacheKey)
            assertEquals(directLogo.memoryCacheKey, offlineLogo.memoryCacheKey)
            assertEquals(CachePolicy.DISABLED, offlineLogo.networkCachePolicy)
            assertNull(offlineLogo.headers["Authorization"])
            assertEquals(remote.data, offline.data)
            assertTrue(offline.headers["Authorization"] == null)
            assertEquals(CachePolicy.DISABLED, offline.networkCachePolicy)
            val key = "$owner|film|Backdrop|tag|1200"
            for (result in listOf(direct, remote, offline)) {
                assertEquals(key, result.memoryCacheKey?.key)
                assertEquals(key, result.diskCacheKey)
                assertFalse(result.data.toString().contains(session.accessToken))
            }
            assertNull(artwork.request("unknown", "film", "Backdrop", "tag", 1200))
        }
    }
}
