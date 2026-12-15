package com.mymusic

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.ClipData
import android.content.Intent
import android.graphics.Canvas as AndroidCanvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import android.os.Build
import android.os.Bundle
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import android.graphics.Rect
import android.graphics.RectF
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.mymusic.data.MusicDatabase
import com.mymusic.data.MusicRepository
import com.mymusic.data.PlayEvent
import com.mymusic.data.Track
import com.mymusic.media.LocalMusicScanner
import com.mymusic.player.MusicPlayerService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.AnimatedVisibility
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.mymusic.media.GenreAnalysisWorker
import com.mymusic.media.ArtworkStore
import com.mymusic.media.ArtworkExtractionWorker
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import com.mymusic.data.PlayHistoryBackup
class MainActivity : ComponentActivity() {
    private lateinit var scanner: LocalMusicScanner
    private lateinit var repository: MusicRepository

    private val scanPrefs by lazy {
        getSharedPreferences("mymusic_scan_state", MODE_PRIVATE)
    }
    private var mediaController by mutableStateOf<MediaController?>(null)
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var statusText by mutableStateOf("")
    private var currentTitle by mutableStateOf("Nessun brano in riproduzione")
    private var currentArtist by mutableStateOf("")
    private var currentAlbum by mutableStateOf("")
    private var isPlaying by mutableStateOf(false)
    private var showPlayerScreen by mutableStateOf(false)
    private var showWrappedScreen by mutableStateOf(false)
    private var currentPosition by mutableLongStateOf(0L)
    private var duration by mutableLongStateOf(0L)
    private var shuffleEnabled by mutableStateOf(false)
    private var repeatMode by mutableIntStateOf(Player.REPEAT_MODE_OFF)

