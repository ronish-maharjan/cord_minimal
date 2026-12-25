package com.music.bitchord.minimal

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.music.bitchord.data.Http
import com.music.bitchord.data.innertube.StreamResolver
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.IOException

@OptIn(UnstableApi::class)
class MinimalPlaybackService : MediaSessionService() {

    private var mediaSession: MediaSession? = null

    override fun onCreate() {
        super.onCreate()

        // Every queued item carries a virtual `bitchord://watch?v=<id>` URI.
        // This is the one seam that turns it into a real googlevideo URL.
        val http = ResolvingDataSource.Factory(
            OkHttpDataSource.Factory(Http.client),
        ) { dataSpec ->
            val videoId = dataSpec.uri.getQueryParameter("v")
            if (videoId.isNullOrBlank()) {
                dataSpec
            } else {
                val url = try {
                    runBlocking {
                        withTimeout(30_000) { StreamResolver.resolve(videoId) }
                    }
                } catch (e: Exception) {
                    throw IOException("Could not resolve stream for $videoId", e)
                }
                dataSpec.buildUpon()
                    .setUri(Uri.parse(url))
                    .setHttpRequestHeaders(StreamResolver.mediaHeadersFor(url))
                    .build()
            }
        }

        // Local tracks are content:// URIs handled by DefaultDataSource; the
        // virtual bitchord://watch?v=... URIs fall through to the resolver.
        val dataSourceFactory = DefaultDataSource.Factory(this, http)

        val player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
            .build()

        mediaSession = MediaSession.Builder(this, player).build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
        mediaSession

    override fun onDestroy() {
        mediaSession?.run {
            player.release()
            release()
        }
        mediaSession = null
        super.onDestroy()
    }
}
