package com.mymusic.media

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import com.mymusic.data.MusicRepository
import com.mymusic.data.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class LocalMusicScanner(
    private val context: Context,
    private val repository: MusicRepository
) {
    suspend fun scan(onProgress: suspend (String) -> Unit = {}) = withContext(Dispatchers.IO) {
        val existingById = repository.getAllTracksOnce().associateBy { it.id }
        val collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val genreByAudioId = loadGenresByAudioId()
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
        )?.use { cursor ->
            val idColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
            val titleColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
            val artistColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
            val albumColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
            val durationColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
            val pathColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.RELATIVE_PATH)
            val modifiedColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_MODIFIED)
            val albumIdColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID)

            while (cursor.moveToNext()) {
                val audioId = cursor.getLong(idColumn)
                // Prefer the genre exposed by MediaStore; otherwise preserve the saved value.
                val metadataGenre = genreByAudioId[audioId]
                val savedGenre = existingById[audioId]?.genre
                tracks += Track(
                    id = audioId,
                    title = cursor.getString(titleColumn) ?: "Sconosciuto",
                    artist = cursor.getString(artistColumn) ?: "Artista sconosciuto",
                    album = cursor.getString(albumColumn) ?: "Album sconosciuto",
                    genre = metadataGenre ?: savedGenre,
                    durationMs = cursor.getLong(durationColumn),
                    uri = ContentUris.withAppendedId(collection, audioId).toString(),
                    folderPath = cursor.getString(pathColumn) ?: "",
                    dateModified = cursor.getLong(modifiedColumn),
                    albumId = cursor.getLong(albumIdColumn).takeIf { it > 0L }
                )
            }
        }

        repository.saveTracks(tracks)

    }

    private fun loadGenresByAudioId(): Map<Long, String> {
        val resolver = context.contentResolver
        val genresUri = MediaStore.Audio.Genres.getContentUri("external")
        val genreProjection = arrayOf(
            MediaStore.Audio.Genres._ID,
            MediaStore.Audio.Genres.NAME
        )
        val result = mutableMapOf<Long, MutableSet<String>>()

        resolver.query(genresUri, genreProjection, null, null, null)?.use { genreCursor ->
            val genreIdColumn = genreCursor.getColumnIndexOrThrow(MediaStore.Audio.Genres._ID)
            val genreNameColumn = genreCursor.getColumnIndexOrThrow(MediaStore.Audio.Genres.NAME)
            while (genreCursor.moveToNext()) {
                val genreId = genreCursor.getLong(genreIdColumn)
                val genreName = genreCursor.getString(genreNameColumn)
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }
                    ?: continue
                val membersUri = MediaStore.Audio.Genres.Members.getContentUri("external", genreId)
                val memberProjection = arrayOf(MediaStore.Audio.Genres.Members.AUDIO_ID)
                resolver.query(membersUri, memberProjection, null, null, null)?.use { memberCursor ->
                    val audioIdColumn = memberCursor.getColumnIndexOrThrow(
                        MediaStore.Audio.Genres.Members.AUDIO_ID
                    )
                    while (memberCursor.moveToNext()) {
                        val audioId = memberCursor.getLong(audioIdColumn)
                        result.getOrPut(audioId) { mutableSetOf() }.add(genreName)
                    }
                }
            }
        }
        return result.mapValues { (_, names) -> names.sorted().joinToString(", ") }
    }
}
