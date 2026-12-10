package com.mymusic.player

import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.DefaultMediaNotificationProvider
import com.mymusic.R

class MusicPlayerService : MediaSessionService() {
 private var mediaSession: MediaSession? = null

    @OptIn(UnstableApi::class)
    override fun onCreate() {
  super.onCreate()
  val notificationProvider = DefaultMediaNotificationProvider(this)
  notificationProvider.setSmallIcon(R.drawable.ic_launcher_monochrome)
  setMediaNotificationProvider(notificationProvider)
  val player = ExoPlayer.Builder(this)
   .setAudioAttributes(
    AudioAttributes.Builder()
     .setUsage(C.USAGE_MEDIA)
     .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
     .build(),
    true
   )
   .setHandleAudioBecomingNoisy(true)
   .build()
  mediaSession = MediaSession.Builder(this, player).build()
 }

 override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

 override fun onDestroy() {
  mediaSession?.let { session ->
   session.player.release()
   session.release()
  }
  mediaSession = null
  super.onDestroy()
 }
}
