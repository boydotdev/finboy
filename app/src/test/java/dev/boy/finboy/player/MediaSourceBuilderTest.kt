package dev.boy.finboy.player

import android.app.Application
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.extractor.*
import androidx.media3.extractor.ts.AdtsExtractor
import androidx.media3.extractor.text.CueDecoder
import java.io.ByteArrayOutputStream
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.*
import dev.boy.finboy.core.api.MediaHttpRequest
import okhttp3.OkHttpClient
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class MediaSourceBuilderTest {
    @Test fun progressiveAudioBuildsASeekMapForKnownLengthAdts() {
        // MPEG-4 AAC LC, 44.1 kHz, stereo, 32 bytes per ADTS frame.
        val header = byteArrayOf(0xff.toByte(), 0xf1.toByte(), 0x50, 0x80.toByte(), 0x04, 0x1f, 0xfc.toByte())
        val bytes = ByteArray(32 * 1_100)
        repeat(1_100) { header.copyInto(bytes, it * 32) }

        fun seekMap(audio: Boolean): SeekMap {
            val extractor = progressiveExtractors(audio).createExtractors().filterIsInstance<AdtsExtractor>().single()
            var map: SeekMap? = null
            extractor.init(object : ExtractorOutput {
                override fun track(id: Int, type: Int): TrackOutput = DiscardingTrackOutput()
                override fun endTracks() = Unit
                override fun seekMap(seekMap: SeekMap) { map = seekMap }
            })
            val input = DefaultExtractorInput(bytes.inputStream()::read, 0, bytes.size.toLong())
            try {
                assertTrue(extractor.sniff(input))
                input.resetPeekPosition()
                while (extractor.read(input, PositionHolder()) == Extractor.RESULT_CONTINUE) Unit
                return requireNotNull(map)
            } finally { extractor.release() }
        }

        val audioMap = seekMap(audio = true)
        assertTrue(audioMap.isSeekable)
        assertTrue(audioMap.getSeekPoints(10_000_000L).first.position > 0)
        assertFalse(seekMap(audio = false).isSeekable)
    }

    @Test fun sidecarProducesTimedMedia3CuesWithSelectableTrackIdentity() {
        val extractor = subtitleExtractor(SidecarSubtitle("7", "captions.vtt", "English", "en", "text/vtt", 7, true))
        val captions = mutableListOf<Pair<Long, String>>()
        val bytes = ByteArrayOutputStream()
        var outputFormat: Format? = null
        val output = object : TrackOutput by DiscardingTrackOutput() {
            override fun format(format: Format) { outputFormat = format }
            override fun sampleData(data: ParsableByteArray, length: Int) {
                val chunk = ByteArray(length)
                data.readBytes(chunk, 0, length)
                bytes.write(chunk)
            }
            override fun sampleMetadata(timeUs: Long, flags: Int, size: Int, offset: Int, cryptoData: TrackOutput.CryptoData?) {
                val cues = CueDecoder().decode(timeUs, bytes.toByteArray(), 0, size)
                captions += cues.cues.map { cues.startTimeUs to it.text.toString() }
                bytes.reset()
            }
        }
        extractor.init(object : ExtractorOutput {
            override fun track(id: Int, type: Int): TrackOutput { assertEquals(C.TRACK_TYPE_TEXT, type); return output }
            override fun endTracks() = Unit
            override fun seekMap(seekMap: SeekMap) = Unit
        })
        val vtt = "WEBVTT\n\n00:00:01.000 --> 00:00:03.000\nFixture caption\n".encodeToByteArray()
        val reader = vtt.inputStream()
        val input = DefaultExtractorInput(reader::read, 0, vtt.size.toLong())
        try {
            var result = Extractor.RESULT_CONTINUE
            repeat(10) { if (result == Extractor.RESULT_CONTINUE) result = extractor.read(input, PositionHolder()) }
            assertEquals(Extractor.RESULT_END_OF_INPUT, result)
            assertEquals("application/x-media3-cues", outputFormat?.sampleMimeType)
            assertEquals("finboy-sub-7", outputFormat?.id)
            assertEquals("en", outputFormat?.language)
            assertEquals(C.SELECTION_FLAG_DEFAULT, outputFormat?.selectionFlags)
            assertTrue(captions.contains(1_000_000L to "Fixture caption"))
        } finally { extractor.release() }
    }

    @Test fun media3ConstructsFileAndHttpGraphsWithExtractedCaptionSources() {
        val requests = mutableListOf<MediaHttpRequest>()
        val builder = MediaSourceBuilder { _, request -> requests += request; OkHttpClient() }
        for (kind in PlaybackSourceKind.entries) {
            val local = kind.name.startsWith("LOCAL")
            val plan = PlaybackPlan(movie, kind, if (local) "file:///bundle/media" else "https://fixture.invalid/media", "owner")
            assertEquals(local, builder.describe(plan).fileOnly)
            val result = builder.build(plan)
            assertTrue(if (kind.name.endsWith("HLS")) result is HlsMediaSource else result is ProgressiveMediaSource)
            val sub = SidecarSubtitle("2", plan.uri + ".vtt", "English", "en", "text/vtt", 2, true)
            val sidecars = listOf(sub, sub.copy(id = "3", streamIndex = 3))
            assertEquals(0, builder.describe(plan.copy(sidecarSubtitles = sidecars)).subtitles)
            val selected = plan.copy(sidecarSubtitles = sidecars, selectedSubtitleIndex = 2)
            assertEquals(1, builder.describe(selected).subtitles)
            assertTrue(builder.build(selected) is MergingMediaSource)
            val expected = when (kind) {
                PlaybackSourceKind.LOCAL_FILE, PlaybackSourceKind.LOCAL_HLS -> emptyList()
                PlaybackSourceKind.REMOTE_HLS -> listOf(MediaHttpRequest.TRANSCODED, MediaHttpRequest.TRANSCODED, MediaHttpRequest.BASE)
                else -> listOf(MediaHttpRequest.STATIC, MediaHttpRequest.STATIC, MediaHttpRequest.BASE)
            }
            assertEquals(expected, requests)
            requests.clear()
        }
        for (item in listOf(movie, movie.copy(type = "Audio"))) {
            builder.build(PlaybackPlan(item, PlaybackSourceKind.REMOTE_PROGRESSIVE, "https://fixture.invalid/media", "owner",
                playMethod = "Transcode"))
        }
        assertEquals(listOf(MediaHttpRequest.TRANSCODED, MediaHttpRequest.TRANSCODED), requests)
    }
}