    @SuppressLint("UnusedBoxWithConstraintsScope")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = android.graphics.Color.TRANSPARENT
        window.navigationBarColor = android.graphics.Color.TRANSPARENT
        // Consente alla UI edge-to-edge di estendersi anche nell'area del display cutout/notch.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode =
                    if (Build.VERSION.SDK_INT >= 35) {
                        android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                    } else {
                        android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                    }
            }
        }

        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        repository = MusicRepository(MusicDatabase.getInstance(applicationContext).musicDao())
        scanner = LocalMusicScanner(applicationContext, repository)

        setContent {
            val tracks by repository.getAllTracks().collectAsState(initial = emptyList())
            val folders by repository.getFolders().collectAsState(initial = emptyList())
            var selectedFolderPath by remember { mutableStateOf<String?>(null) }
            var selectedSection by rememberSaveable { mutableStateOf("library") }
            var wrapMonths by rememberSaveable { mutableIntStateOf(1) }
            val wrapStart = remember(wrapMonths) {
                java.util.Calendar.getInstance().apply { add(java.util.Calendar.MONTH, -wrapMonths) }.timeInMillis
            }
            val wrapEventsFlow = remember(wrapMonths, wrapStart) {
                repository.getEventsBetween(
                    wrapStart,
                    Long.MAX_VALUE
                )
            }
            val wrapEvents by wrapEventsFlow.collectAsState(initial = emptyList())
            val folderFlow = remember(selectedFolderPath) {
                selectedFolderPath?.let(repository::getTracksInFolder) ?: flowOf(emptyList<Track>())
            }
            val folderTracks by folderFlow.collectAsState(initial = emptyList())

            MaterialTheme(colorScheme = darkColorScheme(
                background = Color.Black,
                surface = Color(0xFF151515),
                primary = Color(0xFFFF2D78),
                onBackground = Color(0xFFF5F5F5),
                onSurface = Color(0xFFF5F5F5)
            )) {

                BackHandler(
                    showPlayerScreen || selectedFolderPath != null || selectedSection != "library"
                ) {
                    when {
                        showPlayerScreen -> showPlayerScreen = false
                        selectedFolderPath != null -> selectedFolderPath = null
                        selectedSection != "library" -> selectedSection = "library"
                    }
                }

                LaunchedEffect(mediaController) {
                    while (true) {
                        updatePlayerState()
                        delay(300)
                    }
                }

                Surface(
                    Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    BoxWithConstraints(Modifier.fillMaxSize()) {

                        val expandedNavigation = maxWidth >= 600.dp

                        val sectionContent: @Composable () -> Unit = {
                            when (selectedSection) {
                                "wrap" -> {
                                    WrappedScreen(
                                        events = wrapEvents,
                                        tracks = tracks,
                                        months = wrapMonths,
                                        onMonthsChange = { wrapMonths = it },
                                        onBack = { selectedSection = "library" },
                                        onShare = {
                                            shareWrapImage(wrapEvents, tracks, wrapMonths)
                                        }
                                    )
                                }

                                "more" -> {
                                    MoreScreen(
                                        repository = repository,
                                        onManageFolders = { openMusicFolderPicker() }
                                    )
                                }

                                else -> {
                                    LibraryScreen(
                                        tracks, folders, selectedFolderPath, folderTracks,
                                        statusText == "Scansione in corso…",
                                        currentTitle, currentArtist, currentAlbum,
                                        getCurrentArtworkUri(),                                        isPlaying, mediaController != null,
                                        shuffleEnabled,
                                        onCreateWrap = {
                                            lifecycleScope.launch {
                                                withContext(Dispatchers.IO) {
                                                    repository.refreshPlayEventGenresFromTracks()
                                                }
                                                selectedSection = "wrap"
                                            }
                                        },
                                        onScan = { requestPermissionAndScan() },
                                        onAddFolder = { openMusicFolderPicker() },
                                        onFolderClick = { selectedFolderPath = it },
                                        onBackToFolders = { selectedFolderPath = null },
                                        onTrackClick = {
                                            playTrack(
                                                if (selectedFolderPath != null) folderTracks else tracks,
                                                it
                                            )
                                            showPlayerScreen = true
                                        },
                                        onMiniPlayerClick = { showPlayerScreen = true },
                                        onPlayPause = { togglePlayback() },
                                        onShuffleFolder = {
                                            val controller = mediaController
                                            if (controller != null) {
                                                if (controller.shuffleModeEnabled) {
                                                    controller.shuffleModeEnabled = false
                                                    shuffleEnabled = false
                                                } else {
                                                    playFolderShuffled(folderTracks)
                                                }
                                            }
                                        }
                                    )
                                }
                            }
                        }

                        if (expandedNavigation) {
                            Row(Modifier.fillMaxSize()) {
                                NavigationRail {
                                    NavigationRailItem(
                                        selected = selectedSection == "library",
                                        onClick = {
                                            selectedSection = "library"
                                            selectedFolderPath = null
                                        },
                                        icon = {
                                            Icon(Icons.Default.MusicNote, contentDescription = "Musica")
                                        },
                                        label = { Text("Musica") }
                                    )

                                    NavigationRailItem(
                                        selected = selectedSection == "wrap",
                                        onClick = { selectedSection = "wrap" },
                                        icon = {
                                            Icon(Icons.Default.AutoAwesome, contentDescription = "Wrap")
                                        },
                                        label = { Text("Wrap") }
                                    )

                                    NavigationRailItem(
                                        selected = selectedSection == "more",
                                        onClick = { selectedSection = "more" },
                                        icon = {
                                            Icon(Icons.Default.MoreHoriz, contentDescription = "Altro")
                                        },
                                        label = { Text("Altro") }
                                    )
                                }

                                Box(
                                    Modifier
                                        .weight(1f)
                                        .fillMaxHeight()
                                        .windowInsetsPadding(WindowInsets.navigationBars)
                                ) {
                                    sectionContent()
                                }
                            }
                        } else {
                            Column(Modifier.fillMaxSize()) {
                                Box(Modifier.weight(1f).fillMaxWidth()) {
                                    sectionContent()
                                }

                                NavigationBar {
                                    NavigationBarItem(
                                        selected = selectedSection == "library",
                                        onClick = {
                                            selectedSection = "library"
                                            selectedFolderPath = null
                                        },
                                        icon = {
                                            Icon(Icons.Default.MusicNote, contentDescription = "Musica")
                                        },
                                        label = { Text("Musica") }
                                    )

                                    NavigationBarItem(
                                        selected = selectedSection == "wrap",
                                        onClick = { selectedSection = "wrap" },
                                        icon = {
                                            Icon(Icons.Default.AutoAwesome, contentDescription = "Wrap")
                                        },
                                        label = { Text("Wrap") }
                                    )

                                    NavigationBarItem(
                                        selected = selectedSection == "more",
                                        onClick = { selectedSection = "more" },
                                        icon = {
                                            Icon(Icons.Default.MoreHoriz, contentDescription = "Altro")
                                        },
                                        label = { Text("Altro") }
                                    )
                                }
                            }
                        }

                        AnimatedVisibility(
                            visible = showPlayerScreen,
                            modifier = Modifier.fillMaxSize(),
                            enter = slideInVertically { it } +
                                    scaleIn(
                                        initialScale = 0.88f,
                                        transformOrigin = TransformOrigin(0.5f, 1f)
                                    ) + fadeIn(),
                            exit = slideOutVertically { it } +
                                    scaleOut(
                                        targetScale = 0.72f,
                                        transformOrigin = TransformOrigin(0.5f, 1f)
                                    ) + fadeOut()
                        ) {
                            PlayerScreen(
                                currentTitle, currentArtist, currentAlbum,
                                getCurrentArtworkUri(),
                                isPlaying, currentPosition, duration,
                                shuffleEnabled, repeatMode,
                                onBack = { showPlayerScreen = false },
                                onPlayPause = { togglePlayback() },
                                onPrevious = { mediaController?.seekToPreviousMediaItem() },
                                onNext = { mediaController?.seekToNextMediaItem() },
                                onSeek = { mediaController?.seekTo(it) },
                                onShuffle = {
                                    mediaController?.let {
                                        it.shuffleModeEnabled = !it.shuffleModeEnabled
                                        shuffleEnabled = it.shuffleModeEnabled
                                    }
                                },
                                onRepeat = {
                                    mediaController?.let {
                                        it.repeatMode = when (it.repeatMode) {
                                            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                                            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                                            else -> Player.REPEAT_MODE_OFF
                                        }
                                        repeatMode = it.repeatMode
                                    }
                                },
                                onShare = {
                                    shareTrackImage(
                                        currentTitle,
                                        currentArtist,
                                        currentAlbum,
                                        getCurrentArtworkUri()
                                    )
                                }
                            )
                        }
                    }
                }
            }
        }

        if (savedInstanceState == null) {
            val selectedFolders = getSharedPreferences(
                MusicFolderPickerActivity.PREFS_NAME, MODE_PRIVATE
            ).getStringSet(MusicFolderPickerActivity.PREFS_KEY, emptySet()).orEmpty()

            if (selectedFolders.isEmpty()) {
                openMusicFolderPicker()
            } else {
                val hasCompletedScan = scanPrefs.getBoolean("has_completed_scan", false)

                if (!hasCompletedScan) {
                    scanMusic()
                } else {
                    enqueueGenreAnalysis()
                }
            }
        }
    }

    override fun onStart() { super.onStart(); connectToPlayer() }

    override fun onStop() {
        controllerFuture?.let(MediaController::releaseFuture)
        controllerFuture = null
        mediaController = null
        super.onStop()
    }

    private fun connectToPlayer() {
        val token = SessionToken(this, ComponentName(this, MusicPlayerService::class.java))
        val future = MediaController.Builder(this, token).buildAsync()
        controllerFuture = future
        future.addListener({
            try { mediaController = future.get(); updatePlayerState() }
            catch (_: Exception) { statusText = "Impossibile collegarsi al player." }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun updatePlayerState() {
        val c = mediaController ?: return
        val item = c.currentMediaItem
        currentTitle = item?.mediaMetadata?.title?.toString() ?: "Nessun brano in riproduzione"
        currentArtist = item?.mediaMetadata?.artist?.toString().orEmpty()
        currentAlbum = item?.mediaMetadata?.albumTitle?.toString().orEmpty()
        isPlaying = c.isPlaying
        currentPosition = c.currentPosition.coerceAtLeast(0L)
        duration = c.duration.takeIf { it >= 0L } ?: 0L
        shuffleEnabled = c.shuffleModeEnabled
        repeatMode = c.repeatMode
    }

    private fun getCurrentArtworkUri(): Uri? {
        val item = mediaController?.currentMediaItem ?: return null
        val metadata = item.mediaMetadata
        val trackId = item.mediaId.toLongOrNull() ?: return metadata.artworkUri

        return ArtworkStore.artworkUri(
            applicationContext,
            metadata.albumTitle?.toString().orEmpty(),
            metadata.artist?.toString().orEmpty(),
            trackId
        ) ?: metadata.artworkUri
    }
    private fun shareWrapImage(
        events: List<PlayEvent>,
        tracks: List<Track>,
        months: Int
    ) {
        val width = 1080
        val height = 1920
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = AndroidCanvas(bitmap)

        try {
            val background = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    0f, 0f, width.toFloat(), height.toFloat(),
                    intArrayOf(
                        0xFF211044.toInt(),
                        0xFF76245F.toInt(),
                        0xFFE65378.toInt()
                    ),
                    null,
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), background)

            fun drawText(
                value: String,
                y: Float,
                size: Float,
                color: Int = 0xFFFFFFFF.toInt(),
                bold: Boolean = false
            ) {
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = color
                    textSize = size
                    textAlign = Paint.Align.CENTER
                    typeface = Typeface.create(
                        "sans-serif",
                        if (bold) Typeface.BOLD else Typeface.NORMAL
                    )
                }
                canvas.drawText(value, width / 2f, y, paint)
            }

            fun fit(value: String, maxChars: Int = 36): String =
                if (value.length > maxChars) {
                    value.take(maxChars - 1).trimEnd() + "…"
                } else {
                    value
                }

            // Mantiene gli stessi criteri e le stesse statistiche mostrati nel Wrap.
            val valid = events.filter { it.counted }
            val totalMs = events.sumOf { it.msPlayed.coerceAtLeast(0L) }
            val totalMinutes = totalMs / 60_000L
            val totalSeconds = (totalMs % 60_000L) / 1_000L
            val topArtist = valid
                .groupBy { it.artist.trim() }
                .filterKeys { it.isNotBlank() }
                .maxByOrNull { it.value.size }
                ?.key ?: "Ancora da scoprire"
            val topTrack = events.asSequence()
                .filter { it.title.isNotBlank() }
                .groupBy { it.title.trim() to it.artist.trim() }
                .maxByOrNull { (_, plays) -> plays.sumOf { it.msPlayed } }
            val topAlbum = events
                .filter { it.album.isNotBlank() }
                .groupBy { it.album.trim() }
                .maxByOrNull { entry -> entry.value.sumOf { it.msPlayed } }
                ?.key ?: "—"
            val topGenre = calculateTopGenre(events, tracks) ?: "—"
            val period = if (months == 1) "ULTIMO MESE" else "ULTIMI $months MESI"

            drawText("MYMUSIC · YOUR SOUNDTRACK", 190f, 34f, 0xFFFFD8E8.toInt(), true)
            drawText("IL TUO WRAP", 310f, 82f, 0xFFFFFFFF.toInt(), true)
            drawText(period, 380f, 32f, 0xFFFFD8E8.toInt())

            val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0x33201044
            }
            val cards = listOf(
                RectF(75f, 470f, 1005f, 680f),
                RectF(75f, 720f, 1005f, 930f),
                RectF(75f, 970f, 1005f, 1180f),
                RectF(75f, 1220f, 1005f, 1430f),
                RectF(75f, 1470f, 1005f, 1680f)
            )
            cards.forEach { canvas.drawRoundRect(it, 32f, 32f, cardPaint) }

            drawText("TEMPO DI ASCOLTO", 535f, 30f, 0xFFFFD8E8.toInt())
            drawText(
                "$totalMinutes min ${"%02d".format(totalSeconds)} sec",
                625f, 58f, 0xFFFFFFFF.toInt(), true
            )

            drawText("IL TUO ARTISTA PREFERITO", 785f, 28f, 0xFFFFD8E8.toInt())
            drawText(fit(topArtist), 865f, 46f, 0xFFFFFFFF.toInt(), true)

            drawText("IL TUO BRANO PREFERITO", 1035f, 28f, 0xFFFFD8E8.toInt())
            drawText(
                fit(topTrack?.key?.first ?: "Nessun brano ancora", 34),
                1100f, 42f, 0xFFFFFFFF.toInt(), true
            )
            drawText(
                fit(topTrack?.key?.second.orEmpty(), 40),
                1145f, 27f, 0xFFFFD8E8.toInt()
            )

            drawText("TOP ALBUM", 1295f, 28f, 0xFFFFD8E8.toInt())
            drawText(fit(topAlbum), 1375f, 46f, 0xFFFFFFFF.toInt(), true)

            drawText("GENERE PIÙ ASCOLTATO", 1545f, 28f, 0xFFFFD8E8.toInt())
            drawText(fit(topGenre), 1625f, 46f, 0xFFFFFFFF.toInt(), true)
            drawText("CREATO CON MYMUSIC", 1800f, 28f, 0xFFFFD8E8.toInt())

            val directory = File(cacheDir, "wrapped").apply { mkdirs() }
            val imageFile = File.createTempFile("mymusic-wrap-", ".png", directory)
            FileOutputStream(imageFile).use {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
            }

            val imageUri = FileProvider.getUriForFile(
                this,
                "$packageName.fileprovider",
                imageFile
            )
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, imageUri)
                putExtra(Intent.EXTRA_TITLE, "Il mio Wrap MyMusic")
                clipData = ClipData.newUri(contentResolver, "MyMusic Wrap", imageUri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(shareIntent, "Condividi il tuo Wrap"))
        } catch (e: Exception) {
            statusText = "Impossibile condividere il Wrap: ${e.localizedMessage ?: "errore"}"
        } finally {
            bitmap.recycle()
        }
    }

    private fun shareTrackImage(
        title: String,
        artist: String,
        album: String,
        artworkUri: Uri?
    ) {
        val width = 1080
        val height = 1920
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = AndroidCanvas(bitmap)

        try {
            val background = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    0f, 0f, width.toFloat(), height.toFloat(),
                    intArrayOf(
                        0xFF211044.toInt(),
                        0xFF76245F.toInt(),
                        0xFFE65378.toInt()
                    ),
                    null,
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), background)

            fun drawText(
                value: String,
                y: Float,
                size: Float,
                color: Int = 0xFFFFFFFF.toInt(),
                bold: Boolean = false
            ) {
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = color
                    textSize = size
                    textAlign = Paint.Align.CENTER
                    typeface = Typeface.create(
                        "sans-serif",
                        if (bold) Typeface.BOLD else Typeface.NORMAL
                    )
                }
                canvas.drawText(value, width / 2f, y, paint)
            }

            fun fit(value: String, maxChars: Int = 32): String =
                if (value.length > maxChars) {
                    value.take(maxChars - 1).trimEnd() + "…"
                } else {
                    value
                }

            val cover = artworkUri?.let { uri ->
                runCatching {
                    contentResolver.openInputStream(uri)?.use {
                        BitmapFactory.decodeStream(it)
                    }
                }.getOrNull()
            }

            if (cover != null) {
                val side = minOf(cover.width, cover.height)
                val left = (cover.width - side) / 2
                val top = (cover.height - side) / 2

                val source = Rect(left, top, left + side, top + side)
                val destination = RectF(120f, 420f, 960f, 1260f)

                canvas.drawBitmap(
                    cover,
                    source,
                    destination,
                    Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
                )
                cover.recycle()
            }

            drawText(fit(title, 34), 1400f, 54f, 0xFFFFFFFF.toInt(), true)
            drawText(fit(artist, 42), 1480f, 38f, 0xFFFFD8E8.toInt())

            if (album.isNotBlank()) {
                drawText(fit(album, 42), 1540f, 28f, 0xFFEEDDED.toInt())
            }

            val directory = File(cacheDir, "wrapped").apply { mkdirs() }
            val imageFile = File.createTempFile(
                "mymusic-track-",
                ".png",
                directory
            )
            FileOutputStream(imageFile).use {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
            }

            val imageUri = FileProvider.getUriForFile(
                this,
                "$packageName.fileprovider",
                imageFile
            )

            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, imageUri)
                putExtra(Intent.EXTRA_TITLE, "Sto ascoltando $title")
                clipData = ClipData.newUri(
                    contentResolver,
                    "MyMusic - $title",
                    imageUri
                )
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }

            startActivity(
                Intent.createChooser(shareIntent, "Condividi questo brano")
            )
        } catch (e: Exception) {
            statusText = "Impossibile condividere il brano: ${e.localizedMessage ?: "errore"}"
        } finally {
            bitmap.recycle()
        }
    }

    private fun playTrack(tracks: List<Track>, selected: Track) {
        val c = mediaController ?: run {
            statusText = "Connessione al player in corso. Riprova tra un momento."
            return
        }
        val items = tracks.map { t ->

            val artworkData = ArtworkStore.artworkBytes(
                applicationContext,
                t.album,
                t.artist,
                t.id
            )

            val artworkUri = ArtworkStore.artworkUri(
                applicationContext,
                t.album,
                t.artist,
                t.id
            )

            val metadataBuilder = MediaMetadata.Builder()
                .setTitle(t.title)
                .setArtist(t.artist)
                .setAlbumTitle(t.album)

            if (artworkUri != null) {
                metadataBuilder.setArtworkUri(artworkUri)
            }

            if (artworkData != null) {
                metadataBuilder.setArtworkData(
                    artworkData,
                    MediaMetadata.PICTURE_TYPE_FRONT_COVER
                )
            }

            MediaItem.Builder()
                .setMediaId(t.id.toString())
                .setUri(t.uri)
                .setMediaMetadata(metadataBuilder.build())
                .build()
        }
        c.setMediaItems(items, tracks.indexOfFirst { it.id == selected.id }.coerceAtLeast(0), 0L)
        c.prepare(); c.play(); updatePlayerState()
    }

    private fun playFolderShuffled(tracks: List<Track>) {
        val controller = mediaController ?: return

        if (tracks.isEmpty()) return

        val items = tracks.map { t ->

            val artworkData = ArtworkStore.artworkBytes(
                applicationContext,
                t.album,
                t.artist,
                t.id
            )

            val artworkUri = ArtworkStore.artworkUri(
                applicationContext,
                t.album,
                t.artist,
                t.id
            )

            val metadataBuilder = MediaMetadata.Builder()
                .setTitle(t.title)
                .setArtist(t.artist)
                .setAlbumTitle(t.album)

            if (artworkUri != null) {
                metadataBuilder.setArtworkUri(artworkUri)
            }

            MediaItem.Builder()
                .setMediaId(t.id.toString())
                .setUri(t.uri)
                .setMediaMetadata(metadataBuilder.build())
                .build()
        }

        // Attiva la modalità casuale prima di impostare la nuova coda.
        controller.shuffleModeEnabled = true
        shuffleEnabled = true

        // Il primo brano viene scelto casualmente.
        val randomIndex = tracks.indices.random()

        controller.setMediaItems(items, randomIndex, 0L)
        controller.prepare()
        controller.play()

        showPlayerScreen = true
        updatePlayerState()
    }
    private fun togglePlayback() {
        val c = mediaController ?: return
        if (c.isPlaying) c.pause() else c.play()
        updatePlayerState()
    }

    private fun requestPermissionAndScan() {
        val selectedFolders = getSharedPreferences(
            MusicFolderPickerActivity.PREFS_NAME, MODE_PRIVATE
        ).getStringSet(MusicFolderPickerActivity.PREFS_KEY, emptySet()).orEmpty()
        if (selectedFolders.isEmpty()) openMusicFolderPicker() else scanMusic()
    }

    private fun openMusicFolderPicker() {
        startActivityForResult(
            Intent(this, MusicFolderPickerActivity::class.java),
            REQUEST_PICK_MUSIC_FOLDER
        )
    }

    @Deprecated("Usato per ricevere il risultato del selettore cartelle SAF")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_PICK_MUSIC_FOLDER) return

        val selectedFolders = getSharedPreferences(
            MusicFolderPickerActivity.PREFS_NAME, MODE_PRIVATE
        ).getStringSet(MusicFolderPickerActivity.PREFS_KEY, emptySet()).orEmpty()
        if (resultCode == RESULT_OK && selectedFolders.isNotEmpty()) {
            scanMusic()
        } else {
            statusText = "Seleziona una cartella per permettere a MyMusic di trovare i tuoi brani."
        }
    }

    private fun enqueueGenreAnalysis() {
        val analysisRequest =
            OneTimeWorkRequestBuilder<GenreAnalysisWorker>()
                .build()

        WorkManager.getInstance(applicationContext)
            .enqueueUniqueWork(
                "genre_analysis",
                ExistingWorkPolicy.KEEP,
                analysisRequest
            )
    }

    private fun scanMusic() {
        lifecycleScope.launch {
            statusText = "Scansione in corso…"

            try {
                scanner.scan { message ->
                    withContext(Dispatchers.Main) {
                        statusText = message
                    }
                }

                scanPrefs.edit()
                    .putBoolean("has_completed_scan", true)
                    .apply()

                val analysisRequest =
                    OneTimeWorkRequestBuilder<GenreAnalysisWorker>()
                        .build()
                val artworkRequest =
                    OneTimeWorkRequestBuilder<ArtworkExtractionWorker>()
                        .build()

                WorkManager.getInstance(applicationContext)
                    .enqueueUniqueWork(
                        "artwork_extraction",
                        ExistingWorkPolicy.APPEND_OR_REPLACE,
                        artworkRequest
                    )

                WorkManager.getInstance(applicationContext)
                    .enqueueUniqueWork(
                        "genre_analysis",
                        ExistingWorkPolicy.APPEND_OR_REPLACE,
                        analysisRequest
                    )

            } catch (e: Exception) {
                statusText = "Errore durante la scansione: ${
                    e.localizedMessage ?: "errore sconosciuto"
                }"
            }
        }
    }

    companion object {
        private const val REQUEST_PICK_MUSIC_FOLDER = 7401
    }
}


