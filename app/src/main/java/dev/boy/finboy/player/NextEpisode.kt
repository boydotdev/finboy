package dev.boy.finboy.player

import dev.boy.finboy.core.data.thumbArtwork
import dev.boy.finboy.core.api.MediaItem
import dev.boy.finboy.core.data.DownloadManager
import kotlinx.coroutines.*

internal data class NextCandidate(val item: MediaItem, val offline: Boolean)
internal class NextEpisodeResolver(private val repository: PlayerRepository, private val downloads: DownloadManager,
    private val io: CoroutineDispatcher = Dispatchers.IO) {
    private val order = compareBy<MediaItem>({ it.parentIndexNumber }, { it.indexNumber })
    suspend fun next(item: MediaItem, plan: PlaybackPlan): NextCandidate? = withContext(io) {
        val series = item.seriesId ?: return@withContext null
        if (item.indexNumber == null || item.parentIndexNumber == null || !repository.ownerActive() ||
            plan.accountKey != repository.accountKey) return@withContext null
        fun playable(id: String) = downloads.localPlayableFor(id)?.playableFile() != null
        if (repository.isOnline()) {
            try {
                val next = nextOnline(item, series)
                if (next != null && repository.ownerActive()) return@withContext NextCandidate(next, playable(next.id))
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { /* A failed online lookup falls back to downloaded episodes. */ }
        }
        localNext(item)
    }

    suspend fun revalidate(item: MediaItem, candidate: NextCandidate?): NextCandidate? {
        if (!repository.ownerActive()) return null
        if (repository.isOnline()) return candidate
        return withContext(io) {
            if (candidate != null && downloads.localPlayableFor(candidate.item.id)?.playableFile() != null)
                candidate.copy(offline = true)
            else localNext(item)
        }
    }
    private fun localNext(item: MediaItem): NextCandidate? {
        val series = item.seriesId ?: return null
        if (item.indexNumber == null || item.parentIndexNumber == null || !repository.ownerActive()) return null
        return downloads.snapshot.value.completed.asSequence().map { it.item }.filter { it.seriesId == series && it.id != item.id &&
            it.indexNumber != null && it.parentIndexNumber != null && order.compare(it, item) > 0 }.sortedWith(order)
            .firstOrNull { downloads.localPlayableFor(it.id)?.playableFile() != null }?.let { NextCandidate(it, true) }
    }
    private suspend fun nextOnline(item: MediaItem, series: String): MediaItem? {
        val season = item.seasonId ?: item.parentId ?: return null
        repository.seasonEpisodes(series, season).filter { it.id != item.id && (it.indexNumber ?: -1) > item.indexNumber!! }
            .minByOrNull { it.indexNumber!! }?.let { return it }
        for (s in repository.seriesSeasons(series).filter { (it.indexNumber ?: -1) > item.parentIndexNumber!! }.sortedBy { it.indexNumber }) {
            repository.seasonEpisodes(series, s.id).filter { it.indexNumber != null }.minByOrNull { it.indexNumber!! }?.let { return it }
        }
        return null
    }
}
internal class NextUpCountdown(private val scope: CoroutineScope, private val show: (NextUpState?) -> Unit,
    private val advance: () -> Unit) {
    private var job: Job? = null
    private var visible = false
    private var autoPlay = false
    private var dismissed = false
    fun update(candidate: NextCandidate?, inWindow: Boolean, auto: Boolean) {
        if (!inWindow || candidate == null) { if (visible) clear(); return }
        if (dismissed || visible && autoPlay == auto) return
        job?.cancel()
        autoPlay = auto
        visible = true
        val card = NextUpState(
            title = candidate.item.name,
            subtitle = candidate.item.playerSubtitle(next = true),
            secondsRemaining = if (auto) 10 else null,
            offline = candidate.offline,
            episodeId = candidate.item.id,
            artwork = candidate.item.thumbArtwork(),
        )
        show(card)
        if (auto) job = scope.launch {
            for (seconds in 9 downTo 0) {
                delay(1000)
                show(card.copy(secondsRemaining = seconds))
            }
            advance()
        }
    }
    fun dismiss() { dismissed = true; clear() }
    fun reset() { dismissed = false; clear() }
    private fun clear() { job?.cancel(); job = null; visible = false; show(null) }
}
