package com.music.bitchord.minimal

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import coil3.compose.AsyncImage
import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.data.innertube.Innertube
import com.music.bitchord.data.model.SearchFilter
import com.music.bitchord.data.model.SearchResult
import com.music.bitchord.data.model.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                MinimalApp()
            }
        }
    }
}

@Composable
private fun rememberController(): MediaController? {
    val context = LocalContext.current
    var controller by remember { mutableStateOf<MediaController?>(null) }

    DisposableEffect(context) {
        val token = SessionToken(
            context,
            ComponentName(context, MinimalPlaybackService::class.java),
        )
        val future = MediaController.Builder(context, token).buildAsync()
        future.addListener(
            { controller = runCatching { future.get() }.getOrNull() },
            ContextCompat.getMainExecutor(context),
        )
        onDispose {
            MediaController.releaseFuture(future)
            controller = null
        }
    }
    return controller
}

@Composable
private fun MinimalApp() {
    val context = LocalContext.current
    val controller = rememberController()
    val scope = rememberCoroutineScope()
    val downloads by MinimalDownloads.states.collectAsState()

    var tab by rememberSaveable { mutableStateOf(0) }

    var query by rememberSaveable { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Song>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    val audioPermission = if (Build.VERSION.SDK_INT >= 33) {
        Manifest.permission.READ_MEDIA_AUDIO
    } else {
        Manifest.permission.READ_EXTERNAL_STORAGE
    }
    var hasAudioPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, audioPermission) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    var audioPermissionAsked by rememberSaveable { mutableStateOf(false) }
    var localSongs by remember { mutableStateOf<List<LocalSong>>(emptyList()) }
    var localLoading by remember { mutableStateOf(false) }
    var localError by remember { mutableStateOf<String?>(null) }
    var localQuery by rememberSaveable { mutableStateOf("") }
    var pendingDownload by remember { mutableStateOf<Triple<String, String, String>?>(null) }

    var isPlaying by remember { mutableStateOf(false) }
    var current by remember { mutableStateOf<MediaItem?>(null) }
    var queue by remember { mutableStateOf<List<MediaItem>>(emptyList()) }
    var queueIndex by remember { mutableStateOf(0) }
    val progress = remember { PlaybackProgress() }
    var playerError by remember { mutableStateOf<String?>(null) }
    var showNowPlaying by remember { mutableStateOf(false) }

    val notificationPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { }

    val audioPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        hasAudioPermission = granted
        if (!granted) localError = "Audio permission is needed to read local music"
    }

    val writePermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        val pending = pendingDownload
        pendingDownload = null
        if (granted && pending != null) {
            MinimalDownloadService.start(context, pending.first, pending.second, pending.third)
        }
    }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    LaunchedEffect(tab) {
        if (tab == 1 && !hasAudioPermission && !audioPermissionAsked) {
            audioPermissionAsked = true
            audioPermissionLauncher.launch(audioPermission)
        }
    }

    LaunchedEffect(tab, hasAudioPermission) {
        if (tab != 1 || !hasAudioPermission) return@LaunchedEffect
        localLoading = true
        localError = null
        runCatching {
            withContext(Dispatchers.IO) { LocalMusicRepository.scan(context) }
        }.onSuccess {
            localSongs = it
        }.onFailure {
            localError = it.message ?: "Could not scan local music"
        }
        localLoading = false
    }

    DisposableEffect(controller) {
        val c = controller ?: return@DisposableEffect onDispose { }
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                current = mediaItem
                queueIndex = c.currentMediaItemIndex.coerceAtLeast(0)
                playerError = null
            }

            override fun onTimelineChanged(timeline: Timeline, reason: Int) {
                queue = snapshotQueue(c)
                queueIndex = c.currentMediaItemIndex.coerceAtLeast(0)
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) playerError = null
            }

            override fun onPlayerError(e: PlaybackException) {
                playerError = e.message ?: "Playback failed"
            }
        }
        c.addListener(listener)
        current = c.currentMediaItem
        isPlaying = c.isPlaying
        queue = snapshotQueue(c)
        queueIndex = c.currentMediaItemIndex.coerceAtLeast(0)
        onDispose { c.removeListener(listener) }
    }

    // The ticker writes into [PlaybackProgress] rather than into a state read by
    // this composable, so only the mini player / now-playing screen recompose.
    LaunchedEffect(controller, isPlaying) {
        while (true) {
            val c = controller
            if (c != null) {
                progress.positionMs = c.currentPosition.coerceAtLeast(0L)
                progress.durationMs = c.duration.takeIf { it > 0L } ?: 0L
            }
            delay(if (isPlaying) 500L else 1000L)
        }
    }

    fun search() {
        val q = query.trim()
        if (q.isEmpty() || loading) return
        scope.launch {
            loading = true
            error = null
            val result = withContext(Dispatchers.IO) {
                Innertube.ensureVisitorData()
                YtMusicRepository.search(q, SearchFilter.SONGS)
            }
            result.onSuccess { rows ->
                results = rows.mapNotNull { row ->
                    when (row) {
                        is SearchResult.Track -> row.song
                        is SearchResult.TopTrack -> row.song
                        is SearchResult.Browse -> null
                    }
                }.distinctBy { it.videoId }
                if (results.isEmpty()) error = "No songs found"
            }.onFailure {
                error = it.message ?: "Search failed"
            }
            loading = false
        }
    }

    fun startDownload(videoId: String, title: String, artist: String) {
        if (Build.VERSION.SDK_INT < 29 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            pendingDownload = Triple(videoId, title, artist)
            writePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        } else {
            MinimalDownloadService.start(context, videoId, title, artist)
        }
    }

    fun play(list: List<MediaItem>, index: Int) {
        val c = controller ?: return
        queue = list
        queueIndex = index
        c.setMediaItems(list, index, 0L)
        c.prepare()
        c.play()
    }

    val currentYoutubeId = current
        ?.takeIf { it.localConfiguration?.uri?.scheme == "bitchord" }
        ?.mediaId

    if (showNowPlaying) {
        BackHandler { showNowPlaying = false }
        NowPlayingScreen(
            item = current,
            isPlaying = isPlaying,
            progress = progress,
            queue = queue,
            queueIndex = queueIndex,
            error = playerError ?: error,
            downloadVideoId = currentYoutubeId,
            onBack = { showNowPlaying = false },
            onPrevious = { controller?.seekToPreviousMediaItem() },
            onToggle = {
                val c = controller
                if (c != null) {
                    if (c.isPlaying) c.pause() else c.play()
                }
            },
            onNext = { controller?.seekToNextMediaItem() },
            onSeek = { controller?.seekTo(it) },
            onSelectQueue = { index ->
                val c = controller
                if (c != null) {
                    c.seekTo(index, 0L)
                    c.play()
                }
            },
            onDownload = currentYoutubeId?.let { id ->
                {
                    val metadata = current?.mediaMetadata
                    startDownload(
                        id,
                        metadata?.title?.toString().orEmpty(),
                        metadata?.artist?.toString().orEmpty(),
                    )
                }
            },
        )
        return
    }

    Scaffold { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = tab == 0,
                    onClick = { tab = 0 },
                    label = { Text("YouTube") },
                )
                FilterChip(
                    selected = tab == 1,
                    onClick = { tab = 1 },
                    label = { Text("Local") },
                )
            }

            if (tab == 0) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        placeholder = { Text("Search YouTube Music") },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { search() }),
                    )
                    IconButton(onClick = { search() }) {
                        Icon(Icons.Rounded.Search, contentDescription = "Search")
                    }
                }

                if (loading) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }

                error?.let {
                    Text(
                        text = it,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }

                LazyColumn(modifier = Modifier.weight(1f)) {
                    itemsIndexed(results, key = { _, song -> song.videoId }) { index, song ->
                        TrackRow(
                            title = song.title,
                            artist = song.artist,
                            artwork = song.thumbnailUrl,
                            durationText = song.durationText,
                            onClick = {
                                play(results.map { it.toMediaItem() }, index)
                            },
                            trailing = {
                                DownloadButton(
                                    state = downloads[song.videoId],
                                    onClick = {
                                        startDownload(song.videoId, song.title, song.artist)
                                    },
                                )
                            },
                        )
                    }
                }
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = localQuery,
                        onValueChange = { localQuery = it },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        placeholder = { Text("Filter local music") },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    )
                    TextButton(
                        onClick = {
                            if (!hasAudioPermission) {
                                audioPermissionLauncher.launch(audioPermission)
                            } else {
                                scope.launch {
                                    localLoading = true
                                    localError = null
                                    runCatching {
                                        withContext(Dispatchers.IO) {
                                            LocalMusicRepository.scan(context)
                                        }
                                    }.onSuccess {
                                        localSongs = it
                                    }.onFailure {
                                        localError = it.message ?: "Could not scan local music"
                                    }
                                    localLoading = false
                                }
                            }
                        },
                    ) {
                        Text("Rescan")
                    }
                }

                if (localLoading) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }

                localError?.let {
                    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                        Text(
                            text = it,
                            color = MaterialTheme.colorScheme.error,
                        )
                        if (!hasAudioPermission) {
                            TextButton(
                                onClick = { audioPermissionLauncher.launch(audioPermission) },
                            ) {
                                Text("Allow audio access")
                            }
                        }
                    }
                }

                val filtered = if (localQuery.isBlank()) {
                    localSongs
                } else {
                    localSongs.filter {
                        it.title.contains(localQuery, ignoreCase = true) ||
                            it.artist.contains(localQuery, ignoreCase = true)
                    }
                }

                if (filtered.isEmpty() && !localLoading && localError == null) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = if (hasAudioPermission) {
                                "No local music found"
                            } else {
                                "Grant audio access to list local music"
                            },
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    LazyColumn(modifier = Modifier.weight(1f)) {
                        itemsIndexed(filtered, key = { _, song -> song.id }) { index, song ->
                            TrackRow(
                                title = song.title,
                                artist = song.artist,
                                artwork = song.artworkUri,
                                durationText = formatTime(song.durationMs),
                                onClick = {
                                    play(filtered.map { it.toMediaItem() }, index)
                                },
                            )
                        }
                    }
                }
            }

            current?.let { item ->
                MiniPlayer(
                    item = item,
                    isPlaying = isPlaying,
                    progress = progress,
                    downloadVideoId = currentYoutubeId,
                    onOpen = { showNowPlaying = true },
                    onToggle = {
                        val c = controller
                        if (c != null) {
                            if (c.isPlaying) c.pause() else c.play()
                        }
                    },
                    onNext = { controller?.seekToNextMediaItem() },
                    onDownload = currentYoutubeId?.let { id ->
                        {
                            val metadata = item.mediaMetadata
                            startDownload(
                                id,
                                metadata.title?.toString().orEmpty(),
                                metadata.artist?.toString().orEmpty(),
                            )
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun TrackRow(
    title: String,
    artist: String,
    artwork: Any?,
    durationText: String?,
    onClick: () -> Unit,
    trailing: @Composable () -> Unit = {},
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AsyncImage(
            model = artwork,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(52.dp)
                .clip(RoundedCornerShape(8.dp)),
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 12.dp),
        ) {
            Text(
                text = title,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyLarge,
            )
            Text(
                text = artist,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        durationText?.let {
            Text(text = it, style = MaterialTheme.typography.labelSmall)
        }
        trailing()
    }
}

@Composable
private fun DownloadButton(
    state: MinimalDownloads.State?,
    onClick: () -> Unit,
) {
    when (state) {
        is MinimalDownloads.State.Downloading -> {
            Box(
                modifier = Modifier.size(48.dp),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(22.dp),
                    strokeWidth = 2.dp,
                )
            }
        }
        is MinimalDownloads.State.Done -> {
            Box(
                modifier = Modifier.size(48.dp),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Rounded.CheckCircle,
                    contentDescription = "Downloaded",
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
        }
        is MinimalDownloads.State.Failed -> {
            IconButton(onClick = onClick) {
                Icon(
                    Icons.Rounded.Error,
                    contentDescription = "Retry download",
                    tint = MaterialTheme.colorScheme.error,
                )
            }
        }
        null -> {
            IconButton(onClick = onClick) {
                Icon(Icons.Rounded.Download, contentDescription = "Download")
            }
        }
    }
}

@Composable
private fun MiniPlayer(
    item: MediaItem,
    isPlaying: Boolean,
    progress: PlaybackProgress,
    downloadVideoId: String?,
    onOpen: () -> Unit,
    onToggle: () -> Unit,
    onNext: () -> Unit,
    onDownload: (() -> Unit)?,
) {
    val downloads by MinimalDownloads.states.collectAsState()
    val downloadState = downloadVideoId?.let { downloads[it] }
    Surface(tonalElevation = 3.dp) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onOpen)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AsyncImage(
                model = item.mediaMetadata.artworkUri,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(6.dp)),
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 12.dp),
            ) {
                Text(
                    text = item.mediaMetadata.title?.toString().orEmpty(),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = item.mediaMetadata.artist?.toString().orEmpty(),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    text = "${formatTime(progress.positionMs)} / ${formatTime(progress.durationMs)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (onDownload != null) {
                DownloadButton(state = downloadState, onClick = onDownload)
            }
            IconButton(onClick = onToggle) {
                Icon(
                    if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = if (isPlaying) "Pause" else "Play",
                )
            }
            IconButton(onClick = onNext) {
                Icon(Icons.Rounded.SkipNext, contentDescription = "Next")
            }
        }
    }
}