@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LibraryScreen(
    tracks: List<Track>, folders: List<String>, selectedFolderPath: String?,
    folderTracks: List<Track>, isScanning: Boolean, currentTitle: String,
    currentArtist: String, currentAlbum: String, currentArtworkUri: Uri?,
    isPlaying: Boolean, hasController: Boolean, shuffleEnabled: Boolean,
    onCreateWrap: () -> Unit, onScan: () -> Unit, onAddFolder: () -> Unit,
    onFolderClick: (String) -> Unit, onBackToFolders: () -> Unit,
    onTrackClick: (Track) -> Unit, onMiniPlayerClick: () -> Unit,
    onPlayPause: () -> Unit, onShuffleFolder: () -> Unit,
) {
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var searchText by rememberSaveable { mutableStateOf("") }
    val visibleFolders = folders.distinct()
    val visibleTracks = (if (selectedFolderPath == null) tracks else folderTracks).filter {
        it.title.contains(searchText, true) || it.artist.contains(searchText, true)
    }

    val screenWidth = LocalConfiguration.current.screenWidthDp
    val horizontalPadding = if (screenWidth >= 700) 40.dp else 20.dp
    Column(Modifier.fillMaxSize().padding(horizontal = horizontalPadding)) {
        Row(
            Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.background)
                .statusBarsPadding()
                .padding(top = 12.dp, bottom = 18.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Musica", style = MaterialTheme.typography.headlineLarge, fontSize = if (screenWidth >= 700) 38.sp else 30.sp,
                modifier = Modifier.weight(1f))
            if (searchOpen) {
                OutlinedTextField(
                    value = searchText, onValueChange = { searchText = it },
                    modifier = Modifier.weight(1.5f), singleLine = true,
                    placeholder = { Text("Cerca") }, trailingIcon = {
                        IconButton(onClick = { searchText = ""; searchOpen = false }) {
                            Icon(Icons.Default.Close, "Chiudi ricerca")
                        }
                    }
                )
            } else {
                IconButton(onClick = { searchOpen = true }) { Icon(Icons.Default.Search, "Cerca") }
            }
        }

        if (isScanning) LinearProgressIndicator(Modifier.fillMaxWidth())

        if (selectedFolderPath == null && searchText.isBlank()) {
            Text("Elenco cartelle", style = MaterialTheme.typography.titleLarge)
            Text("${visibleFolders.size} cartelle", color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBackToFolders) {
                    Icon(Icons.Default.ArrowBack, "Tutte le cartelle")
                }

                Text(
                    selectedFolderPath?.trimEnd('/')?.substringAfterLast('/')?.ifBlank { "Musica" }
                        ?: "Risultati ricerca",
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )

                if (selectedFolderPath != null) {
                    IconButton(
                        onClick = onShuffleFolder,
                        enabled = folderTracks.isNotEmpty()
                    ) {
                        Icon(
                            Icons.Default.Shuffle,
                            contentDescription = if (shuffleEnabled) "Disattiva casuale" else "Riproduci casualmente",
                            tint = if (shuffleEnabled)
                                MaterialTheme.colorScheme.primary
                            else
                                MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
            Text("${visibleTracks.size} brani", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        Spacer(Modifier.height(18.dp))
        val showingFolders = selectedFolderPath == null && searchText.isBlank()
        val empty = if (showingFolders) visibleFolders.isEmpty() else visibleTracks.isEmpty()
        PullToRefreshBox(
            isRefreshing = isScanning,
            onRefresh = onScan,
            modifier = Modifier.weight(1f).fillMaxWidth()
        ) {
            if (empty) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        if (searchText.isNotBlank()) "Nessun risultato"
                        else if (tracks.isEmpty()) "Nessuna musica trovata.\nTrascina verso il basso per aggiornare."
                        else "Questa cartella non contiene brani.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(top = 8.dp, bottom = 18.dp)
                ) {
                    if (showingFolders) {
                        items(visibleFolders, key = { it }) { path -> FolderRow(path) { onFolderClick(path) } }
                    } else {
                        items(visibleTracks, key = { it.id }) { track -> TrackRow(track) { onTrackClick(track) } }
                    }
                }
            }
        }
        if (hasController) {
            MiniPlayer(
                currentTitle,
                currentArtist,
                currentAlbum,
                currentArtworkUri,
                isPlaying,
                onMiniPlayerClick,
                onPlayPause
            )
        }
    }
}

@Composable
private fun FolderRow(path: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Default.Folder, null, modifier = Modifier.size(42.dp))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(path.trimEnd('/').substringAfterLast('/').ifBlank { "Musica" },
                style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(path, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@SuppressLint("UnusedBoxWithConstraintsScope")
@Composable
private fun PlayerScreen(
    title: String, artist: String, album: String, artworkUri: Uri?, isPlaying: Boolean, position: Long, duration: Long,
    shuffleEnabled: Boolean, repeatMode: Int, onBack: () -> Unit, onPlayPause: () -> Unit,
    onPrevious: () -> Unit, onNext: () -> Unit, onSeek: (Long) -> Unit,
    onShuffle: () -> Unit, onRepeat: () -> Unit,onShare: () -> Unit
) {
    var downDrag by remember { mutableFloatStateOf(0f) }
    var isDragging by remember { mutableStateOf(false) }
    var isDismissing by remember { mutableStateOf(false) }

    val animatedDrag by animateFloatAsState(
        targetValue = if (isDragging || isDismissing) downDrag else 0f,
        animationSpec = spring(
            dampingRatio = 0.82f,
            stiffness = 420f
        ),
        label = "player-dismiss"
    )

    val visualDrag = if (isDragging || isDismissing) downDrag else animatedDrag
    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .pointerInput(onBack) {
                val dismissThreshold = maxOf(
                    size.height * 0.18f,
                    120.dp.toPx()
                )

                detectVerticalDragGestures(
                    onDragStart = {
                        isDragging = true
                    },
                    onVerticalDrag = { change, dy ->
                        change.consume()
                        downDrag = (downDrag + dy).coerceAtLeast(0f)
                    },
                    onDragEnd = {
                        val shouldDismiss = downDrag >= dismissThreshold

                        isDragging = false
                        if (shouldDismiss) {
                            isDismissing = true
                            onBack()
                        } else {
                            downDrag = 0f
                        }
                    },
                    onDragCancel = {
                        isDragging = false
                        if (!isDismissing) downDrag = 0f
                    }
                )
            }
            .graphicsLayer {
                val progress = (visualDrag / 220f).coerceIn(0f, 1f)
                translationY = visualDrag
                scaleX = 1f - progress * 0.12f
                scaleY = 1f - progress * 0.12f
                alpha = 1f - progress * 0.12f
            }
            .background(Color.Black)
    ) {
        val compact = maxHeight < 720.dp
        val side = if (maxWidth > 700.dp) 96.dp else 24.dp
        val artSize = (maxHeight * if (compact) .34f else .43f)
            .coerceAtMost(maxWidth - side * 2).coerceAtLeast(120.dp)
        Column(
            Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(
                    horizontal = side,
                    vertical = if (compact) 10.dp else 24.dp
                ),
            verticalArrangement = Arrangement.SpaceEvenly,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.width(48.dp))
                Spacer(Modifier.weight(1f))
                Text("IN RIPRODUZIONE", style = MaterialTheme.typography.labelMedium)
                Spacer(Modifier.weight(1f))
                IconButton(onClick = onShare) {
                    Icon(Icons.Default.Share, contentDescription = "Condividi brano")
                }
            }
            Spacer(Modifier.height(if (compact) 8.dp else 20.dp))
            Surface(
                Modifier.size(artSize).pointerInput(Unit) {
                    var horizontal = 0f
                    detectHorizontalDragGestures(
                        onHorizontalDrag = { _, amount -> horizontal += amount },
                        onDragEnd = {
                            if (horizontal > 65f) onPrevious()
                            else if (horizontal < -65f) onNext()
                            horizontal = 0f
                        },
                        onDragCancel = { horizontal = 0f }
                    )
                },
                shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surface
            ) {
                AlbumArtwork(artworkUri, Modifier.fillMaxSize())
            }
            Spacer(Modifier.height(if (compact) 12.dp else 22.dp))
            AnimatedContent(
                targetState = title,
                transitionSpec = {
                    (slideInHorizontally { it / 5 } + fadeIn()).togetherWith(
                        slideOutHorizontally { -it / 5 } + fadeOut()
                    )
                }, label = "track-change"
            ) { animatedTitle ->
                Text(animatedTitle, style = MaterialTheme.typography.titleLarge,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(artist, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (album.isNotBlank()) Text("Album · $album", style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(12.dp))
            val total = duration.coerceAtLeast(1L)
            var draggingSeek by remember { mutableStateOf(false) }
            var seekPosition by remember { mutableFloatStateOf(position.toFloat()) }
            LaunchedEffect(position, draggingSeek) {
                if (!draggingSeek) seekPosition = position.coerceIn(0L, total).toFloat()
            }
            Slider(
                value = seekPosition.coerceIn(0f, total.toFloat()),
                onValueChange = { seekPosition = it; draggingSeek = true },
                onValueChangeFinished = { onSeek(seekPosition.toLong()); draggingSeek = false },
                valueRange = 0f..total.toFloat()
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(formatTime(position), style = MaterialTheme.typography.bodySmall)
                Text(formatTime(duration), style = MaterialTheme.typography.bodySmall)
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onShuffle) { Icon(Icons.Default.Shuffle, "Casuale",
                    tint = if (shuffleEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface) }
                IconButton(onClick = onPrevious) { Icon(Icons.Default.SkipPrevious, "Precedente") }
                FilledIconButton(onClick = onPlayPause, modifier = Modifier.size(if (compact) 60.dp else 72.dp)) {
                    Icon(if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                        if (isPlaying) "Pausa" else "Riproduci", modifier = Modifier.size(36.dp))
                }
                IconButton(onClick = onNext) { Icon(Icons.Default.SkipNext, "Successivo") }
                IconButton(onClick = onRepeat) { Icon(
                    if (repeatMode == Player.REPEAT_MODE_ONE) Icons.Default.RepeatOne else Icons.Default.Repeat,
                    "Ripeti", tint = if (repeatMode != Player.REPEAT_MODE_OFF) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurface) }
            }
        }
    }
}

@Composable
private fun AlbumArtwork(uri: Uri?, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val bitmap by produceState<Bitmap?>(initialValue = null, uri) {
        value = if (uri == null) null else withContext(Dispatchers.IO) {
            runCatching { context.contentResolver.openInputStream(uri)?.use { stream -> BitmapFactory.decodeStream(stream) } }.getOrNull()
        }
    }
    if (bitmap != null) {
        Image(
            bitmap!!.asImageBitmap(),
            contentDescription = "Copertina album",
            modifier = modifier,
            contentScale = ContentScale.Crop
        )
    }
}

@Composable
private fun TrackRow(track: Track, onClick: () -> Unit) {
    val context = LocalContext.current

    val artworkUri = ArtworkStore.artworkUri(
        context,
        track.album,
        track.artist,
        track.id
    ) ?: track.albumId
        ?.takeIf { it > 0L }
        ?.let {
            Uri.parse("content://media/external/audio/albumart/$it")
        }

    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Surface(
            Modifier.size(48.dp),
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.surface
        ) {
            AlbumArtwork(
                artworkUri,
                Modifier.fillMaxSize()
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(track.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
            Text(
                if (track.album.isNotBlank()) "${track.artist} · ${track.album}" else track.artist,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun MiniPlayer(
    title: String,
    artist: String,
    album: String,
    artworkUri: Uri?,
    isPlaying: Boolean,
    onClick: () -> Unit,
    onPlayPause: () -> Unit
) {
    Surface(Modifier.fillMaxWidth().clickable(onClick = onClick), shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Surface(Modifier.size(44.dp), shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.background) {
                Box(contentAlignment = Alignment.Center) { (AlbumArtwork(artworkUri, Modifier.fillMaxSize())) }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                Text(artist, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (album.isNotBlank()) Text(album, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton(onClick = onPlayPause) {
                Icon(if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, if (isPlaying) "Pausa" else "Riproduci")
            }
        }
    }
}

@Composable
private fun WrappedScreen(
    events: List<PlayEvent>,
    tracks: List<Track>,
    months: Int,
    onMonthsChange: (Int) -> Unit,
    onBack: () -> Unit,
    onShare: () -> Unit
) {
    val valid = events.filter { it.counted }
    val totalMs = events.sumOf { it.msPlayed.coerceAtLeast(0L) }
    val totalMinutes = totalMs / 60_000L
    val totalSeconds = (totalMs % 60_000L) / 1_000L
    val listeningTime = "%d min %02d sec".format(totalMinutes, totalSeconds)
    val topArtist = valid.groupBy { it.artist.trim() }.filterKeys { it.isNotBlank() }
        .maxByOrNull { it.value.size }
    // Stesso criterio dell'immagine condivisa: somma dei millisecondi per brano.
    val topTrack = events.asSequence()
        .filter { it.title.isNotBlank() }
        .groupBy { it.title.trim() to it.artist.trim() }
        .maxByOrNull { (_, plays) -> plays.sumOf { it.msPlayed } }
    // Top album and genre are ranked by actual listening time, including partial sessions.
    val topAlbum = events.filter { it.album.isNotBlank() }
        .groupBy { it.album.trim() }
        .maxByOrNull { entry -> entry.value.sumOf { it.msPlayed } }
    val topGenre = calculateTopGenre(events, tracks)
    val periodLabel = if (months == 1) "ULTIMO MESE" else "ULTIMI $months MESI"
    val accent = Color(0xFFFF3D8D)
    LazyColumn(
        modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing),
        contentPadding = PaddingValues(vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, "Indietro") }
                Text("Il tuo Wrap", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f))
                IconButton(onClick = onShare) {
                    Icon(Icons.Default.Share, contentDescription = "Condividi il Wrap")
                }
            }
        }
        item {
            Card(shape = RoundedCornerShape(28.dp), modifier = Modifier.fillMaxWidth()) {
                Box(Modifier.fillMaxWidth().background(Brush.linearGradient(listOf(Color(0xFF5420A8), Color(0xFFB51D72), Color(0xFFFF6A4D)))).padding(22.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("MYMUSIC · YOUR SOUNDTRACK", style = MaterialTheme.typography.labelLarge, color = Color.White.copy(alpha = .8f))
                        Text("Questo sei tu, A tutto volume!", style = MaterialTheme.typography.headlineLarge, color = Color.White)
                        Text(periodLabel, style = MaterialTheme.typography.labelLarge, color = Color.White)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(1, 3, 6, 12).forEach { value ->
                                FilterChip(selected = months == value, onClick = { onMonthsChange(value) },
                                    label = { Text(if (value == 1) "1M" else "${value}M") })
                            }
                        }
                    }
                }
            }
        }
        item {
            StatCard("TEMPO DI ASCOLTO", listeningTime, Modifier.fillMaxWidth().padding(horizontal = 20.dp), Color(0xFF9D7BFF))        }
        item { WrappedHighlight("IL TUO ARTISTA PREFERITO", topArtist?.key ?: "Ancora da scoprire", "", "♬", Modifier.padding(horizontal = 20.dp)) }
        item { WrappedHighlight("IL TUO BRANO PREFERITO", topTrack?.key?.first ?: "Nessun brano ancora", topTrack?.key?.second ?: "", "♫", Modifier.padding(horizontal = 20.dp)) }
        item { WrappedHighlight("TOP ALBUM", topAlbum?.key ?: "—", "", "▣", Modifier.padding(horizontal = 20.dp)) }
        item { WrappedHighlight("GENERE PIÙ ASCOLTATO", topGenre ?: "—", "", "✦", Modifier.padding(horizontal = 20.dp)) }    }
}

@Composable
private fun StatCard(title: String, value: String, modifier: Modifier, accent: Color) {
    Card(modifier = modifier, shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = Color(0xFF191923))) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.labelSmall, color = accent)
            Text(value, style = MaterialTheme.typography.headlineMedium, color = Color.White)
        }
    }
}

@Composable
private fun WrappedHighlight(label: String, title: String, subtitle: String, symbol: String, modifier: Modifier = Modifier) {
    Card(modifier = modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = Color(0xFF191923))) {
        Row(Modifier.padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(symbol, style = MaterialTheme.typography.headlineLarge, color = Color(0xFFFF4B98))
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.labelSmall, color = Color(0xFFFF75AD))
                Text(title, style = MaterialTheme.typography.titleLarge, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (subtitle.isNotBlank()) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Color.LightGray)
            }
        }
    }
}
private fun calculateTopGenre(
    events: List<PlayEvent>,
    tracks: List<Track>
): String? {
    val genreByTrackId = tracks.associate { it.id to it.genre }
    val totals = mutableMapOf<String, Long>()

    events.forEach { event ->
        // Il catalogo corrente è la fonte autorevole: gli eventi storici possono
        // contenere un genere vecchio o nullo. L'evento resta il fallback.
        val rawGenre = genreByTrackId[event.trackId]
            ?.takeIf { it.isNotBlank() }
            ?: event.genre?.takeIf { it.isNotBlank() }
            ?: return@forEach

        val genres = rawGenre
            .split(",", ";", "/", "|")
            .mapNotNull { value ->
                val key = value.trim()
                    .lowercase()
                    .replace(Regex("[^a-z0-9]"), "")

                when (key) {
                    "hiphop", "rap" -> "hiphop"
                    "rnb", "rhythmandblues" -> "r&b"
                    "edm", "electronicdance" -> "electronic"
                    "classicalmusic" -> "classical"
                    else -> value.trim().lowercase()
                        .takeIf { it.isNotBlank() }
                }
            }
            .distinct()

        if (genres.isEmpty()) return@forEach

        val listenedMs = event.msPlayed.coerceAtLeast(0L)
        if (listenedMs <= 0L) return@forEach

        val baseWeight = listenedMs / genres.size
        val remainder = (listenedMs % genres.size).toInt()

        genres.forEachIndexed { index, genre ->
            val weight = baseWeight + if (index < remainder) 1L else 0L
            totals[genre] = (totals[genre] ?: 0L) + weight
        }
    }

    return totals.maxByOrNull { it.value }
        ?.key
        ?.replaceFirstChar { it.uppercase() }
        ?.let {
            when (it) {
                "Hiphop" -> "Hip-hop"
                "R&b" -> "R&B"
                else -> it
            }
        }
}
private fun formatTime(ms: Long): String {
    val seconds = (ms.coerceAtLeast(0L) / 1000).toInt()
    return "%d:%02d".format(seconds / 60, seconds % 60)
}


