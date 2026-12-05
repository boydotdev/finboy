package dev.boy.finboy.settings

import coil.ImageLoader
import coil.annotation.ExperimentalCoilApi
import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes

@OptIn(ExperimentalCoilApi::class)
internal fun clearSettingsCache(cacheDir: File, imageLoader: ImageLoader) {
    check(!Files.isSymbolicLink(cacheDir.toPath())) { "Application cache directory is a symbolic link" }
    val root = cacheDir.canonicalFile.toPath()
    val diskCache = imageLoader.diskCache
    val coilDir = diskCache?.directory?.toFile()?.canonicalFile?.toPath()
    check(coilDir == null || (coilDir.startsWith(root) && coilDir != root)) {
        "Coil disk cache must be inside the application cache directory"
    }

    imageLoader.memoryCache?.clear()
    diskCache?.clear()
    // Coil clears its own entries and retains the active journal.
    Files.walkFileTree(root, object : SimpleFileVisitor<Path>() {
        override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult =
            if (dir == coilDir) FileVisitResult.SKIP_SUBTREE else FileVisitResult.CONTINUE

        // Without FOLLOW_LINKS, a symlink is removed without traversing its target.
        override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
            if (file != root) Files.deleteIfExists(file)
            return FileVisitResult.CONTINUE
        }

        override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult {
            if (exc !is NoSuchFileException) throw exc
            return FileVisitResult.CONTINUE
        }

        override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
            if (exc != null && exc !is NoSuchFileException) throw exc
            if (dir != root && coilDir?.startsWith(dir) != true) Files.deleteIfExists(dir)
            return FileVisitResult.CONTINUE
        }
    })
}
