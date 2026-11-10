package androidx.media3.exoplayer.source

import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi

/**
 * Wholphin fork: [ProgressiveMediaSource.Factory.enableLazyLoadingWithSingleTrack] is package-private
 * in media3, but [DefaultMediaSourceFactory] relies on it for side-loaded subtitles (the file is only
 * fetched when the track is selected, and a failed subtitle load cannot fail preparation of the
 * whole item). This accessor lives in the same package so the fork's HLS path can do the same.
 */
@UnstableApi
object WholphinProgressiveAccess {
    fun enableLazyLoadingWithSingleTrack(
        factory: ProgressiveMediaSource.Factory,
        format: Format,
    ): ProgressiveMediaSource.Factory = factory.enableLazyLoadingWithSingleTrack(0, format)
}
