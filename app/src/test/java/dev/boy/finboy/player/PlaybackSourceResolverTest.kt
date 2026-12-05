package dev.boy.finboy.player

import dev.boy.finboy.core.api.*
import dev.boy.finboy.core.data.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PlaybackSourceResolverTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun localHlsWithExistingSidecarsAndDirectFileNeverContactServer() = runBlocking {
        FixtureServer().use { server -> PlayerGraph(tmp.root, server).use { g ->
            val resolver = PlaybackSourceResolver(g.repo(), g.downloads)
            val sub = tmp.newFile("en.vtt").apply { writeText("WEBVTT\n") }
            g.downloads.add(movie, tmp.newFile("index.m3u8").apply { writeText("#EXTM3U") },
                listOf(LocalSubtitle(sub.path, "en", streamIndex = 4, isDefault = true), LocalSubtitle("/missing")))
            val plan = resolver.resolve(movie.id)
            assertTrue(plan.isOffline)
            assertEquals(PlaybackSourceKind.LOCAL_HLS, plan.kind)
            assertEquals("4", plan.sidecarSubtitles.single().id)
            g.downloads.add(movie, tmp.newFile("media.mp4").apply { writeText("fixture") })
            assertEquals(PlaybackSourceKind.LOCAL_FILE, resolver.resolve(movie.id).kind)
            assertEquals(0, server.server.requestCount)
        } }
    }

    @Test fun twoCompletedCopiesUseTheMetadataOfTheResolvedDownload() = runBlocking {
        FixtureServer().use { server -> PlayerGraph(tmp.root, server).use { g ->
            val olderFile = tmp.newFile("older.mp4").apply { writeText("first copy") }
            val newerFile = tmp.newFile("newer.mp4").apply { writeText("second copy") }
            val newerItem = movie.copy(name = "Newest copy")
            val older = LocalPlayableMedia(movie.id, "fixture-server", olderFile.toURI().toString(), movie,
                mediaSourceId = "older-source", downloadId = "older", posterUri = "file:///older/poster.png",
                backdropUri = "file:///older/backdrop.png")
            val newer = LocalPlayableMedia(movie.id, "fixture-server", newerFile.toURI().toString(), newerItem,
                mediaSourceId = "newer-source", downloadId = "newer", backdropUri = "file:///newer/backdrop.png")
            g.downloads.snapshot.value = DownloadSnapshot(listOf(
                DownloadEntry("older", DownloadRequest(movie, selectedAudioStreamIndex = 1),
                    DownloadStatus.COMPLETED, localMedia = older, height = 480),
                DownloadEntry("newer", DownloadRequest(newerItem, selectedAudioStreamIndex = 2),
                    DownloadStatus.COMPLETED, localMedia = newer, height = 1080),
            ))
            g.downloads.media[movie.id] = newer
            val resolver = PlaybackSourceResolver(g.repo(), g.downloads)
            val plan = resolver.resolve(movie.id)
            assertEquals(newer.uri, plan.uri)
            assertEquals(newerItem, plan.item)
            assertEquals("newer-source", plan.mediaSourceId)
            assertEquals(2, plan.selectedAudioIndex)
            assertEquals("Downloaded · 1080p", plan.qualityDetail)
            assertEquals(newer.backdropUri, plan.artworkUri)

            val exact = resolver.resolve(movie.id, VideoTrackSelection(downloadId = "older", localOnly = true))
            assertEquals(older.uri, exact.uri)
            assertEquals(1, exact.selectedAudioIndex)
            assertEquals("Downloaded · 480p", exact.qualityDetail)
            assertEquals(older.posterUri, exact.artworkUri)

            val fallback = resolver.resolve(movie.id, VideoTrackSelection(downloadId = "missing"))
            assertEquals(newer.uri, fallback.uri)

            g.downloads.media[movie.id] = newer.copy(downloadId = null)
            assertEquals("Downloaded · 480p", resolver.resolve(movie.id).qualityDetail)
            assertEquals(0, server.server.requestCount)
        } }
    }

    @Test fun localOnlyNeverStreamsOrSubstitutesForAnUnavailableRequestedDownload() = runBlocking {
        FixtureServer().use { server -> PlayerGraph(tmp.root, server).use { g ->
            g.connect()
            val resolver = PlaybackSourceResolver(g.repo(), g.downloads)
            g.downloads.add(movie, tmp.newFile("valid.mp4").apply { writeText("downloaded copy") })
            val missingCopy = episode("missing", 1, 1)
            g.downloads.add(missingCopy, tmp.newFile("empty.mp4"))

            for ((itemId, selection) in listOf(
                movie.id to VideoTrackSelection(downloadId = "unknown", localOnly = true),
                missingCopy.id to VideoTrackSelection(downloadId = missingCopy.id, localOnly = true),
                missingCopy.id to VideoTrackSelection(localOnly = true),
            )) {
                val error = runCatching { resolver.resolve(itemId, selection) }.exceptionOrNull()
                assertTrue(error is PlaybackUnavailableException)
                assertEquals("The download is missing or unavailable for offline playback.", error?.message)
            }
            assertEquals(0, server.server.requestCount)
        } }
    }

    @Test fun offlineTrackChoicesUseSavedSidecarsAndFallBackForUnavailableTracks() = runBlocking {
        FixtureServer().use { server -> PlayerGraph(tmp.root, server).use { g ->
            val english = tmp.newFile("english.vtt").apply { writeText("WEBVTT\n") }
            val spanish = tmp.newFile("spanish.vtt").apply { writeText("WEBVTT\n") }
            val sidecars = listOf(LocalSubtitle(english.path, "eng", streamIndex = 3, isDefault = true),
                LocalSubtitle(spanish.path, "spa", streamIndex = 4))
            val item = movie.copy(mediaSources = listOf(
                MediaSourceInfo("saved", defaultAudioStreamIndex = 1, mediaStreams = listOf(
                    MediaStream(1, "Audio", "aac"), MediaStream(2, "Audio", "aac"),
                    MediaStream(3, "Subtitle", "webvtt", language = "eng"),
                    MediaStream(4, "Subtitle", "webvtt", language = "spa"),
                    MediaStream(5, "Subtitle", "webvtt", language = "fra", isExternal = true),
                    MediaStream(6, "Subtitle", "subrip", language = "deu"),
                )),
                MediaSourceInfo("other", mediaStreams = listOf(MediaStream(3, "Subtitle", "webvtt", language = "spa"))),
            ))
            g.downloads.add(item, tmp.newFile("tracks.mp4").apply { writeText("fixture") }, sidecars)
            val resolver = PlaybackSourceResolver(g.repo(), g.downloads)

            val selected = resolver.resolve(item.id, audioStreamIndex = 2, subtitleStreamIndex = 4, mediaSourceId = "saved")
            assertEquals(2, selected.selectedAudioIndex)
            assertEquals(spanish.toURI().toString(), selected.selectedSidecar?.uri)

            val embedded = resolver.resolve(item.id, subtitleStreamIndex = 6, mediaSourceId = "saved")
            assertEquals(6, embedded.selectedSubtitleIndex)
            assertNull(embedded.selectedSidecar)

            val fallback = resolver.resolve(item.id, audioStreamIndex = 99, subtitleStreamIndex = 5)
            assertEquals(1, fallback.selectedAudioIndex)
            assertEquals(english.toURI().toString(), fallback.selectedSidecar?.uri)

            val languageMatch = resolver.resolve(item.id, audioStreamIndex = 2, subtitleStreamIndex = 3, mediaSourceId = "other")
            assertEquals(1, languageMatch.selectedAudioIndex)
            assertEquals(spanish.toURI().toString(), languageMatch.selectedSidecar?.uri)

            g.downloads.add(item, tmp.newFile("tracks.m3u8").apply { writeText("#EXTM3U") }, sidecars)
            val off = resolver.resolve(item.id, audioStreamIndex = 2, subtitleStreamIndex = -1)
            assertEquals(1, off.selectedAudioIndex)
            assertEquals(-1, off.selectedSubtitleIndex)
            assertNull(off.selectedSidecar)
            assertTrue(off.subtitleOptions.none { it.selected })
            assertEquals(0, server.server.requestCount)
        } }
    }

    @Test fun downloadedResumeUsesNewestPendingPositionOnlyForBoundOwner() = runBlocking {
        FixtureServer().use { s -> PlayerGraph(tmp.root, s).use { g ->
            val stop = PendingPlaybackEvent("1", "owner", movie.id, 240_000_000L, true, false, PlaybackEventKind.STOPPED, 1)
            var pending = listOf(stop, stop.copy(accountKey = "different", positionTicks = 90_000_000L))
            val resolver = PlaybackSourceResolver(g.repo("owner"), g.downloads,
                localProgress = { it.withPendingProgress("owner", pending) })
            g.downloads.add(movie, tmp.newFile("local").apply { writeText("fixture") })
            assertEquals(24_000L, resumePosition(resolver.resolve(movie.id).item))
            pending += stop.copy(completed = true)
            val watched = resolver.resolve(movie.id).item
            assertTrue(watched.userData.played)
            assertEquals(0L, resumePosition(watched))
            assertEquals(0, s.server.requestCount)
        } }
    }

    @Test fun missingOfflineBundleShowsDownloadMessage() = runBlocking {
        FixtureServer().use { s -> PlayerGraph(tmp.root, s).use { g ->
            val result = runCatching { PlaybackSourceResolver(g.repo(), g.downloads).resolve(movie.id) }
            assertEquals(OFFLINE_MESSAGE, (result.exceptionOrNull() as PlaybackUnavailableException).userMessage)
            assertEquals(0, s.server.requestCount)
        } }
    }
    @Test fun staleFileFallsThroughToAutoDirectWithBoundStreamParameters() = runBlocking {
        FixtureServer().use { s -> PlayerGraph(tmp.root, s).use { g ->
            g.connect()
            g.downloads.add(movie, tmp.newFile("empty"))
            s.enqueue(JellyfinJson.encodeToString(movie))
            s.enqueue("""{"MediaSources":[{"Id":"source","SupportsDirectPlay":true}],"PlaySessionId":"session"}""")
            val plan = PlaybackSourceResolver(g.repo(), g.downloads).resolve(movie.id)
            assertEquals(PlaybackSourceKind.REMOTE_DIRECT, plan.kind)
            assertTrue(plan.uri.contains("/Videos/movie-1/stream?Static=true"))
            listOf("MediaSourceId=source", "PlaySessionId=session", "DeviceId=player-device").forEach { assertTrue(plan.uri.contains(it)) }
            s.request()
            assertTrue(JellyfinJson.parseToJsonElement(s.request().body.readUtf8()).jsonObject.getValue("EnableDirectPlay").jsonPrimitive.boolean)
        } }
    }

    @Test fun onlineDirectPlayUsesTheRequestedSourceAndTracks() = runBlocking {
        FixtureServer().use { server -> PlayerGraph(tmp.root, server).use { g ->
            g.connect()
            val first = MediaSourceInfo("first", supportsDirectPlay = true)
            val selected = MediaSourceInfo("selected", supportsDirectPlay = true, mediaStreams = listOf(
                MediaStream(1, "Audio", "aac"), MediaStream(2, "Audio", "aac"),
                MediaStream(3, "Subtitle", "webvtt"),
            ))
            val sources = listOf(first, selected)
            server.enqueue(JellyfinJson.encodeToString(movie.copy(mediaSources = sources)))
            server.enqueue(JellyfinJson.encodeToString(PlaybackInfo(sources, "session")))
            val plan = PlaybackSourceResolver(g.repo(), g.downloads).resolve(movie.id,
                audioStreamIndex = 2, subtitleStreamIndex = 3, mediaSourceId = selected.id)
            server.request()
            val request = JellyfinJson.decodeFromString<PlaybackInfoRequest>(server.request().body.readUtf8())
            assertEquals(selected.id, request.mediaSourceId)
            assertEquals(2, request.audioStreamIndex)
            assertEquals(3, request.subtitleStreamIndex)
            assertEquals(selected.id, plan.mediaSourceId)
            assertEquals(2, plan.selectedAudioIndex)
            assertEquals(3, plan.selectedSidecar?.streamIndex)
        } }
    }

    @Test fun fixedPresetCopiesOnlySourcesWithinBothCaps() = runBlocking {
        FixtureServer().use { server -> PlayerGraph(tmp.root, server).use { g ->
            g.connect()
            val resolver = PlaybackSourceResolver(g.repo(), g.downloads)
            val video = MediaStream(0, "Video", "h264", width = 1280, height = 720)
            val audio = MediaStream(1, "Audio", "aac")
            val fitting = MediaSourceInfo("source", bitrate = 3_900_000, mediaStreams = listOf(video, audio),
                supportsDirectPlay = true, transcodingUrl = "/Videos/movie-1/master.m3u8")
            val oversized = listOf(
                fitting.copy(bitrate = 4_100_000),
                fitting.copy(mediaStreams = listOf(video.copy(width = 1920), audio)),
                fitting.copy(mediaStreams = listOf(video.copy(height = 1080), audio)),
                fitting.copy(bitrate = null),
            )
            for ((index, source) in (listOf(fitting) + oversized).withIndex()) {
                val item = movie.copy(id = "capped-$index", mediaSources = listOf(source))
                server.enqueue(JellyfinJson.encodeToString(item))
                server.enqueue(JellyfinJson.encodeToString(PlaybackInfo(listOf(source), "session")))
                val plan = resolver.resolve(item.id, StreamQuality.P720)
                val fits = source == fitting
                assertEquals(if (fits) PlaybackSourceKind.REMOTE_DIRECT else PlaybackSourceKind.REMOTE_HLS, plan.kind)
                server.request()
                val request = JellyfinJson.decodeFromString<PlaybackInfoRequest>(server.request().body.readUtf8())
                assertEquals(fits, request.enableDirectPlay)
                assertEquals(fits, request.enableDirectStream)
                assertEquals(fits, request.allowVideoStreamCopy)
                assertEquals(4_000_000, request.maxStreamingBitrate)
                assertEquals(4_000_000, request.deviceProfile.maxStaticBitrate)
            }
        } }
    }

    @Test fun surroundAudioUsesDeviceDecoderOrRequestsAacWhileCopyingVideo() = runBlocking {
        FixtureServer().use { server -> PlayerGraph(tmp.root, server).use { g ->
            g.connect()
            val codecs = mapOf("eac3" to "audio/eac3", "ac3" to "audio/ac3", "dts" to "audio/vnd.dts")
            val decoderSupport = listOf(true to true, false to true, false to false)
            for ((codec, expectedMime) in codecs) for ((audioSupported, videoSupported) in decoderSupport) {
                val audio = MediaStream(2, "Audio", codec, channels = 6, sampleRate = 48000)
                val videoCodec = when (codec) {
                    "eac3" -> "av1"
                    "dts" -> "vp9"
                    else -> "h264"
                }
                val source = MediaSourceInfo("source", bitrate = 3_900_000, defaultAudioStreamIndex = 1,
                    mediaStreams = listOf(MediaStream(0, "Video", videoCodec, width = 1280, height = 720),
                        MediaStream(1, "Audio", "aac"), audio),
                    supportsDirectPlay = true, transcodingUrl = "/Videos/movie-1/master.m3u8")
                val resolver = PlaybackSourceResolver(g.repo(), g.downloads, supportsDecoding = { mime, stream ->
                    when (stream.type) {
                        "Video" -> {
                            assertEquals(if (videoCodec == "av1") "video/av01" else "video/x-vnd.on2.vp9", mime)
                            assertEquals(videoCodec, stream.codec)
                            videoSupported
                        }
                        else -> {
                            assertEquals(expectedMime, mime)
                            assertEquals(audio, stream)
                            audioSupported
                        }
                    }
                })
                val item = movie.copy(id = "$codec-$audioSupported-$videoSupported", mediaSources = listOf(source))
                server.enqueue(JellyfinJson.encodeToString(item))
                server.enqueue(JellyfinJson.encodeToString(PlaybackInfo(listOf(source), "session")))
                val plan = resolver.resolve(item.id, StreamQuality.P720, audioStreamIndex = audio.index)
                assertEquals(if (audioSupported) PlaybackSourceKind.REMOTE_DIRECT else PlaybackSourceKind.REMOTE_HLS, plan.kind)
                server.request()
                val request = JellyfinJson.decodeFromString<PlaybackInfoRequest>(server.request().body.readUtf8())
                assertEquals(audioSupported, request.enableDirectPlay)
                assertEquals(audioSupported, request.allowAudioStreamCopy)
                assertTrue(request.allowVideoStreamCopy)
                assertEquals(audioSupported, request.deviceProfile.directPlayProfiles.first().audioCodec!!.split(',').contains(codec))
                val transcode = request.deviceProfile.transcodingProfiles.first()
                assertEquals("aac", transcode.audioCodec)
                val expectedVideoCodecs = if (videoCodec == "h264" || !videoSupported) "hevc,h264" else "hevc,h264,$videoCodec"
                assertEquals(expectedVideoCodecs, transcode.videoCodec)
            }
        } }
    }

    @Test fun cappedBurnInNegotiatesHeightAndSanitizesMediaAndSubtitleUrls() = runBlocking {
        FixtureServer().use { s -> PlayerGraph(tmp.root, s).use { g ->
            g.connect()
            val src = MediaSourceInfo("source-1", mediaStreams = listOf(MediaStream(3, "Subtitle", "pgssub")))
            s.enqueue(JellyfinJson.encodeToString(movie.copy(mediaSources = listOf(src))))
            s.enqueueFixture("player-capped.json")
            val p = PlaybackSourceResolver(g.repo(), g.downloads).resolve(movie.id, StreamQuality.P720, 1, 3)
            assertEquals(PlaybackSourceKind.REMOTE_HLS, p.kind)
            assertTrue(p.burnedInSubtitle)
            assertFalse(p.uri.contains("sample"))
            assertFalse(p.sidecarSubtitles.single().uri.contains("sample"))
            assertTrue(p.subtitleOptions.single { it.selected }.label.contains("burned in"))
            s.request()
            val req = JellyfinJson.decodeFromString<PlaybackInfoRequest>(s.request().body.readUtf8())
            assertFalse(req.enableDirectPlay || req.enableDirectStream)
            assertEquals(4_000_000, req.maxStreamingBitrate)
            assertEquals("source-1", req.mediaSourceId)
            assertEquals(3, req.subtitleStreamIndex)
            assertEquals(1, req.audioStreamIndex)
            assertTrue(req.deviceProfile.directPlayProfiles.isEmpty())
            assertEquals(mapOf("Height" to "720", "Width" to "1280"), req.deviceProfile.codecProfiles.single().conditions.associate { it.property to it.value })
        } }
    }
    @Test fun audioNegotiationFailureUsesAacStream() = runBlocking {
        FixtureServer().use { s -> PlayerGraph(tmp.root, s).use { g ->
            g.connect()
            s.enqueue(JellyfinJson.encodeToString(movie.copy(type = "Audio")))
            s.enqueue("", 503)
            val p = PlaybackSourceResolver(g.repo(), g.downloads).resolve(movie.id)
            assertTrue(p.isAudio && p.uri.contains("/Audio/movie-1/stream.m4a"))
            assertTrue(p.uri.contains("160000"))
        } }
    }
    @Test fun onlySameOriginVttUsesDeliveryUrlAndArtworkUsesTaggedOwner() = runBlocking {
        FixtureServer().use { server -> PlayerGraph(tmp.root, server).use { g ->
            g.connect()
            val streams = listOf("/valid.vtt?api_key=fixture", "/original.srt", "https://elsewhere.invalid/unsafe.vtt",
                "http://[").mapIndexed { index, url -> MediaStream(index, "Subtitle", "srt", deliveryUrl = url) }
            server.enqueue(JellyfinJson.encodeToString(movie))
            server.enqueue(JellyfinJson.encodeToString(PlaybackInfo(listOf(MediaSourceInfo("src", supportsDirectPlay = true,
                mediaStreams = streams)))))
            val plan = PlaybackSourceResolver(g.repo(), g.downloads).resolve(movie.id)
            assertTrue(plan.sidecarSubtitles.first().uri.endsWith("/valid.vtt"))
            plan.sidecarSubtitles.drop(1).forEach { sub ->
                assertTrue(sub.uri.endsWith("/Videos/movie-1/src/Subtitles/${sub.streamIndex}/Stream.vtt"))
            }
            val tagged = movie.copy(albumId = "album", albumPrimaryImageTag = "a", seriesId = "series", seriesPrimaryImageTag = "s")
            val repo = g.repo()
            assertTrue(repo.artwork(tagged.copy(imageTags = mapOf("Primary" to "p")))!!.contains("/Items/movie-1/Images/Primary"))
            val albumUrl = repo.artwork(tagged)!!.toHttpUrl()
            assertTrue(albumUrl.encodedPath.endsWith("/Items/album/Images/Primary"))
            assertEquals("a", albumUrl.queryParameter("tag"))
            assertEquals("600", albumUrl.queryParameter("fillWidth"))
            assertTrue(repo.artwork(tagged.copy(albumPrimaryImageTag = null))!!.contains("/Items/series/Images/Primary"))
        } }
    }

    @Test fun persistedLiveStopWinsOverOldBundleWhenReopenedOffline() = runBlocking {
        FixtureServer().use { server ->
            val longMovie = movie.copy(runTimeTicks = 72_000_000_000L)
            PlayerGraph(tmp.root, server).use { g ->
                g.connect()
                server.enqueue(JellyfinJson.encodeToString(longMovie))
                g.library.itemDetail(movie.id)
                server.enqueue(); server.enqueue()
                val worker = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO + kotlinx.coroutines.Job())
                try {
                    val queue = ReportQueue(worker, kotlinx.coroutines.Dispatchers.IO) { fail("Report failed") }
                    val repo = g.repo()
                    val recorder = g.outbox.bindToCurrentAccount()
                    val reporter = PlaybackReporter(PlaybackPlan(longMovie, PlaybackSourceKind.REMOTE_DIRECT, "url", recorder.accountKey),
                        repo, recorder, queue, { false }, g.outbox::flushPending, g.library::updateLocalProgress, { 0 })
                    reporter.started(0, false); reporter.stopped(1_200_000, false)
                    val done = kotlinx.coroutines.CompletableDeferred<Unit>()
                    queue.submit { done.complete(Unit) }; done.await()
                    assertTrue(g.outbox.pending.value.isEmpty())
                } finally { worker.coroutineContext[kotlinx.coroutines.Job]?.cancel() }
            }
            val before = server.server.requestCount
            PlayerGraph(tmp.root, server).use { cold ->
                val repo = cold.repo()
                cold.downloads.add(longMovie, tmp.newFile("copy.mp4").apply { writeText("fixture") })
                val plan = PlaybackSourceResolver(repo, cold.downloads, ownerActive = repo::ownerActive,
                    localProgress = { repo.localProgress(it, cold.outbox) }).resolve(movie.id)
                assertEquals(1_200_000L, resumePosition(plan.item))
                assertEquals(before, server.server.requestCount)
            }
        }
    }

}