@Composable
private fun NowPlayingScreen(
    item: MediaItem?,
    isPlaying: Boolean,
    progress: PlaybackProgress,
    queue: List<MediaItem>,
    queueIndex: Int,
    error: String?,
    downloadVideoId: String?,
    onBack: () -> Unit,
    onPrevious: () -> Unit,
    onToggle: () -> Unit,
    onNext: () -> Unit,
    onSeek: (Long) -> Unit,
    onSelectQueue: (Int) -> Unit,
    onDownload: (() -> Unit)?,
) {
    var dragValue by remember(item?.mediaId) { mutableStateOf<Float?>(null) }
    val downloads by MinimalDownloads.states.collectAsState()
    val downloadState = downloadVideoId?.let { downloads[it] }
    val positionMs = progress.positionMs
    val durationMs = progress.durationMs

    Column(
        modifier = Modifier
            .fillMaxSize()
            .systemBarsPadding()
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.Rounded.ArrowBack, contentDescription = "Back")
            }
            Text(
                "Now Playing",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
            )
            if (onDownload != null) {
                DownloadButton(state = downloadState, onClick = onDownload)
            }
        }

        Spacer(Modifier.height(16.dp))

        AsyncImage(
            model = item?.mediaMetadata?.artworkUri,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(200.dp)
                .clip(RoundedCornerShape(16.dp)),
        )

        Spacer(Modifier.height(16.dp))

        Text(
            text = item?.mediaMetadata?.title?.toString().orEmpty(),
            style = MaterialTheme.typography.headlineSmall,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = item?.mediaMetadata?.artist?.toString().orEmpty(),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )

        Spacer(Modifier.height(12.dp))

        val max = durationMs.coerceAtLeast(1L).toFloat()
        val shown = dragValue ?: positionMs.coerceIn(0L, durationMs.coerceAtLeast(0L)).toFloat()
        Slider(
            value = shown.coerceIn(0f, max),
            onValueChange = { dragValue = it },
            valueRange = 0f..max,
            onValueChangeFinished = {
                dragValue?.let { onSeek(it.toLong()) }
                dragValue = null
            },
            modifier = Modifier.fillMaxWidth(),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(formatTime(shown.toLong()), style = MaterialTheme.typography.labelSmall)
            Text(formatTime(durationMs), style = MaterialTheme.typography.labelSmall)
        }

        Spacer(Modifier.height(8.dp))

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            IconButton(onClick = onPrevious) {
                Icon(Icons.Rounded.SkipPrevious, contentDescription = "Previous")
            }
            IconButton(onClick = onToggle) {
                Icon(
                    if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = if (isPlaying) "Pause" else "Play",
                    modifier = Modifier.size(40.dp),
                )
            }
            IconButton(onClick = onNext) {
                Icon(Icons.Rounded.SkipNext, contentDescription = "Next")
            }
        }

        error?.let {
            Spacer(Modifier.height(8.dp))
            Text(
                text = it,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
            )
        }

        if (queue.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Up next",
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "${queueIndex + 1} / ${queue.size}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            ) {
                itemsIndexed(queue, key = { index, queued -> "${queued.mediaId}:$index" }) { index, queued ->
                    TrackRow(
                        title = queued.mediaMetadata.title?.toString().orEmpty(),
                        artist = queued.mediaMetadata.artist?.toString().orEmpty(),
                        artwork = queued.mediaMetadata.artworkUri,
                        durationText = null,
                        onClick = { onSelectQueue(index) },
                        trailing = {
                            if (index == queueIndex) {
                                Icon(
                                    Icons.Rounded.PlayArrow,
                                    contentDescription = "Now playing",
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                            }
                        },
                    )
                }
            }
        }
    }
}

private class PlaybackProgress {
    var positionMs by mutableLongStateOf(0L)
    var durationMs by mutableLongStateOf(0L)
}

private fun snapshotQueue(controller: MediaController): List<MediaItem> =
    (0 until controller.mediaItemCount).mapNotNull { controller.getMediaItemAt(it) }

private fun Song.toMediaItem(): MediaItem = MediaItem.Builder()
    .setMediaId(videoId)
    .setUri(Uri.parse("bitchord://watch?v=$videoId"))
    .setMediaMetadata(
        MediaMetadata.Builder()
            .setTitle(title)
            .setArtist(artist)
            .setArtworkUri(thumbnailUrl?.let { Uri.parse(it) })
            .build(),
    )
    .build()

private fun formatTime(ms: Long): String {
    val totalSeconds = (ms / 1000L).coerceAtLeast(0L)
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return "%d:%02d".format(minutes, seconds)
}
