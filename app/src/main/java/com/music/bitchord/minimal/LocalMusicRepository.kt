package com.music.bitchord.minimal

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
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

    suspend fun scanTree(context: Context, treeUri: Uri): List<LocalSong> =
        withContext(Dispatchers.IO) {
            val coroutineCtx = coroutineContext
            val root = DocumentFile.fromTreeUri(context, treeUri)
                ?: return@withContext emptyList()
            val songs = ArrayList<LocalSong>()

            // SAF scopes DocumentFile.fromTreeUri to the chosen folder, so this
            // only walks that folder and everything beneath it.
            fun visit(node: DocumentFile) {
                coroutineCtx.ensureActive()
                if (!node.isDirectory) return
                node.listFiles().forEach { child ->
                    coroutineCtx.ensureActive()
                    when {
                        child.isDirectory -> visit(child)
                        child.isFile && isAudio(child) -> songs.add(readSong(context, child))
                    }
                }
            }

            visit(root)
            songs.sortBy { it.title.lowercase() }
            songs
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
            val artworkUri = retriever.embeddedPicture
                ?.let { saveArtwork(context, file.uri, it) }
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

    /** Caches the track's embedded cover as a file so Coil can load it. */
    private fun saveArtwork(context: Context, uri: Uri, bytes: ByteArray): Uri? = runCatching {
        val dir = File(context.cacheDir, "local_art").apply { mkdirs() }
        val file = File(dir, "${uri.toString().hashCode().toUInt().toString(16)}.img")
        if (!file.exists() || file.length() != bytes.size.toLong()) {
            file.writeBytes(bytes)
        }
        Uri.fromFile(file)
    }.getOrNull()
}
