package dev.boy.finboy.core.data

import dev.boy.finboy.core.api.MediaItem

data class ArtworkRef(val itemId: String, val imageType: String, val tag: String?, val blurHash: String?)

private fun MediaItem.art(owner: String?, type: String, tag: String?): ArtworkRef? {
    if (owner.isNullOrBlank() || tag.isNullOrBlank()) return null
    return ArtworkRef(owner, type, tag, imageBlurHashes[type]?.get(tag))
}

fun MediaItem.primaryArtwork(): ArtworkRef? =
    art(id, "Primary", imageTags["Primary"])
        ?: if (isAudio) {
            art(albumId, "Primary", albumPrimaryImageTag)
                ?: art(parentPrimaryImageItemId, "Primary", parentPrimaryImageTag)
        } else {
            art(seriesId, "Primary", seriesPrimaryImageTag)
                ?: art(parentPrimaryImageItemId, "Primary", parentPrimaryImageTag)
        }

fun MediaItem.backdropArtwork(): ArtworkRef? =
    art(id, "Backdrop", backdropImageTags.firstOrNull())
        ?: art(parentBackdropItemId, "Backdrop", parentBackdropImageTags.firstOrNull())
        ?: art(id, "Thumb", imageTags["Thumb"])
        ?: art(parentThumbItemId, "Thumb", parentThumbImageTag)
        ?: primaryArtwork()

fun MediaItem.thumbArtwork(): ArtworkRef? =
    art(id, "Thumb", imageTags["Thumb"])
        ?: art(id, "Backdrop", backdropImageTags.firstOrNull())
        ?: art(parentThumbItemId, "Thumb", parentThumbImageTag)
        ?: art(parentBackdropItemId, "Backdrop", parentBackdropImageTags.firstOrNull())
        ?: primaryArtwork()

fun MediaItem.logoArtwork(): ArtworkRef? =
    art(id, "Logo", imageTags["Logo"])
        ?: art(parentLogoItemId, "Logo", parentLogoImageTag)
