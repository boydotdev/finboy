package dev.boy.finboy.settings

import android.app.Application
import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import coil.ImageLoader
import coil.annotation.ExperimentalCoilApi
import coil.disk.DiskCache
import coil.memory.MemoryCache
import java.nio.file.Files
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class SettingsCacheTest {
    @get:Rule val folder = TemporaryFolder()

    @OptIn(ExperimentalCoilApi::class)
    @Test fun clearsCoilAndCacheFilesWhilePreservingDurableFilesAndDownloads() {
        val cache = folder.newFolder("cache")
        val stale = cache.resolve("api/nested/response.json").apply {
            parentFile!!.mkdirs()
            writeText("cached")
        }
        val files = folder.newFolder("files")
        val durable = listOf("auth.json", "settings.json", "library.json", "playback-outbox.json", "finboy-downloads/index.json",
            "finboy-downloads/download/media.mp4").map { name ->
            files.resolve(name).apply {
                parentFile!!.mkdirs()
                writeText("durable")
            }
        }
        val link = cache.resolve("outside").toPath()
        Files.createSymbolicLink(link, files.toPath())

        val disk = DiskCache.Builder().directory(cache.resolve("coil")).maxSizeBytes(1024L * 1024).build()
        val loader = ImageLoader.Builder(ApplicationProvider.getApplicationContext<Application>()).diskCache(disk).build()
        try {
            val memory = requireNotNull(loader.memoryCache)
            val key = MemoryCache.Key("poster")
            memory[key] = MemoryCache.Value(Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888))
            assertNotNull(memory[key])
            val editor = requireNotNull(disk.openEditor("poster"))
            editor.metadata.toFile().writeText("metadata")
            editor.data.toFile().writeText("body")
            editor.commit()
            disk.openSnapshot("poster").use { assertNotNull(it) }

            clearSettingsCache(cache, loader)

            assertNull(memory[key])
            assertNull(disk.openSnapshot("poster"))
            assertFalse(stale.exists())
            assertFalse(Files.isSymbolicLink(link))
            assertTrue(cache.isDirectory)
            assertTrue(durable.all { it.readText() == "durable" })
            assertNotNull(disk.openEditor("poster")?.also { it.abort() })
        } finally {
            loader.shutdown()
        }
    }
}
