package com.mymusic.media

import android.content.ContentUris
import android.content.Context
import android.provider.MediaStore
import com.mymusic.data.*

class LocalMusicScanner(
 private val context: Context,
 private val repository: MusicRepository
) {
 suspend fun scan() {
  val collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI

  val projection = arrayOf(
   MediaStore.Audio.Media._ID,
   MediaStore.Audio.Media.TITLE,
   MediaStore.Audio.Media.ARTIST,
   MediaStore.Audio.Media.ALBUM,
   MediaStore.Audio.Media.DURATION,
   MediaStore.Audio.Media.RELATIVE_PATH,
   MediaStore.Audio.Media.DATE_MODIFIED,
   MediaStore.Audio.Media.ALBUM_ID
  )

  val tracks = mutableListOf<Track>()

  context.contentResolver.query(
   collection,
   projection,
   "${MediaStore.Audio.Media.IS_MUSIC} != 0",
   null,
   "${MediaStore.Audio.Media.TITLE} ASC"
  )?.use { c ->
   val id = c.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
   val title = c.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
   val artist = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
   val album = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
   val duration = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
   val path = c.getColumnIndexOrThrow(MediaStore.Audio.Media.RELATIVE_PATH)
   val modified = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_MODIFIED)
   val albumId = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID)

   while (c.moveToNext()) {
    val key = c.getLong(id)

    tracks += Track(
     key,
     c.getString(title) ?: "Sconosciuto",
     c.getString(artist) ?: "Artista sconosciuto",
     c.getString(album) ?: "Album sconosciuto",
     null,
     c.getLong(duration),
     ContentUris.withAppendedId(collection, key).toString(),
     c.getString(path) ?: "",
     c.getLong(modified),
     c.getLong(albumId)
    )
   }
  }

  repository.saveTracks(tracks)
 }
}