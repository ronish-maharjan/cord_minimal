package com.music.bitchord.minimal

import com.music.bitchord.data.Http
import com.music.bitchord.data.innertube.StreamResolver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.io.OutputStream
import kotlin.coroutines.coroutineContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Reliable downloader ported from the official BitChord app.
 *
 * googlevideo throttles a single long GET to roughly playback speed. Asking for
 * bounded ranges instead is served at line rate. Each request must also carry
 * the client identity that minted the URL, and a refused link gets one fresh
 * resolve before the download fails.
 */
object ReliableDownloader {

    private const val CHUNK_BYTES = 2L * 1024 * 1024
    private const val BUFFER_BYTES = 64 * 1024
    private val REFUSAL_CODES = setOf(403, 404, 410)

    suspend fun fetch(
        videoId: String,
        stream: StreamResolver.Stream,
        maxKbps: Int,
        requireM4a: Boolean,
        sink: OutputStream,
        onProgress: (written: Long, total: Long) -> Unit,
    ): Long = withContext(Dispatchers.IO) {
        var url = stream.url
        val total = contentLength(url)
            ?: error("Track unavailable: no length to fetch")

        var position = 0L
        var reresolved = false
        val buffer = ByteArray(BUFFER_BYTES)

        while (position < total) {
            coroutineContext.ensureActive()
            val length = minOf(
                CHUNK_BYTES,
                com.music.bitchord.data.innertube.PlayerClient.rangeBytesFor(url),
                total - position,
            )

            val response = try {
                open(url, position, length)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                throw IOException("Range at ${position}B failed: ${e.message}", e)
            }

            if (response.code in REFUSAL_CODES) {
                response.close()
                StreamResolver.onPlaybackRefused(url, response.code)
                if (reresolved) {
                    throw IOException("Download refused after ${position}B (HTTP ${response.code})")
                }
                reresolved = true
                url = StreamResolver.resolveForDownload(videoId, maxKbps, requireM4a).url
                if (contentLength(url) != total) {
                    throw IOException("The stream changed mid-download — try again")
                }
                continue
            }

            response.use {
                if (it.code !in 200..299) {
                    throw IOException("Download failed (HTTP ${it.code})")
                }
                val body = it.body ?: throw IOException("Download failed: empty response")
                val source = body.byteStream()
                var readForChunk = 0L
                while (readForChunk < length) {
                    coroutineContext.ensureActive()
                    val wanted = minOf(buffer.size.toLong(), length - readForChunk).toInt()
                    val read = source.read(buffer, 0, wanted)
                    if (read == -1) break
                    sink.write(buffer, 0, read)
                    readForChunk += read
                    position += read
                    onProgress(position, total)
                }
                if (readForChunk == 0L) {
                    throw IOException("Download stalled at ${position}B")
                }
            }
        }

        sink.flush()
        position
    }

    private suspend fun open(url: String, position: Long, length: Long): Response {
        val request = Request.Builder()
            .url(url)
            .header("Range", "bytes=$position-${position + length - 1}")
            .apply {
                StreamResolver.mediaHeadersFor(url)
                    .forEach { (name, value) -> header(name, value) }
            }
            .build()
        return Http.client.newCall(request).awaitResponse()
    }

    /**
     * Every progressive googlevideo URL carries its length as `clen`. For the
     * rare URL that does not, ask for one byte and read the total from
     * `Content-Range`.
     */
    private suspend fun contentLength(url: String): Long? {
        url.toHttpUrlOrNull()
            ?.queryParameter("clen")
            ?.toLongOrNull()
            ?.takeIf { it > 0 }
            ?.let { return it }

        return runCatching {
            open(url, 0, 1).use { response ->
                response.header("Content-Range")
                    ?.substringAfter('/', "")
                    ?.toLongOrNull()
                    ?.takeIf { it > 0 }
            }
        }.getOrNull()
    }

    private suspend fun Call.awaitResponse(): Response = suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { cancel() }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isActive) continuation.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                if (continuation.isActive) continuation.resume(response) else response.close()
            }
        })
    }
}
