
package com.mymusic.player

import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.mymusic.MainActivity
import com.mymusic.data.MusicDatabase
import com.mymusic.data.MusicRepository
import com.mymusic.data.PlayEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class MusicPlayerService : MediaSessionService() {

 private var mediaSession: MediaSession? = null
 private var player: ExoPlayer? = null

 private lateinit var repository: MusicRepository
 private val persistenceScope =
  CoroutineScope(SupervisorJob() + Dispatchers.IO)

 private val playbackPrefs by lazy {
  getSharedPreferences("mymusic_last_playback", MODE_PRIVATE)
 }

 private val handler = Handler(Looper.getMainLooper())

 private var activeMediaId: String? = null
 private var activeStartedAt = 0L
 private var activeMsPlayed = 0L
 private var lastPlaybackTick = 0L
 private var lastPlaybackPosition = 0L

 private val progressRunnable = object : Runnable {
  override fun run() {
   player?.let {
    recordPlaybackProgress(it)
    savePlaybackState(it)
   }
   handler.postDelayed(this, PROGRESS_INTERVAL_MS)
  }
 }

 override fun onCreate() {
  super.onCreate()

  repository = MusicRepository(
   MusicDatabase.getInstance(applicationContext).musicDao()
  )

  val exoPlayer = ExoPlayer.Builder(this)
   .setAudioAttributes(
    AudioAttributes.Builder()
     .setUsage(C.USAGE_MEDIA)
     .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
     .build(),
    true
   )
   .setHandleAudioBecomingNoisy(true)
   .build()

  player = exoPlayer

  exoPlayer.addListener(object : Player.Listener {

   override fun onMediaItemTransition(
    mediaItem: MediaItem?,
    reason: Int
   ) {
    recordPlaybackProgress(exoPlayer)
    savePlaybackState(exoPlayer)
   }

   override fun onIsPlayingChanged(isPlaying: Boolean) {
    recordPlaybackProgress(exoPlayer)
    savePlaybackState(exoPlayer)
   }

   override fun onPlaybackStateChanged(playbackState: Int) {
    if (playbackState == Player.STATE_ENDED) {
     recordPlaybackProgress(exoPlayer)
    }
   }
  })

  restoreLastTrack(exoPlayer)

  val openAppIntent = Intent(this, MainActivity::class.java).apply {
   flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or
           Intent.FLAG_ACTIVITY_SINGLE_TOP
  }

  val sessionActivity = PendingIntent.getActivity(
   this,
   0,
   openAppIntent,
   PendingIntent.FLAG_UPDATE_CURRENT or
           PendingIntent.FLAG_IMMUTABLE
  )

  mediaSession = MediaSession.Builder(this, exoPlayer)
   .setSessionActivity(sessionActivity)
   .build()

  handler.postDelayed(progressRunnable, PROGRESS_INTERVAL_MS)
 }

 private fun recordPlaybackProgress(activePlayer: Player) {
  val mediaId = activePlayer.currentMediaItem?.mediaId
  val now = SystemClock.elapsedRealtime()
  val position = activePlayer.currentPosition.coerceAtLeast(0L)

  // Accumula l'ultimo intervallo della traccia precedente.
  if (activeMediaId != null &&
   activeMediaId == mediaId &&
   lastPlaybackTick > 0L
  ) {
   val elapsed = (now - lastPlaybackTick).coerceAtLeast(0L)
   val delta = (position - lastPlaybackPosition).coerceAtLeast(0L)

   activeMsPlayed += delta.coerceAtMost(elapsed + 250L)
  }

  // Chiude la sessione se il brano è cambiato o la riproduzione è ferma.
  if (activeMediaId != null &&
   (activeMediaId != mediaId || !activePlayer.isPlaying)
  ) {
   finishPlayEvent()
  }

  // Avvia o aggiorna la sessione del brano corrente.
  if (activePlayer.isPlaying && !mediaId.isNullOrBlank()) {
   if (activeMediaId == null) {
    activeMediaId = mediaId
    activeStartedAt = System.currentTimeMillis()
    activeMsPlayed = 0L
   }

   if (activeMediaId == mediaId) {
    lastPlaybackTick = now
    lastPlaybackPosition = position
   }
  }
 }

 private fun finishPlayEvent() {
  val id = activeMediaId?.toLongOrNull()
  val startedAt = activeStartedAt
  val listened = activeMsPlayed

  activeMediaId = null
  activeStartedAt = 0L
  activeMsPlayed = 0L
  lastPlaybackTick = 0L
  lastPlaybackPosition = 0L

  if (id == null || listened <= 0L) return

  persistenceScope.launch {
   val track = runCatching {
    repository.getTrack(id)
   }.getOrNull() ?: return@launch

   val completed = track.durationMs > 0L &&
           listened >= track.durationMs * 0.9

   repository.savePlayEvent(
    PlayEvent(
     trackId = track.id,
     title = track.title,
     artist = track.artist,
     album = track.album,
     genre = track.genre,
     folderPath = track.folderPath,
     startedAt = startedAt,
     msPlayed = listened,
     counted = listened >= 30_000L,
     completed = completed
    )
   )
  }
 }

 private fun savePlaybackState(activePlayer: Player) {
  val item = activePlayer.currentMediaItem ?: return
  val uri = item.localConfiguration?.uri?.toString() ?: return
  val metadata = item.mediaMetadata

  playbackPrefs.edit()
   .putString(KEY_MEDIA_ID, item.mediaId)
   .putString(KEY_URI, uri)
   .putString(KEY_TITLE, metadata.title?.toString().orEmpty())
   .putString(KEY_ARTIST, metadata.artist?.toString().orEmpty())
   .putString(KEY_ALBUM, metadata.albumTitle?.toString().orEmpty())
   .putString(KEY_ARTWORK, metadata.artworkUri?.toString())
   .putLong(
    KEY_POSITION,
    activePlayer.currentPosition.coerceAtLeast(0L)
   )
   .apply()
 }

 private fun restoreLastTrack(activePlayer: ExoPlayer) {
  val uri = playbackPrefs.getString(KEY_URI, null) ?: return

  val metadataBuilder = MediaMetadata.Builder()
   .setTitle(
    playbackPrefs.getString(KEY_TITLE, "Brano precedente")
     ?: "Brano precedente"
   )
   .setArtist(playbackPrefs.getString(KEY_ARTIST, "") ?: "")
   .setAlbumTitle(playbackPrefs.getString(KEY_ALBUM, "") ?: "")

  playbackPrefs.getString(KEY_ARTWORK, null)
   ?.let { metadataBuilder.setArtworkUri(Uri.parse(it)) }

  val item = MediaItem.Builder()
   .setMediaId(playbackPrefs.getString(KEY_MEDIA_ID, uri) ?: uri)
   .setUri(Uri.parse(uri))
   .setMediaMetadata(metadataBuilder.build())
   .build()

  val position = playbackPrefs
   .getLong(KEY_POSITION, 0L)
   .coerceAtLeast(0L)

  activePlayer.setMediaItem(item, position)
  activePlayer.prepare()
  activePlayer.playWhenReady = false
 }

 override fun onGetSession(
  controllerInfo: MediaSession.ControllerInfo
 ): MediaSession? = mediaSession

 override fun onDestroy() {
  handler.removeCallbacks(progressRunnable)

  player?.let {
   recordPlaybackProgress(it)
   savePlaybackState(it)
  }

  // La sessione viene salvata anche se il servizio viene arrestato.
  finishPlayEvent()

  mediaSession?.release()
  mediaSession = null

  player?.release()
  player = null

  super.onDestroy()
 }

 companion object {
  private const val PROGRESS_INTERVAL_MS = 300L

  private const val KEY_MEDIA_ID = "media_id"
  private const val KEY_URI = "uri"
  private const val KEY_TITLE = "title"
  private const val KEY_ARTIST = "artist"
  private const val KEY_ALBUM = "album"
  private const val KEY_ARTWORK = "artwork"
  private const val KEY_POSITION = "position"
 }
}
