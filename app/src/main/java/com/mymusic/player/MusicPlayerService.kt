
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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import kotlinx.coroutines.withContext
import com.mymusic.media.ArtworkStore
import android.util.Log
class MusicPlayerService : MediaSessionService() {

 private var mediaSession: MediaSession? = null
 private var player: ExoPlayer? = null

 private lateinit var repository: MusicRepository
 private val persistenceScope =
  CoroutineScope(SupervisorJob() + Dispatchers.IO)
 private val persistenceMutex = Mutex()

 private val playbackPrefs by lazy {
  getSharedPreferences("mymusic_last_playback", MODE_PRIVATE)
 }

 private val handler = Handler(Looper.getMainLooper())

 private var activeMediaId: String? = null
 private var activeStartedAt = 0L
 private var activeMsPlayed = 0L
 private var lastPlaybackTick = 0L
 private var lastPlaybackPosition = 0L
 private var lastPersistedMs = 0L
 private var activeEventReady:
         CompletableDeferred<Pair<Long, Long>?>? = null

 private val progressRunnable = object : Runnable {
  override fun run() {
   player?.let {
    recordPlaybackProgress(it)
    savePlaybackState(it)
    saveQueueState(it)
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

   override fun onTimelineChanged(
    timeline: androidx.media3.common.Timeline,
    reason: Int
   ) {
    saveQueueState(exoPlayer)
   }

   override fun onMediaItemTransition(
    mediaItem: MediaItem?,
    reason: Int
   ) {
    recordPlaybackProgress(exoPlayer)
    savePlaybackState(exoPlayer)

    val metadata = mediaItem?.mediaMetadata

    Log.d(
     "MyMusicArtwork",
     "Brano: ${metadata?.title}, " +
             "artworkData: ${metadata?.artworkData?.size ?: 0} byte, " +
             "artworkUri: ${metadata?.artworkUri}"
    )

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

  restoreQueue(exoPlayer)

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

  Log.d(
   "MyMusicArtwork",
   "MediaSession creata. Artwork corrente: ${
    exoPlayer.currentMediaItem?.mediaMetadata?.artworkData?.size ?: 0
   } byte"
  )


  handler.postDelayed(progressRunnable, PROGRESS_INTERVAL_MS)
 }

 private fun recordPlaybackProgress(activePlayer: Player) {
  val mediaId = activePlayer.currentMediaItem?.mediaId
  val now = SystemClock.elapsedRealtime()
  val position = activePlayer.currentPosition.coerceAtLeast(0L)

  // Aggiorna il tempo della sessione già attiva.
  if (activeMediaId != null && activeMediaId == mediaId) {
   if (lastPlaybackTick > 0L) {
    val elapsed = (now - lastPlaybackTick).coerceAtLeast(0L)
    val delta = (position - lastPlaybackPosition)
     .coerceAtLeast(0L)

    // Evita di conteggiare salti in avanti dovuti al seek.
    activeMsPlayed += delta.coerceAtMost(elapsed + 50L)
   }

   lastPlaybackTick = now
   lastPlaybackPosition = position

   if (!activePlayer.isPlaying) {
    finishPlayEvent()
    return
   }

   // Aggiorna Room circa una volta al secondo.
   if (activeMsPlayed - lastPersistedMs >= DB_UPDATE_INTERVAL_MS) {
    lastPersistedMs = activeMsPlayed
    persistProgress(
     activeEventReady,
     activeMsPlayed
    )
   }
   return
  }

  // Il brano è cambiato: chiude la sessione precedente.
  if (activeMediaId != null) {
   finishPlayEvent()
  }

  // Avvia una nuova sessione solo durante la riproduzione effettiva.
  if (activePlayer.isPlaying && !mediaId.isNullOrBlank()) {
   startPlayEvent(mediaId, now, position)
  }
 }

 private fun saveQueueState(activePlayer: Player) {
  if (activePlayer.mediaItemCount == 0) return

  val ids = JSONArray()
  for (index in 0 until activePlayer.mediaItemCount) {
   ids.put(activePlayer.getMediaItemAt(index).mediaId)
  }

  playbackPrefs.edit()
   .putString(KEY_QUEUE, ids.toString())
   .putString(
    KEY_CURRENT_MEDIA_ID,
    activePlayer.currentMediaItem?.mediaId
   )
   .putInt(KEY_CURRENT_INDEX, activePlayer.currentMediaItemIndex)
   .putLong(KEY_POSITION, activePlayer.currentPosition.coerceAtLeast(0L))
   .apply()
 }

 private fun restoreQueue(activePlayer: ExoPlayer) {
  val rawQueue = playbackPrefs.getString(KEY_QUEUE, null)

  if (rawQueue.isNullOrBlank()) {
   restoreLastTrack(activePlayer)
   return
  }

  persistenceScope.launch {
   val restoredItems = runCatching {
    val idsJson = JSONArray(rawQueue)
    val tracksById = repository.getAllTracksOnce().associateBy { it.id }

    buildList {
     for (index in 0 until idsJson.length()) {
      val id = idsJson.optString(index).toLongOrNull() ?: continue
      val track = tracksById[id] ?: continue

      val artworkData = ArtworkStore.artworkBytes(
       applicationContext,
       track.album,
       track.artist,
       track.id
      )

      val artworkUri = track.albumId
       ?.takeIf { it > 0L }
       ?.let {
        Uri.parse("content://media/external/audio/albumart/$it")
       }

      val metadataBuilder = MediaMetadata.Builder()
       .setTitle(track.title)
       .setArtist(track.artist)
       .setAlbumTitle(track.album)

      if (artworkData != null) {
       metadataBuilder.setArtworkData(
        artworkData,
        MediaMetadata.PICTURE_TYPE_FRONT_COVER
       )
      }

      if (artworkUri != null) {
       metadataBuilder.setArtworkUri(artworkUri)
      }

      add(
       MediaItem.Builder()
        .setMediaId(track.id.toString())
        .setUri(track.uri)
        .setMediaMetadata(metadataBuilder.build())
        .build()
      )
     }
    }
   }.getOrDefault(emptyList())

   withContext(Dispatchers.Main) {
    if (restoredItems.isEmpty()) {
     restoreLastTrack(activePlayer)
     return@withContext
    }

    val savedCurrentId = playbackPrefs.getString(
     KEY_CURRENT_MEDIA_ID,
     null
    )
    val savedIndex = playbackPrefs.getInt(KEY_CURRENT_INDEX, 0)

    val currentIndex = restoredItems.indexOfFirst {
     it.mediaId == savedCurrentId
    }.takeIf { it >= 0 }
     ?: savedIndex.coerceIn(0, restoredItems.lastIndex)

    val position = playbackPrefs
     .getLong(KEY_POSITION, 0L)
     .coerceAtLeast(0L)

    activePlayer.setMediaItems(restoredItems, currentIndex, position)
    activePlayer.prepare()
    activePlayer.playWhenReady = false
   }
  }
 }
 private fun startPlayEvent(
  mediaId: String,
  now: Long,
  position: Long
 ) {
  val trackId = mediaId.toLongOrNull() ?: return
  val startedAt = System.currentTimeMillis()
  val ready = CompletableDeferred<Pair<Long, Long>?>()

  activeMediaId = mediaId
  activeStartedAt = startedAt
  activeMsPlayed = 0L
  lastPlaybackTick = now
  lastPlaybackPosition = position
  lastPersistedMs = 0L
  activeEventReady = ready

  persistenceScope.launch {
   val result = runCatching {
    val track = repository.getTrack(trackId)
     ?: return@runCatching null

    val eventId = repository.insertPlayEvent(
     PlayEvent(
      trackId = track.id,
      title = track.title,
      artist = track.artist,
      album = track.album,
      genre = track.genre,
      folderPath = track.folderPath,
      startedAt = startedAt,
      msPlayed = 0L,
      counted = false,
      completed = false
     )
    )

    eventId to track.durationMs
   }.getOrNull()

   ready.complete(result)
  }
 }

 private fun persistProgress(
  ready: CompletableDeferred<Pair<Long, Long>?>?,
  listenedMs: Long
 ) {
  if (ready == null) return

  persistenceScope.launch {
   persistenceMutex.withLock {
    val info = ready.await() ?: return@withLock
    val (eventId, durationMs) = info

    repository.updatePlayEventProgress(
     eventId = eventId,
     msPlayed = listenedMs,
     counted = listenedMs >= MIN_COUNTED_MS,
     completed = durationMs > 0L &&
             listenedMs >= durationMs * 0.9
    )
   }
  }
 }

 private fun finishPlayEvent() {
  val ready = activeEventReady
  val listened = activeMsPlayed

  activeMediaId = null
  activeStartedAt = 0L
  activeMsPlayed = 0L
  lastPlaybackTick = 0L
  lastPlaybackPosition = 0L
  lastPersistedMs = 0L
  activeEventReady = null

  if (ready == null || listened <= 0L) return

  // Scrive il valore finale prima di considerare conclusa la sessione.
  persistProgress(ready, listened)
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

 override fun onTaskRemoved(rootIntent: Intent?) {
  player?.let { activePlayer ->
   recordPlaybackProgress(activePlayer)
   activePlayer.pause()
   recordPlaybackProgress(activePlayer)

   savePlaybackState(activePlayer)
   saveQueueState(activePlayer)
  }

  finishPlayEvent()
  stopSelf()

  super.onTaskRemoved(rootIntent)
 }

 override fun onDestroy() {
  handler.removeCallbacks(progressRunnable)

  player?.let {
   recordPlaybackProgress(it)
   savePlaybackState(it)
   saveQueueState(it)
  }

  finishPlayEvent()

  mediaSession?.release()
  mediaSession = null

  player?.release()
  player = null

  super.onDestroy()
 }

 companion object {
  private const val PROGRESS_INTERVAL_MS = 300L
  private const val DB_UPDATE_INTERVAL_MS = 1_000L
  private const val MIN_COUNTED_MS = 30_000L

  private const val KEY_MEDIA_ID = "media_id"
  private const val KEY_URI = "uri"
  private const val KEY_TITLE = "title"
  private const val KEY_ARTIST = "artist"
  private const val KEY_ALBUM = "album"
  private const val KEY_ARTWORK = "artwork"
  private const val KEY_POSITION = "position"
  private const val KEY_QUEUE = "queue"
  private const val KEY_CURRENT_MEDIA_ID = "current_media_id"
  private const val KEY_CURRENT_INDEX = "current_index"

 }
}
