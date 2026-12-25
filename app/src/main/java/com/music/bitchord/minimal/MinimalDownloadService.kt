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
import androidx.documentfile.provider.DocumentFile
import com.music.bitchord.data.innertube.StreamResolver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import java.io.File
import java.io.IOException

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
        val downloadTree = intent.getStringExtra(EXTRA_DOWNLOAD_TREE)?.let(Uri::parse)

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
                download(videoId, title, artist, downloadTree)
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

    private suspend fun download(videoId: String, title: String, artist: String, downloadTree: Uri?) {
        MinimalDownloads.update(videoId, MinimalDownloads.State.Downloading(null))
        try {
            val maxKbps = 320
            // Exported files must be AAC-in-MP4: Android's Music collection
            // rejects audio/webm before a row is even created.
            val requireM4a = true
            val stream = withTimeout(90_000) {
                StreamResolver.resolveForDownload(videoId, maxKbps, requireM4a)
            }
            val extension = stream.downloadExtension
            val mime = stream.downloadMimeType
            val fileName = sanitizeFileName("$title - $artist") + ".$extension"

            when {
                downloadTree != null -> saveToTree(
                    videoId = videoId,
                    title = title,
                    artist = artist,
                    fileName = fileName,
                    mime = mime,
                    stream = stream,
                    maxKbps = maxKbps,
                    requireM4a = requireM4a,
                    treeUri = downloadTree,
                )
                Build.VERSION.SDK_INT >= 29 -> saveToMediaStore(
                    videoId = videoId,
                    title = title,
                    artist = artist,
                    fileName = fileName,
                    mime = mime,
                    stream = stream,
                    maxKbps = maxKbps,
                    requireM4a = requireM4a,
                )
                else -> saveToLegacyStorage(
                    videoId = videoId,
                    title = title,
                    artist = artist,
                    fileName = fileName,
                    mime = mime,
                    stream = stream,
                    maxKbps = maxKbps,
                    requireM4a = requireM4a,
                )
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

    private suspend fun saveToTree(
        videoId: String,
        title: String,
        artist: String,
        fileName: String,
        mime: String,
        stream: StreamResolver.Stream,
        maxKbps: Int,
        requireM4a: Boolean,
        treeUri: Uri,
    ) {
        val tree = DocumentFile.fromTreeUri(this, treeUri)
            ?: throw IOException("Download folder is unavailable — choose it again in Settings")
        tree.findFile(fileName)?.delete()
        val document = tree.createFile(mime, fileName)
            ?: throw IOException("Could not create $fileName in the chosen download folder")

        try {
            contentResolver.openOutputStream(document.uri)?.use { target ->
                var lastUpdate = 0L
                ReliableDownloader.fetch(
                    videoId = videoId,
                    stream = stream,
                    maxKbps = maxKbps,
                    requireM4a = requireM4a,
                    sink = target,
                ) { written, total ->
                    val now = SystemClock.elapsedRealtime()
                    if (now - lastUpdate >= 300L || written == total) {
                        lastUpdate = now
                        val progress = if (total > 0L) written.toFloat() / total else null
                        updateProgress(videoId, title, artist, progress)
                    }
                }
            } ?: throw IOException("Could not open download file")

            MinimalDownloads.update(videoId, MinimalDownloads.State.Done(document.uri))
            notifyProgress(title, artist, progress = 1f, done = true)
        } catch (e: Exception) {
            runCatching { document.delete() }
            throw e
        }
    }

    private suspend fun saveToMediaStore(
        videoId: String,
        title: String,
        artist: String,
        fileName: String,
        mime: String,
        stream: StreamResolver.Stream,
        maxKbps: Int,
        requireM4a: Boolean,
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
            contentResolver.openOutputStream(uri)?.use { target ->
                var lastUpdate = 0L
                ReliableDownloader.fetch(
                    videoId = videoId,
                    stream = stream,
                    maxKbps = maxKbps,
                    requireM4a = requireM4a,
                    sink = target,
                ) { written, total ->
                    val now = SystemClock.elapsedRealtime()
                    if (now - lastUpdate >= 300L || written == total) {
                        lastUpdate = now
                        val progress = if (total > 0L) written.toFloat() / total else null
                        updateProgress(videoId, title, artist, progress)
                    }
                }
            } ?: throw IOException("Could not open download file")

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
        stream: StreamResolver.Stream,
        maxKbps: Int,
        requireM4a: Boolean,
    ) {
        val folder = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC),
            "BitChord",
        )
        if (!folder.exists() && !folder.mkdirs()) {
            throw IOException("Could not create ${folder.absolutePath}")
        }
        val file = File(folder, fileName)
        file.outputStream().use { target ->
            var lastUpdate = 0L
            ReliableDownloader.fetch(
                videoId = videoId,
                stream = stream,
                maxKbps = maxKbps,
                requireM4a = requireM4a,
                sink = target,
            ) { written, total ->
                val now = SystemClock.elapsedRealtime()
                if (now - lastUpdate >= 300L || written == total) {
                    lastUpdate = now
                    val progress = if (total > 0L) written.toFloat() / total else null
                    updateProgress(videoId, title, artist, progress)
                }
            }
        }
        MediaScannerConnection.scanFile(this, arrayOf(file.absolutePath), arrayOf(mime), null)
        MinimalDownloads.update(videoId, MinimalDownloads.State.Done(Uri.fromFile(file)))
        notifyProgress(title, artist, progress = 1f, done = true)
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
        const val EXTRA_DOWNLOAD_TREE = "download_tree"

        fun start(
            context: Context,
            videoId: String,
            title: String,
            artist: String,
            downloadTree: Uri? = null,
        ) {
            val intent = Intent(context, MinimalDownloadService::class.java).apply {
                putExtra(EXTRA_VIDEO_ID, videoId)
                putExtra(EXTRA_TITLE, title)
                putExtra(EXTRA_ARTIST, artist)
                if (downloadTree != null) putExtra(EXTRA_DOWNLOAD_TREE, downloadTree.toString())
            }
            ContextCompat.startForegroundService(context, intent)
        }
    }
}