@Composable
private fun MoreScreen(
    repository: MusicRepository,
    onManageFolders: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var backupStatus by remember { mutableStateOf("") }
    var isBusy by remember { mutableStateOf(false) }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            scope.launch {
                isBusy = true
                backupStatus = "Preparazione del backup…"

                try {
                    val result = withContext(Dispatchers.IO) {
                        val events = repository.getAllPlayEventsOnce()
                        val json = PlayHistoryBackup.export(events)

                        val output = context.contentResolver.openOutputStream(uri)
                            ?: error("Impossibile creare il file.")

                        output.bufferedWriter(Charsets.UTF_8).use {
                            it.write(json)
                        }

                        events.size
                    }

                    backupStatus = "Backup completato: $result ascolti salvati."
                } catch (error: Exception) {
                    backupStatus = "Errore nel backup: ${error.localizedMessage ?: "errore sconosciuto"}"
                } finally {
                    isBusy = false
                }
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                isBusy = true
                backupStatus = "Ripristino della cronologia…"

                try {
                    val result = withContext(Dispatchers.IO) {
                        val json = context.contentResolver.openInputStream(uri)
                            ?.bufferedReader(Charsets.UTF_8)
                            ?.use { it.readText() }
                            ?: error("Impossibile leggere il file.")

                        val importedEvents = PlayHistoryBackup.import(json)
                        var inserted = 0

                        importedEvents.forEach { event ->
                            val alreadyExists = repository.playEventExists(
                                title = event.title,
                                artist = event.artist,
                                album = event.album,
                                startedAt = event.startedAt
                            )

                            if (!alreadyExists) {
                                repository.insertPlayEvents(listOf(event))
                                inserted++
                            }
                        }

                        inserted
                    }

                    backupStatus = "Ripristino completato: $result nuovi ascolti importati."
                } catch (error: Exception) {
                    backupStatus = "Errore nel ripristino: ${error.localizedMessage ?: "file non valido"}"
                } finally {
                    isBusy = false
                }
            }
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        Text("Altro", style = MaterialTheme.typography.headlineLarge)

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp)
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onManageFolders)
                    .padding(20.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    Icons.Default.Folder,
                    contentDescription = null,
                    modifier = Modifier.size(32.dp)
                )
                Spacer(Modifier.width(16.dp))
                Column {
                    Text("Cartelle musicali", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Scegli le cartelle da scansionare",
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp)
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("Backup e ripristino", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Salva la cronologia degli ascolti in un file oppure recuperala da un backup precedente.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Button(
                    onClick = { exportLauncher.launch("MyMusic-backup.json") },
                    enabled = !isBusy,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Crea backup")
                }

                OutlinedButton(
                    onClick = {
                        importLauncher.launch(
                            arrayOf("application/json", "text/*", "application/octet-stream")
                        )
                    },
                    enabled = !isBusy,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Ripristina backup")
                }

                if (isBusy) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }

                if (backupStatus.isNotBlank()) {
                    Text(
                        backupStatus,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }
    }
}
