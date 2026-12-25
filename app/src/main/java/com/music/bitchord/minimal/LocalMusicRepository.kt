package com.music.bitchord.minimal

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class LocalSong(
    val uri: Uri,
    val title: String,
    val artist: String,
    val durationMs: Long,
    val artworkUri: Uri? = null,
) {
    val key: String get() = uri.toString()

    fun toMediaItem(): MediaItem = MediaItem.Builder()
        .setMediaId("local:$key")
        .setUri(uri)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(title)
                .setArtist(artist)
                .setArtworkUri(artworkUri)
                .build(),
        )
        .build()
}

object LocalMusicRepository {
    private val AUDIO_EXTENSIONS = listOf(
        ".mp3", ".m4a", ".aac", ".flac", ".wav", ".ogg", ".opus", ".webm", ".wma",
    )
    private const val CACHE_FILE = "local_songs_cache.json"
    private const val METADATA_CONCURRENCY = 4

    suspend fun scanTree(context: Context, treeUri: Uri): List<LocalSong> =
        withContext(Dispatchers.IO) {
            val coroutineCtx = coroutineContext
            val root = DocumentFile.fromTreeUri(context, treeUri)
                ?: return@withContext emptyList()
            val files = ArrayList<DocumentFile>()

            // SAF scopes DocumentFile.fromTreeUri to the chosen folder, so this
            // only walks that folder and everything beneath it.
            fun visit(node: DocumentFile) {
                coroutineCtx.ensureActive()
                if (!node.isDirectory) return
                node.listFiles().forEach { child ->
                    coroutineCtx.ensureActive()
                    when {
                        child.isDirectory -> visit(child)
                        child.isFile && isAudio(child) -> files.add(child)
                    }
                }
            }

            visit(root)

            // Reading tags is the slow part; do a few files at a time instead of
            // one-by-one while preserving discovery order in the result.
            val results = arrayOfNulls<LocalSong>(files.size)
            val permits = Semaphore(METADATA_CONCURRENCY)
            coroutineScope {
                files.forEachIndexed { index, file ->
                    launch {
                        permits.withPermit {
                            coroutineCtx.ensureActive()
                            results[index] = readSong(context, file)
                        }
                    }
                }
            }
            results.filterNotNull().sortedBy { it.title.lowercase() }
        }

    /** Last scanned list for this exact folder, so reopening the app is instant. */
    fun loadCached(context: Context, treeUri: Uri): List<LocalSong> = runCatching {
        val file = File(context.filesDir, CACHE_FILE)
        if (!file.isFile) return emptyList()
        val root = JSONObject(file.readText())
        if (root.optString("folder") != treeUri.toString()) return emptyList()
        val songs = root.optJSONArray("songs") ?: return emptyList()
        buildList(songs.length()) {
            for (i in 0 until songs.length()) {
                val row = songs.optJSONObject(i) ?: continue
                val uri = row.optString("uri").takeIf { it.isNotBlank() } ?: continue
                val artwork = row.optString("artworkUri").takeIf { it.isNotBlank() }
                add(
                    LocalSong(
                        uri = Uri.parse(uri),
                        title = row.optString("title", "Unknown title"),
                        artist = row.optString("artist", "Unknown artist"),
                        durationMs = row.optLong("durationMs", 0L),
                        artworkUri = artwork?.let(Uri::parse),
                    ),
                )
            }
        }
    }.getOrDefault(emptyList())

    fun saveCached(context: Context, treeUri: Uri, songs: List<LocalSong>) {
        runCatching {
            val rows = JSONArray()
            songs.forEach { song ->
                rows.put(
                    JSONObject().apply {
                        put("uri", song.uri.toString())
                        put("title", song.title)
                        put("artist", song.artist)
                        put("durationMs", song.durationMs)
                        song.artworkUri?.let { put("artworkUri", it.toString()) }
                    },
                )
            }
            val root = JSONObject().apply {
                put("folder", treeUri.toString())
                put("songs", rows)
            }
            val file = File(context.filesDir, CACHE_FILE)
            val tmp = File(context.filesDir, "$CACHE_FILE.tmp")
            tmp.writeText(root.toString())
            if (!tmp.renameTo(file)) {
                file.writeText(root.toString())
                tmp.delete()
            }
        }
    }

    private fun isAudio(file: DocumentFile): Boolean {
        val mime = file.type
        if (mime?.startsWith("audio/") == true) return true
        val name = file.name?.lowercase() ?: return false
        return AUDIO_EXTENSIONS.any { name.endsWith(it) }
    }

    private fun readSong(context: Context, file: DocumentFile): LocalSong {
        val fallbackTitle = file.name
            ?.substringBeforeLast('.')
            ?.takeIf { it.isNotBlank() }
            ?: "Unknown title"
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, file.uri)
            val title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                ?.takeIf { it.isNotBlank() }
                ?: fallbackTitle
            val artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                ?.takeIf { it.isNotBlank() && it != "<unknown>" }
                ?: "Unknown artist"
            val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()
                ?: 0L
            // Reuse cached art instead of pulling embedded bytes on every scan.
            val artworkUri = existingArtwork(context, file.uri)
                ?: retriever.embeddedPicture?.let { saveArtwork(context, file.uri, it) }
            LocalSong(
                uri = file.uri,
                title = title,
                artist = artist,
                durationMs = duration,
                artworkUri = artworkUri,
            )
        } catch (e: Exception) {
            LocalSong(
                uri = file.uri,
                title = fallbackTitle,
                artist = "Unknown artist",
                durationMs = 0L,
            )
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun artworkFile(context: Context, uri: Uri): File {
        val dir = File(context.cacheDir, "local_art").apply { mkdirs() }
        return File(dir, "${uri.toString().hashCode().toUInt().toString(16)}.img")
    }

    private fun existingArtwork(context: Context, uri: Uri): Uri? =
        artworkFile(context, uri).takeIf { it.isFile && it.length() > 0L }?.let(Uri::fromFile)

    /** Caches the track's embedded cover as a file so Coil can load it. */
    private fun saveArtwork(context: Context, uri: Uri, bytes: ByteArray): Uri? = runCatching {
        val file = artworkFile(context, uri)
        if (!file.exists() || file.length() != bytes.size.toLong()) {
            file.writeBytes(bytes)
        }
        Uri.fromFile(file)
    }.getOrNull()
}
