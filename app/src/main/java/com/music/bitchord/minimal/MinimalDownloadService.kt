package com.music.bitchord.minimal

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.IBinder
import android.os.SystemClock
import android.provider.MediaStore
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.music.bitchord.data.Http
import com.music.bitchord.data.innertube.StreamResolver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

class MinimalDownloadService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Downloads",
            NotificationManager.IMPORTANCE_LOW,
        )
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val videoId = intent?.getStringExtra(EXTRA_VIDEO_ID)
        if (videoId.isNullOrBlank()) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        val title = intent.getStringExtra(EXTRA_TITLE).orEmpty()
        val artist = intent.getStringExtra(EXTRA_ARTIST).orEmpty()

        val initial = buildNotification(title, artist, progress = null, done = false)
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(
                NOTIFICATION_ID,
                initial,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        } else {
            startForeground(NOTIFICATION_ID, initial)
        }

        scope.launch {
            try {
                download(videoId, title, artist)
            } finally {
                stopSelf(startId)
            }
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private suspend fun download(videoId: String, title: String, artist: String) {
        MinimalDownloads.update(videoId, MinimalDownloads.State.Downloading(null))
        try {
            val url = withTimeout(60_000) { StreamResolver.resolve(videoId) }
            val headers = StreamResolver.mediaHeadersFor(url)
            val request = Request.Builder()
                .url(url)
                .apply { headers.forEach { (name, value) -> header(name, value) } }
                .build()

            Http.client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IOException("Download failed: HTTP ${response.code}")
                }
                val body = response.body ?: throw IOException("Empty response body")
                val mime = response.header("Content-Type")
                    ?.substringBefore(';')
                    ?.takeIf { it.isNotBlank() }
                    ?: "audio/mp4"
                val extension = when {
                    mime.contains("webm") -> "webm"
                    mime.contains("mpeg") -> "mp3"
                    mime.contains("mp4") || mime.contains("m4a") -> "m4a"
                    else -> "m4a"
                }
                val fileName = sanitizeFileName("$title - $artist") + ".$extension"
                val totalBytes = body.contentLength()

                if (Build.VERSION.SDK_INT >= 29) {
                    saveToMediaStore(videoId, title, artist, fileName, mime, body.byteStream(), totalBytes)
                } else {
                    saveToLegacyStorage(videoId, title, artist, fileName, mime, body.byteStream(), totalBytes)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            MinimalDownloads.update(
                videoId,
                MinimalDownloads.State.Failed(e.message ?: "Download failed"),
            )
            notifyProgress(title, artist, progress = null, done = false, failed = true)
        }
    }

    private suspend fun saveToMediaStore(
        videoId: String,
        title: String,
        artist: String,
        fileName: String,
        mime: String,
        input: InputStream,
        totalBytes: Long,
    ) {
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, fileName)
            put(MediaStore.Audio.Media.MIME_TYPE, mime)
            put(
                MediaStore.Audio.Media.RELATIVE_PATH,
                "${Environment.DIRECTORY_MUSIC}/BitChord",
            )
            put(MediaStore.Audio.Media.IS_PENDING, 1)
        }
        val uri = contentResolver.insert(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            values,
        ) ?: throw IOException("Could not create download file")

        try {
            input.use { source ->
                val output = contentResolver.openOutputStream(uri)
                    ?: throw IOException("Could not open download file")
                output.use { target ->
                    copyWithProgress(source, target, totalBytes) { progress ->
                        updateProgress(videoId, title, artist, progress)
                    }
                }
            }
            val done = ContentValues().apply {
                put(MediaStore.Audio.Media.IS_PENDING, 0)
            }
            contentResolver.update(uri, done, null, null)
            MinimalDownloads.update(videoId, MinimalDownloads.State.Done(uri))
            notifyProgress(title, artist, progress = 1f, done = true)
        } catch (e: Exception) {
            contentResolver.delete(uri, null, null)
            throw e
        }
    }

    @Suppress("DEPRECATION")
    private suspend fun saveToLegacyStorage(
        videoId: String,
        title: String,
        artist: String,
        fileName: String,
        mime: String,
        input: InputStream,
        totalBytes: Long,
    ) {
        val folder = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC),
            "BitChord",
        )
        if (!folder.exists() && !folder.mkdirs()) {
            throw IOException("Could not create ${folder.absolutePath}")
        }
        val file = File(folder, fileName)
        input.use { source ->
            file.outputStream().use { target ->
                copyWithProgress(source, target, totalBytes) { progress ->
                    updateProgress(videoId, title, artist, progress)
                }
            }
        }
        MediaScannerConnection.scanFile(this, arrayOf(file.absolutePath), arrayOf(mime), null)
        MinimalDownloads.update(videoId, MinimalDownloads.State.Done(Uri.fromFile(file)))
        notifyProgress(title, artist, progress = 1f, done = true)
    }

    private fun copyWithProgress(
        input: InputStream,
        output: OutputStream,
        totalBytes: Long,
        onProgress: (Float?) -> Unit,
    ) {
        val buffer = ByteArray(64 * 1024)
        var copied = 0L
        var lastUpdate = 0L
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            output.write(buffer, 0, read)
            copied += read
            val now = SystemClock.elapsedRealtime()
            if (now - lastUpdate >= 300L) {
                lastUpdate = now
                onProgress(if (totalBytes > 0L) copied.toFloat() / totalBytes else null)
            }
        }
        output.flush()
    }

    private fun updateProgress(videoId: String, title: String, artist: String, progress: Float?) {
        MinimalDownloads.update(
            videoId,
            MinimalDownloads.State.Downloading(progress),
        )
        notifyProgress(title, artist, progress = progress, done = false)
    }

    private fun buildNotification(
        title: String,
        artist: String,
        progress: Float?,
        done: Boolean,
        failed: Boolean = false,
    ) = NotificationCompat.Builder(this, CHANNEL_ID)
        .setSmallIcon(android.R.drawable.stat_sys_download)
        .setContentTitle(if (failed) "Download failed" else if (done) "Downloaded" else "Downloading")
        .setContentText(listOf(title, artist).filter { it.isNotBlank() }.joinToString(" • "))
        .setContentIntent(
            PendingIntent.getActivity(
                this,
                0,
                Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            ),
        )
        .setOngoing(!done && !failed)
        .setOnlyAlertOnce(true)
        .apply {
            if (!done && !failed) {
                val percent = progress?.let { (it.coerceIn(0f, 1f) * 100).toInt() } ?: 0
                setProgress(100, percent, progress == null)
            }
        }
        .build()

    private fun notifyProgress(
        title: String,
        artist: String,
        progress: Float?,
        done: Boolean,
        failed: Boolean = false,
    ) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val notification = buildNotification(title, artist, progress, done, failed)
        runCatching {
            NotificationManagerCompat.from(this).notify(NOTIFICATION_ID, notification)
        }
    }

    private fun sanitizeFileName(name: String): String {
        val cleaned = name
            .replace(Regex("""[\\/:*?"<>|]"""), "_")
            .replace(Regex("""\s+"""), " ")
            .trim()
            .trim('.')
            .take(120)
        return cleaned.ifBlank { "track" }
    }

    companion object {
        private const val CHANNEL_ID = "minimal_downloads"
        private const val NOTIFICATION_ID = 2001

        const val EXTRA_VIDEO_ID = "video_id"
        const val EXTRA_TITLE = "title"
        const val EXTRA_ARTIST = "artist"

        fun start(context: Context, videoId: String, title: String, artist: String) {
            val intent = Intent(context, MinimalDownloadService::class.java).apply {
                putExtra(EXTRA_VIDEO_ID, videoId)
                putExtra(EXTRA_TITLE, title)
                putExtra(EXTRA_ARTIST, artist)
            }
            ContextCompat.startForegroundService(context, intent)
        }
    }
}
