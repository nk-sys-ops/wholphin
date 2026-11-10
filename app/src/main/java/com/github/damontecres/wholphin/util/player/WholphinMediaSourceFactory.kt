package com.github.damontecres.wholphin.util.player

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.source.WholphinProgressiveAccess
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.text.DefaultSubtitleParserFactory
import androidx.media3.extractor.text.SubtitleExtractor
import androidx.media3.extractor.text.SubtitleParser
import timber.log.Timber

/**
 * Routes HLS playback through [AacAwareHlsExtractorFactory] and everything else through the
 * supplied default factory.
 *
 * [androidx.media3.exoplayer.source.DefaultMediaSourceFactory] builds its HLS factory internally
 * and exposes no hook for the HLS extractor factory, so the only way to substitute one is to
 * handle the HLS content type ourselves.
 *
 * [HlsMediaSource] ignores [MediaItem.LocalConfiguration.subtitleConfigurations], so side-loaded
 * (externally delivered) subtitles are merged in here the same way [DefaultMediaSourceFactory] does
 * it. Without this, a transcoded HLS stream never exposes the selected external subtitle and
 * playback re-requests the stream in a loop.
 */
@UnstableApi
class WholphinMediaSourceFactory(
    private val default: MediaSource.Factory,
    private val dataSourceFactory: DataSource.Factory,
    private val subtitleParserFactory: SubtitleParser.Factory? = null,
) : MediaSource.Factory {
    private val defaultSubtitleParserFactory = DefaultSubtitleParserFactory()
    private var loadErrorHandlingPolicy: LoadErrorHandlingPolicy? = null

    private val hls =
        HlsMediaSource
            .Factory(dataSourceFactory)
            .setExtractorFactory(AacAwareHlsExtractorFactory())
            .setAllowChunklessPreparation(false)
            .also { factory ->
                subtitleParserFactory?.let { factory.setSubtitleParserFactory(it) }
            }

    override fun setDrmSessionManagerProvider(drmSessionManagerProvider: DrmSessionManagerProvider): MediaSource.Factory {
        default.setDrmSessionManagerProvider(drmSessionManagerProvider)
        hls.setDrmSessionManagerProvider(drmSessionManagerProvider)
        return this
    }

    override fun setLoadErrorHandlingPolicy(loadErrorHandlingPolicy: LoadErrorHandlingPolicy): MediaSource.Factory {
        default.setLoadErrorHandlingPolicy(loadErrorHandlingPolicy)
        hls.setLoadErrorHandlingPolicy(loadErrorHandlingPolicy)
        this.loadErrorHandlingPolicy = loadErrorHandlingPolicy
        return this
    }

    override fun getSupportedTypes(): IntArray = default.supportedTypes

    override fun createMediaSource(mediaItem: MediaItem): MediaSource {
        val uri = mediaItem.localConfiguration?.uri
        val type =
            if (uri != null) {
                Util.inferContentType(uri)
            } else {
                C.CONTENT_TYPE_OTHER
            }
        return if (type == C.CONTENT_TYPE_HLS) {
            val main = hls.createMediaSource(mediaItem)
            val subtitles =
                mediaItem.localConfiguration
                    ?.subtitleConfigurations
                    .orEmpty()
                    .mapNotNull { createSubtitleSource(it) }
            if (subtitles.isEmpty()) {
                main
            } else {
                MergingMediaSource(main, *subtitles.toTypedArray())
            }
        } else {
            default.createMediaSource(mediaItem)
        }
    }

    /** Mirrors DefaultMediaSourceFactory's side-loaded subtitle handling (parse during extraction). */
    private fun createSubtitleSource(config: MediaItem.SubtitleConfiguration): MediaSource? {
        val format =
            Format
                .Builder()
                .setSampleMimeType(config.mimeType)
                .setLanguage(config.language)
                .setSelectionFlags(config.selectionFlags)
                .setRoleFlags(config.roleFlags)
                .setLabel(config.label)
                .setId(config.id)
                .build()
        val parserFactory =
            subtitleParserFactory?.takeIf { it.supportsFormat(format) }
                ?: defaultSubtitleParserFactory.takeIf { it.supportsFormat(format) }
        if (parserFactory == null) {
            Timber.w("No parser for side-loaded subtitle %s (%s), skipping it", config.id, config.mimeType)
            return null
        }
        val extractorsFactory =
            ExtractorsFactory { arrayOf(SubtitleExtractor(parserFactory.create(format), format)) }
        val cuesFormat =
            format
                .buildUpon()
                .setSampleMimeType(MimeTypes.APPLICATION_MEDIA3_CUES)
                .setCodecs(format.sampleMimeType)
                .setCueReplacementBehavior(parserFactory.getCueReplacementBehavior(format))
                .build()
        val factory = ProgressiveMediaSource.Factory(dataSourceFactory, extractorsFactory)
        WholphinProgressiveAccess.enableLazyLoadingWithSingleTrack(factory, cuesFormat)
        loadErrorHandlingPolicy?.let { factory.setLoadErrorHandlingPolicy(it) }
        return factory.createMediaSource(MediaItem.fromUri(config.uri.toString()))
    }
}
