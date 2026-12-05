package dev.boy.finboy.player

import android.app.Application
import android.graphics.Bitmap
import okhttp3.mockwebserver.MockResponse
import okio.Buffer
import java.io.ByteArrayOutputStream
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.IntRect
import dev.boy.finboy.core.api.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class TrickplayTest {
    @get:Rule val tmp = TemporaryFolder()
    private val info = TrickplayInfo(32, 18, 2, 2, 32, 1000)
    @Test fun choosesClosestResolutionClampsFrameAndCropsSpecificTile() {
        val sizes = listOf(160, 300, 640).associate { it.toString() to info.copy(width = it) }
        val p = PlaybackPlan(movie.copy(trickplay = mapOf("source" to sizes)), PlaybackSourceKind.REMOTE_HLS, "media", "owner")
        assertEquals(300, p.trickplayInfo()?.width)
        assertEquals(TileFrame(1, IntRect(32, 18, 64, 36)), info.frameAt(7000))
        assertEquals(7, info.frameAt(Long.MAX_VALUE).tile)
        assertEquals(0, info.frameAt(-1).tile)
    }
    @Test fun realJpegIsDecodedAndCroppedByTheProductionLoader() = runTest {
        FixtureServer().use { s -> PlayerGraph(tmp.root, s).use { g ->
            g.connect()
            val bytes = ByteArrayOutputStream().use { stream ->
                val sheet = Bitmap.createBitmap(64, 36, Bitmap.Config.ARGB_8888)
                assertTrue(sheet.compress(Bitmap.CompressFormat.JPEG, 80, stream))
                stream.toByteArray()
            }
            s.server.enqueue(MockResponse().setHeader("Content-Type", "image/jpeg").setBody(Buffer().write(bytes)))
            val p = PlaybackPlan(movie.copy(trickplay = mapOf("source" to mapOf("32" to info))),
                PlaybackSourceKind.REMOTE_DIRECT, "url", g.repo().accountKey)
            val frame = TrickplayLoader(p, g.repo(), backgroundScope).frameAt(2000)!!
            assertEquals(64, frame.sheet.width)
            assertEquals(36, frame.sheet.height)
            assertEquals(IntRect(0, 18, 32, 36), frame.src)
        } }
    }
    @Test fun concurrentWaitersShareTileMissingIsMemoizedAndLruEvicts() = runTest {
        FixtureServer().use { s -> PlayerGraph(tmp.root, s).use { g ->
            g.connect()
            val p = PlaybackPlan(movie.copy(trickplay = mapOf("source" to mapOf("32" to info))),
                PlaybackSourceKind.LOCAL_FILE, "file", g.repo().accountKey)
            val loader = TrickplayLoader(p, g.repo(), backgroundScope, StandardTestDispatcher(testScheduler)) { ImageBitmap(64, 36) }
            s.enqueue("jpeg")
            val (a, b) = listOf(0L, 1000L).map { async { loader.frameAt(it) } }.awaitAll()
            assertSame(a!!.sheet, b!!.sheet)
            assertEquals("/Videos/movie-1/Trickplay/32/0.jpg?MediaSourceId=source", s.request().path)
            s.enqueue("", 404)
            assertNull(loader.frameAt(4000)); assertNull(loader.frameAt(4000))
            repeat(4) { s.enqueue("jpeg") }
            for (time in listOf(8000L, 12000L, 16000L, 0L)) assertNotNull(loader.frameAt(time))
            assertEquals(6, s.server.requestCount)
            g.auth.signOut()
            assertNull(loader.frameAt(0))
        } }
    }
}
