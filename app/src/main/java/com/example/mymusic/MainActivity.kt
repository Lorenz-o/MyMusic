package com.mymusic

import android.Manifest
import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.app.PictureInPictureParams
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Rational
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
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
import com.mymusic.data.Track
import com.mymusic.media.LocalMusicScanner
import com.mymusic.player.MusicPlayerService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
 private lateinit var scanner: LocalMusicScanner
 private lateinit var repository: MusicRepository
 private var mediaController by mutableStateOf<MediaController?>(null)
 private var controllerFuture: ListenableFuture<MediaController>? = null
 private var statusText by mutableStateOf("")
 private var currentTitle by mutableStateOf("Nessun brano in riproduzione")
 private var currentArtist by mutableStateOf("")
 private var currentAlbum by mutableStateOf("")
 private var isPlaying by mutableStateOf(false)
 private var showPlayerScreen by mutableStateOf(false)
 private var currentPosition by mutableLongStateOf(0L)
 private var duration by mutableLongStateOf(0L)
 private var shuffleEnabled by mutableStateOf(false)
 private var repeatMode by mutableIntStateOf(Player.REPEAT_MODE_OFF)

 private val audioPermission: String
  get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
   Manifest.permission.READ_MEDIA_AUDIO
  else Manifest.permission.READ_EXTERNAL_STORAGE

 private val permissionLauncher =
  registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
   if (granted) scanMusic()
   else statusText = "Permesso negato: non posso leggere la musica locale."
  }

 override fun onCreate(savedInstanceState: Bundle?) {
  super.onCreate(savedInstanceState)
  repository = MusicRepository(MusicDatabase.getInstance(applicationContext).musicDao())
  scanner = LocalMusicScanner(applicationContext, repository)

  setContent {
   val tracks by repository.getAllTracks().collectAsState(initial = emptyList())
   val folders by repository.getFolders().collectAsState(initial = emptyList())
   var selectedFolderPath by remember { mutableStateOf<String?>(null) }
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
    BackHandler(showPlayerScreen || selectedFolderPath != null) {
     if (showPlayerScreen) showPlayerScreen = false else selectedFolderPath = null
    }
    LaunchedEffect(mediaController) {
     while (true) { updatePlayerState(); delay(300) }
    }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
     AnimatedContent(
      targetState = showPlayerScreen,
      transitionSpec = {
       if (targetState) {
        (slideInVertically { it } + fadeIn()).togetherWith(
         slideOutVertically { -it / 6 } + fadeOut()
        )
       } else {
        (slideInVertically { -it / 6 } + fadeIn()).togetherWith(
         slideOutVertically { it } + fadeOut()
        )
       }
      },
      label = "player-screen-transition"
     ) { playerVisible ->
      if (playerVisible) {
       PlayerScreen(
        currentTitle, currentArtist, currentAlbum, mediaController?.currentMediaItem?.mediaMetadata?.artworkUri, isPlaying, currentPosition, duration,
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
        }
       )
      } else {
       LibraryScreen(
        tracks, folders, selectedFolderPath, folderTracks,
        statusText == "Scansione in corso…",
        currentTitle, currentArtist, isPlaying, mediaController != null,
        onScan = { requestPermissionAndScan() },
        onFolderClick = { selectedFolderPath = it },
        onBackToFolders = { selectedFolderPath = null },
        onTrackClick = {
         playTrack(if (selectedFolderPath != null) folderTracks else tracks, it)
         showPlayerScreen = true
        },
        onMiniPlayerClick = { showPlayerScreen = true },
        onPlayPause = { togglePlayback() },
       )
      }
     }
    }
   }
  }
 }

 override fun onUserLeaveHint() {
  super.onUserLeaveHint()
  if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && isPlaying) {
   try {
    enterPictureInPictureMode(
     PictureInPictureParams.Builder()
      .setAspectRatio(Rational(16, 9))
      .build()
    )
   } catch (_: IllegalStateException) {
    // Il dispositivo può non consentire PiP in questo stato.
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

 private fun playTrack(tracks: List<Track>, selected: Track) {
  val c = mediaController ?: run {
   statusText = "Connessione al player in corso. Riprova tra un momento."
   return
  }
  val items = tracks.map { t ->
   MediaItem.Builder().setMediaId(t.id.toString()).setUri(t.uri)
    .setMediaMetadata(MediaMetadata.Builder().setTitle(t.title)
     .setArtist(t.artist).setAlbumTitle(t.album)
     .setArtworkUri(t.albumId?.takeIf { it > 0L }?.let { Uri.parse("content://media/external/audio/albumart/$it") })
     .build()).build()
  }
  c.setMediaItems(items, tracks.indexOfFirst { it.id == selected.id }.coerceAtLeast(0), 0L)
  c.prepare(); c.play(); updatePlayerState()
 }

 private fun togglePlayback() {
  val c = mediaController ?: return
  if (c.isPlaying) c.pause() else c.play()
  updatePlayerState()
 }

 private fun requestPermissionAndScan() {
  if (ContextCompat.checkSelfPermission(this, audioPermission) == PackageManager.PERMISSION_GRANTED)
   scanMusic()
  else permissionLauncher.launch(audioPermission)
 }

 private fun scanMusic() {
  lifecycleScope.launch {
   statusText = "Scansione in corso…"
   try { scanner.scan(); statusText = "" }
   catch (e: Exception) {
    statusText = "Errore durante la scansione: ${e.localizedMessage ?: "errore sconosciuto"}"
   }
  }
 }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LibraryScreen(
 tracks: List<Track>, folders: List<String>, selectedFolderPath: String?,
 folderTracks: List<Track>, isScanning: Boolean, currentTitle: String,
 currentArtist: String, isPlaying: Boolean, hasController: Boolean,
 onScan: () -> Unit, onFolderClick: (String) -> Unit, onBackToFolders: () -> Unit,
 onTrackClick: (Track) -> Unit, onMiniPlayerClick: () -> Unit,
 onPlayPause: () -> Unit
) {
 var searchOpen by rememberSaveable { mutableStateOf(false) }
 var searchText by rememberSaveable { mutableStateOf("") }
 val visibleFolders = folders.distinct()
 val visibleTracks = (if (selectedFolderPath == null) tracks else folderTracks).filter {
  it.title.contains(searchText, true) || it.artist.contains(searchText, true)
 }

 val screenWidth = LocalConfiguration.current.screenWidthDp
 val horizontalPadding = if (screenWidth >= 700) 40.dp else 20.dp
 Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(horizontal = horizontalPadding)) {
  Row(
   Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 18.dp),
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
   Row(verticalAlignment = Alignment.CenterVertically) {
    IconButton(onClick = onBackToFolders) { Icon(Icons.Default.ArrowBack, "Tutte le cartelle") }
    Text(selectedFolderPath?.trimEnd('/')?.substringAfterLast('/')?.ifBlank { "Musica" } ?: "Risultati ricerca",
     style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
  if (hasController) MiniPlayer(currentTitle, currentArtist, isPlaying, onMiniPlayerClick, onPlayPause)
  Spacer(Modifier.height(12.dp))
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
 onShuffle: () -> Unit, onRepeat: () -> Unit
) {
 var downDrag by remember { mutableFloatStateOf(0f) }
 BoxWithConstraints(Modifier.fillMaxSize().pointerInput(Unit) {
  detectVerticalDragGestures(
   onVerticalDrag = { _, dy -> if (dy > 0f) downDrag += dy else downDrag = (downDrag + dy).coerceAtLeast(0f) },
   onDragEnd = { if (downDrag > 100f) onBack(); downDrag = 0f },
   onDragCancel = { downDrag = 0f }
  )
 }) {
  val compact = maxHeight < 720.dp
  val side = if (maxWidth > 700.dp) 96.dp else 24.dp
  val artSize = (maxHeight * if (compact) .34f else .43f)
   .coerceAtMost(maxWidth - side * 2).coerceAtLeast(120.dp)
  Column(Modifier.fillMaxSize().padding(horizontal = side, vertical = if (compact) 10.dp else 24.dp),
   verticalArrangement = Arrangement.SpaceEvenly,
   horizontalAlignment = Alignment.CenterHorizontally) {
   Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    Spacer(Modifier.width(48.dp))
    Spacer(Modifier.weight(1f))
    Text("IN RIPRODUZIONE", style = MaterialTheme.typography.labelMedium)
    Spacer(Modifier.weight(1f)); Spacer(Modifier.width(48.dp))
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
  Image(bitmap!!.asImageBitmap(), contentDescription = "Copertina album", modifier = modifier,
   contentScale = ContentScale.Crop)
 } else {
  Box(modifier, contentAlignment = Alignment.Center) {
   Text("♫", style = MaterialTheme.typography.displayLarge)
  }
 }
}

@Composable
private fun TrackRow(track: Track, onClick: () -> Unit) {
 Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 10.dp),
  verticalAlignment = Alignment.CenterVertically) {
  Surface(Modifier.size(48.dp), shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surface) {
   Box(contentAlignment = Alignment.Center) { Text("♫", style = MaterialTheme.typography.titleLarge) }
  }
  Spacer(Modifier.width(12.dp))
  Column(Modifier.weight(1f)) {
   Text(track.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
   Text("${track.artist} · ${track.album}", maxLines = 1, overflow = TextOverflow.Ellipsis,
    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
  }
 }
}

@Composable
private fun MiniPlayer(title: String, artist: String, isPlaying: Boolean, onClick: () -> Unit, onPlayPause: () -> Unit) {
 Surface(Modifier.fillMaxWidth().clickable(onClick = onClick), shape = RoundedCornerShape(14.dp),
  color = MaterialTheme.colorScheme.surface) {
  Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
   Surface(Modifier.size(44.dp), shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.background) {
    Box(contentAlignment = Alignment.Center) { Text("♫") }
   }
   Spacer(Modifier.width(12.dp))
   Column(Modifier.weight(1f)) {
    Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
    Text(artist, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall,
     color = MaterialTheme.colorScheme.onSurfaceVariant)
   }
   IconButton(onClick = onPlayPause) {
    Icon(if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, if (isPlaying) "Pausa" else "Riproduci")
   }
  }
 }
}

private fun formatTime(ms: Long): String {
 val seconds = (ms.coerceAtLeast(0L) / 1000).toInt()
 return "%d:%02d".format(seconds / 60, seconds % 60)
}
