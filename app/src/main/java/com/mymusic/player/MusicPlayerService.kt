package com.mymusic.player

import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.mymusic.MainActivity

class MusicPlayerService : MediaSessionService() {

 private var mediaSession: MediaSession? = null
 private var player: ExoPlayer? = null

 private val playbackPrefs by lazy {
  getSharedPreferences("mymusic_last_playback", MODE_PRIVATE)
 }

 private val handler = Handler(Looper.getMainLooper())

 private val saveRunnable = object : Runnable {
  override fun run() {
   player?.let { savePlaybackState(it) }
   handler.postDelayed(this, SAVE_INTERVAL_MS)
  }
 }

 override fun onCreate() {
  super.onCreate()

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
    savePlaybackState(exoPlayer)
   }

   override fun onIsPlayingChanged(isPlaying: Boolean) {
    savePlaybackState(exoPlayer)
   }
  })

  // Recupera l'ultimo brano, senza avviarlo automaticamente.
  restoreLastTrack(exoPlayer)

  // Permette di aprire direttamente MyMusic dalla scheda multimediale.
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

  handler.postDelayed(saveRunnable, SAVE_INTERVAL_MS)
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
   .putLong(KEY_POSITION, activePlayer.currentPosition.coerceAtLeast(0L))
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
  handler.removeCallbacks(saveRunnable)

  player?.let { savePlaybackState(it) }

  mediaSession?.release()
  mediaSession = null

  player?.release()
  player = null

  super.onDestroy()
 }

 companion object {
  private const val SAVE_INTERVAL_MS = 5_000L

  private const val KEY_MEDIA_ID = "media_id"
  private const val KEY_URI = "uri"
  private const val KEY_TITLE = "title"
  private const val KEY_ARTIST = "artist"
  private const val KEY_ALBUM = "album"
  private const val KEY_ARTWORK = "artwork"
  private const val KEY_POSITION = "position"
 }
}