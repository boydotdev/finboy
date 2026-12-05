package dev.boy.finboy.core.data

import dev.boy.finboy.core.api.MediaItem

// Persist descriptions and stream selection independently from transient transport data.
internal fun MediaItem.offlineMetadata(): MediaItem = copy(
    path = null,
    mediaStreams = mediaStreams.map { it.copy(deliveryUrl = null) },
    mediaSources = mediaSources.map { source ->
        source.copy(path = null, transcodingUrl = null, directStreamUrl = null, openToken = null,
            requiredHttpHeaders = emptyMap(), mediaStreams = source.mediaStreams.map { it.copy(deliveryUrl = null) })
    },
)
