package dev.boy.finboy.browse

import dev.boy.finboy.core.api.ItemPage
import dev.boy.finboy.core.api.LibraryView
import dev.boy.finboy.core.api.MediaItem
import dev.boy.finboy.core.data.BrowseQuery
import dev.boy.finboy.core.data.DownloadSnapshot

enum class LibrarySort(val label: String, internal val field: String, internal val order: String) {
    RECENT("Recently added", "DateCreated", "Descending"),
    TITLE("Title A–Z", "SortName", "Ascending"),
    YEAR("Release Year", "ProductionYear,SortName", "Descending"),
    RUNTIME("Runtime", "Runtime", "Ascending"),
    UNPLAYED("Unplayed First", "IsPlayed,SortName", "Ascending"),
}

enum class LibraryFilter(val label: String, internal val field: String? = null) {
    ALL("All"), UNPLAYED("Unplayed", "IsUnplayed"), DOWNLOADED("Downloaded"), FAVORITES("Favorites", "IsFavorite"),
}

internal enum class LibraryFormat(val aspect: Float, val types: List<String>) {
    MOVIES(2f / 3f, listOf("Movie")), SHOWS(2f / 3f, listOf("Series")),
    VIDEO(16f / 9f, listOf("Video", "Movie")), MUSIC_VIDEOS(16f / 9f, listOf("MusicVideo")),
    MUSIC(16f / 9f, listOf("Audio")), MIXED(2f / 3f, emptyList()),
}

internal fun LibraryView.libraryFormat(): LibraryFormat = when {
    collectionType.equals("musicvideos", true) -> LibraryFormat.MUSIC_VIDEOS
    name.trim().equals("YT", true) || name.trim().equals("YouTube", true) -> LibraryFormat.VIDEO
    name.trim().equals("Sets", true) -> LibraryFormat.MUSIC
    else -> when (collectionType?.lowercase()) {
        "movies" -> LibraryFormat.MOVIES
        "tvshows" -> LibraryFormat.SHOWS
        "music" -> LibraryFormat.MUSIC
        "homevideos" -> LibraryFormat.VIDEO
        else -> LibraryFormat.MIXED
    }
}

internal fun libraryQuery(view: LibraryView, sort: LibrarySort, filter: LibraryFilter, genre: String?) =
    BrowseQuery(parentId = view.id, limit = 100, sortBy = sort.field, sortOrder = sort.order,
        filters = listOfNotNull(filter.field), genres = listOfNotNull(genre), includeItemTypes = view.libraryFormat().types)

private val MediaItem.alphabeticalName get() = sortName?.takeIf { it.isNotBlank() } ?: name

internal fun scrubberIndex(items: List<MediaItem>, letter: Char, bySeries: Boolean = false) = items.indexOfFirst {
    val name = if (bySeries) it.seriesName ?: it.alphabeticalName else it.alphabeticalName
    val initial = name.trimStart().firstOrNull()?.uppercaseChar()
    (initial?.takeIf { ch -> ch in 'A'..'Z' } ?: '#') == letter
}

/** Offsets count server rows, even when two pages contain the same item. */
internal data class LibraryPages(val pages: Map<Int, ItemPage> = emptyMap()) {
    val items = pages.toSortedMap().values.flatMap { it.items }.distinctBy { it.id }

    fun nextOffset(limit: Int): Int? {
        val offset = pages.keys.maxOrNull() ?: return null
        val last = pages.getValue(offset)
        val next = offset + last.items.size
        return next.takeIf { last.items.isNotEmpty() &&
            (if (last.totalRecordCount > 0) next < last.totalRecordCount else last.items.size == limit) }
    }

    fun boundaryChanged(offset: Int, page: ItemPage): Boolean {
        val previous = pages[offset] ?: return false
        return previous.totalRecordCount != page.totalRecordCount || previous.items.map { it.id } != page.items.map { it.id }
    }

    fun replace(offset: Int, page: ItemPage): LibraryPages {
        if (pages[offset] == page) return this
        // A refreshed boundary can shift the following pages. Request them again as needed.
        val retained = if (boundaryChanged(offset, page)) pages.filterKeys { it <= offset } else pages
        return LibraryPages(retained + (offset to page))
    }
}

/** Check current user data even for server-filtered pages: local playback can change a cached row. */
internal fun List<MediaItem>.matchingUserFilter(filter: LibraryFilter): List<MediaItem> = when (filter) {
    LibraryFilter.UNPLAYED -> filterNot { it.userData.played }
    LibraryFilter.FAVORITES -> filter { it.userData.isFavorite }
    else -> this
}

internal fun MediaItem.libraryParentIds() = listOfNotNull(parentId, seriesId, seasonId, albumId)

/** Follow cached folders, seasons and series. An episode can sit several parents below a view. */
internal suspend fun cachedAncestorMembers(
    parentIds: Set<String>, knownMembers: Set<String>, readItem: suspend (String) -> MediaItem?,
): Set<String> {
    val resolved = knownMembers.associateWith { true }.toMutableMap()
    val visiting = mutableSetOf<String>()
    suspend fun belongs(id: String): Boolean {
        resolved[id]?.let { return it }
        if (!visiting.add(id)) return false
        val matches = readItem(id)?.libraryParentIds()?.any { belongs(it) } == true
        visiting.remove(id)
        resolved[id] = matches
        return matches
    }
    return parentIds.filterTo(mutableSetOf()) { belongs(it) }
}

internal fun libraryDownloadItems(
    view: LibraryView, views: List<LibraryView>, snapshot: DownloadSnapshot,
    members: Set<String>,
): List<MediaItem> {
    val viewIds = views.mapTo(hashSetOf()) { it.id }
    return snapshot.completed.asSequence().map { it.item }.distinctBy { it.id }.filter { item ->
        val family = item.libraryParentIds()
        val libraryId = family.firstOrNull { it in viewIds }
        if (libraryId != null) libraryId == view.id else item.id in members || family.any { it in members }
    }.toList()
}

internal fun List<MediaItem>.sortedDownloads(view: LibraryView, sort: LibrarySort, genre: String?): List<MediaItem> {
    val byTitle = compareBy<MediaItem> { it.alphabeticalName.lowercase() }.thenBy { it.id }
    val shows = view.libraryFormat() == LibraryFormat.SHOWS
    val episodeOrder = compareBy<MediaItem> { it.parentIndexNumber ?: Int.MAX_VALUE }
        .thenBy { it.indexNumber ?: Int.MAX_VALUE }.then(byTitle)
    val tieBreaker = if (shows) episodeOrder else byTitle
    val comparator = when (sort) {
        LibrarySort.TITLE -> byTitle
        LibrarySort.RECENT -> compareByDescending<MediaItem> { it.dateCreated }.then(tieBreaker)
        LibrarySort.YEAR -> compareByDescending<MediaItem> { it.productionYear }.then(tieBreaker)
        LibrarySort.RUNTIME -> compareBy<MediaItem> { it.runTimeTicks }.then(tieBreaker)
        LibrarySort.UNPLAYED -> compareBy<MediaItem> { it.userData.played }.then(tieBreaker)
    }
    val sorted = filter { genre == null || genre in it.genres }.sortedWith(comparator)
    if (!shows) return sorted
    // The selected sort orders episodes and ranks series by their first matching episode.
    // For A–Z, the index navigates series names.
    val groups = sorted.groupBy { it.seriesId ?: it.seriesName ?: it.id }.values
    return if (sort == LibrarySort.TITLE) groups.sortedBy { it.first().seriesName.orEmpty().lowercase() }.flatten()
        else groups.flatten()
}
