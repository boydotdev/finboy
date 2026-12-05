package dev.boy.finboy.core.data

import dev.boy.finboy.core.api.FixtureServer
import dev.boy.finboy.core.api.ChapterInfo
import dev.boy.finboy.core.api.JellyfinJson
import dev.boy.finboy.core.api.MediaItem
import dev.boy.finboy.core.api.MediaSourceInfo
import dev.boy.finboy.core.api.MediaStream
import dev.boy.finboy.core.api.PersonInfo
import dev.boy.finboy.core.api.ServerProfile
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class AudioPositionRepositoryTest {
    @get:Rule val temp = TemporaryFolder()
    private val owner = AuthSession(ServerProfile("Fixture", "https://fixture.invalid", serverId = "server"), "a", "A", "token")
    private val other = owner.copy(userId = "b")
    private val auth = MutableStateFlow<AuthSession?>(owner)
    private val set = JellyfinJson.decodeFromString<MediaItem>(FixtureServer.fixture("audio-set.json"))

    @Test fun persistsAndReopensScrubbedPositionsForTheActiveOwnerOnly() = runTest {
        val file = temp.root.resolve("audio-positions.json")
        val repo = AudioPositionRepository(file, auth, { 4_000L }, backgroundScope)
        val privateTrack = MediaStream(deliveryUrl = "private-delivery")
        val item = set.copy(overview = "Long description", people = listOf(PersonInfo(name = "DJ")),
            chapters = listOf(ChapterInfo(name = "Opening")), path = "private-path", mediaStreams = listOf(privateTrack), mediaSources = listOf(
            MediaSourceInfo(path = "private-source", openToken = "private-token", directStreamUrl = "private-direct",
                transcodingUrl = "private-transcode", requiredHttpHeaders = mapOf("Authorization" to "private-header"),
                mediaStreams = listOf(privateTrack)),
        ))
        val first = repo.begin(owner.accountKey, item, null)
        assertNull(first.start.await().positionMs)
        first.capture(33_000, item.durationMs, closing = true)
        val saved = repo.positions.first { it.isNotEmpty() }.getValue(set.id)
        assertEquals(33_000L, saved.positionMs)
        assertEquals(4_000L, saved.updatedAt)
        assertEquals(set.name, saved.item.name)
        assertEquals(set.primaryArtwork(), saved.item.primaryArtwork())
        val json = file.readText()
        for (omitted in listOf("private-", "MediaSources", "MediaStreams", "People", "Chapters", "Overview", "UserData")) {
            assertFalse(omitted, json.contains(omitted))
        }

        auth.value = other
        assertTrue(repo.positions.value.isEmpty())
        assertTrue(repo.positions.first().isEmpty())
        val second = repo.begin(other.accountKey, set, null)
        assertNull(second.start.await().positionMs)
        second.capture(77_000, set.durationMs, closing = true)
        repo.positions.first { it.isNotEmpty() }

        val reopened = AudioPositionRepository(file, auth, scope = backgroundScope)
        assertEquals(77_000L, reopened.positions.value.getValue(set.id).positionMs)
        auth.value = owner
        assertEquals(saved, reopened.positions.value.getValue(set.id))
        auth.value = null
        assertTrue(reopened.positions.value.isEmpty())
        reopened.forget(owner.accountKey)
        auth.value = owner
        assertTrue(reopened.positions.value.isEmpty())
        auth.value = other
        assertEquals(77_000L, reopened.positions.value.getValue(set.id).positionMs)
    }

    @Test fun opensLegacyFullSnapshotsAndKeepsTheirArtworkAndPosition() = runTest {
        val file = temp.root.resolve("positions")
        val full = set.copy(overview = "Legacy description", people = listOf(PersonInfo(name = "DJ")),
            chapters = listOf(ChapterInfo(name = "Opening")), mediaStreams = listOf(MediaStream(type = "Audio")))
        val serialized = JellyfinJson.encodeToString(AudioPosition(30_000, set.durationMs, 1, full))
        file.writeText("""{"accounts":{"${owner.accountKey}":{"${set.id}":$serialized}}}""")
        val reopened = AudioPositionRepository(file, auth, scope = backgroundScope)
        val saved = reopened.positions.value.getValue(set.id)
        assertNull(saved.item.overview)
        assertTrue(saved.item.chapters.isEmpty() && saved.item.people.isEmpty() && saved.item.mediaStreams.isEmpty())
        assertEquals(set.primaryArtwork(), saved.item.primaryArtwork())
        assertEquals(30_000L, reopened.begin(owner.accountKey, set, null).start.await().positionMs)
    }

    @Test fun keepsTheHundredMostRecentlyUpdatedEntries() = runTest {
        var time = 0L
        val repo = AudioPositionRepository(temp.root.resolve("positions"), auth, { ++time }, backgroundScope)
        repeat(100) { index ->
            repo.begin(owner.accountKey, set.copy(id = "$index"), null)
                .capture(20_000, set.durationMs, closing = true)
        }
        repo.begin(owner.accountKey, set.copy(id = "0"), null).capture(30_000, set.durationMs, closing = true)
        repo.begin(owner.accountKey, set, null).capture(20_000, set.durationMs, closing = true)
        val saved = repo.positions.first { set.id in it }
        assertEquals(100, saved.size)
        assertFalse("1" in saved)
        assertEquals(30_000L, saved.getValue("0").positionMs)
        val marker = set.copy(id = "reset")
        repo.begin(owner.accountKey, marker, 0).start.await()
        assertTrue(repo.entries.value.getValue(marker.id).cleared)
        assertEquals(100, repo.entries.value.size)
        assertEquals(99, repo.positions.value.size)
        assertFalse("2" in repo.entries.value)
        repeat(100) { index ->
            repo.begin(owner.accountKey, set.copy(id = "later-$index"), null)
                .capture(20_000, set.durationMs, closing = true)
        }
        repo.entries.first { "later-99" in it }
        assertFalse(marker.id in repo.entries.value)
    }

    @Test fun preservesACorruptFileBeforeWritingItsReplacement() = runTest {
        val file = temp.newFile("audio-positions.json").apply { writeText("broken fixture") }
        val repo = AudioPositionRepository(file, auth, scope = backgroundScope)
        assertTrue(repo.positions.value.isEmpty())
        repo.begin(owner.accountKey, set, null).capture(10_000, set.durationMs, closing = true)
        repo.positions.first { it.isNotEmpty() }
        val recovery = temp.root.listFiles()!!.single { it.name.startsWith(".audio-positions.json.recovery-") }
        assertEquals("broken fixture", recovery.readText())
        assertEquals(repo.positions.value, AudioPositionRepository(file, auth, scope = backgroundScope).positions.value)
    }

    @Test fun capturesRespectEligibilityAndFinishBoundaries() = runTest {
        val repo = AudioPositionRepository(temp.root.resolve("positions"), auth, scope = backgroundScope)
        fun begin(item: MediaItem = set, start: Long? = null) = repo.begin(owner.accountKey, item, start)
        val original = begin()
        original.capture(20_000, 299_999)
        assertNull(begin().start.await().positionMs)
        val measured = begin(set.copy(runTimeTicks = null))
        measured.capture(10_000, 300_000, closing = true)
        val successor = begin()
        assertEquals(10_000L, successor.start.await().positionMs)
        successor.capture(285_000, 300_000, closing = true)
        assertEquals(0L, begin().start.await().positionMs)
        assertTrue(repo.positions.value.isEmpty())

        val almostFinished = begin()
        almostFinished.capture(284_999, 300_000, closing = true)
        assertEquals(284_999L, begin().start.await().positionMs)
        val rewound = begin()
        rewound.capture(9_999, 300_000, closing = true)
        assertEquals(0L, begin().start.await().positionMs)
        val movie = set.copy(id = "movie", type = "Movie", mediaType = "Video")
        begin(movie).capture(30_000, movie.durationMs, closing = true)
        assertNull(begin(movie).start.await().positionMs)
    }

    @Test fun staleCaptureCannotReplaceTheSuccessorsCheckpoint() = runTest {
        val repo = AudioPositionRepository(temp.root.resolve("positions"), auth, scope = backgroundScope)
        val original = repo.begin(owner.accountKey, set, null)
        val successor = repo.begin(owner.accountKey, set, null)
        successor.capture(42_000, set.durationMs)
        original.capture(75_000, set.durationMs, closing = true)
        val next = repo.begin(owner.accountKey, set, null)
        assertEquals(42_000L, next.start.await().positionMs)
    }
}
