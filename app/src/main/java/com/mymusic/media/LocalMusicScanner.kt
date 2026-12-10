package com.mymusic.media

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import android.util.Log
import com.mymusic.ai.GenreClassifier
import com.mymusic.data.MusicRepository
import com.mymusic.data.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield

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
                // MediaStore metadata wins; otherwise keep any genre already stored in Room.
                val metadataGenre = genreByAudioId[audioId]
                val savedGenre = existingById[audioId]?.genre

                tracks += Track(
                    id = audioId,
                    title = cursor.getString(titleColumn) ?: "Sconosciuto",
                    artist = cursor.getString(artistColumn) ?: "Artista sconosciuto",
                    album = cursor.getString(albumColumn) ?: "Album sconosciuto",
                    genre = metadataGenre?.takeIf { it.isNotBlank() }
                        ?: savedGenre?.takeIf { it.isNotBlank() },
                    durationMs = cursor.getLong(durationColumn),
                    uri = ContentUris.withAppendedId(collection, audioId).toString(),
                    folderPath = cursor.getString(pathColumn) ?: "",
                    dateModified = cursor.getLong(modifiedColumn),
                    albumId = cursor.getLong(albumIdColumn).takeIf { it > 0L }
                )
            }
        }

        // Persist the library first: a broken/unsupported audio file must not block scanning.
        repository.saveTracks(tracks)

        // Keep historical play events in sync with the current genre metadata.
        // This must happen before every early return below, not only after AI classification.
        repository.refreshPlayEventGenresFromTracks()

        // Avoid retrying the same failed/unsupported file on every pull-to-refresh.
        // A changed MediaStore DATE_MODIFIED value makes the track eligible again.
        val attempts = context.getSharedPreferences(GENRE_PREFS, Context.MODE_PRIVATE)
        val tracksWithoutGenre = tracks.asSequence()
            .filter { it.genre.isNullOrBlank() }
            .filter { track ->
                attempts.getLong(attemptKey(track.id), Long.MIN_VALUE) != track.dateModified
            }
            .toList()

        val remainingUnclassified = tracks.count { it.genre.isNullOrBlank() }
        if (tracksWithoutGenre.isEmpty()) {
            onProgress(
                if (remainingUnclassified == 0) {
                    "Scansione completata"
                } else {
                    "Scansione completata: nessun altro brano da analizzare in questo aggiornamento"
                }
            )
            return@withContext
        }

        val classifier = try {
            GenreClassifier(context.applicationContext).also {
                check(it.smokeTest()) { "Test iniziale del modello ExecuTorch non superato" }
            }
        } catch (error: Exception) {
            Log.e(TAG, "Impossibile inizializzare il classificatore dei generi", error)
            onProgress(
                "Libreria salvata; riconoscimento AI non disponibile: " +
                        (error.message ?: "errore modello")
            )
            // Do not mark tracks as attempted: a later scan can retry after the model issue is fixed.
            return@withContext
        }

        var classified = 0
        var failed = 0

        tracksWithoutGenre.forEachIndexed { index, track ->
            onProgress("Analisi generi ${index + 1}/${tracksWithoutGenre.size}: ${track.title}")

            try {
                val genre = classifier.classify(Uri.parse(track.uri)).trim()

                if (genre.isNotBlank()) {
                    val updated = repository.updateGenreIfEmpty(track.id, genre)
                    if (updated > 0) {
                        classified++
                    }

                    // Record only successful, non-empty classifications. Failed attempts remain
                    // eligible on the next scan instead of being permanently skipped.
                    attempts.edit()
                        .putLong(attemptKey(track.id), track.dateModified)
                        .apply()
                } else {
                    failed++
                    Log.w(TAG, "Il classificatore non ha restituito un genere per ${track.title} (${track.id})")
                }
            } catch (error: Exception) {
                failed++
                Log.w(
                    TAG,
                    "Analisi genere fallita per ${track.title} (${track.id})",
                    error
                )
            }

            yield()
        }

        // Update events again so newly classified tracks immediately affect Wrapped statistics.
        repository.refreshPlayEventGenresFromTracks()

        val leftAfterBatch = (remainingUnclassified - classified).coerceAtLeast(0)
        onProgress(
            "Generi AI: $classified assegnati${if (failed > 0) ", $failed non analizzati" else ""}. " +
                    if (leftAfterBatch > 0) {
                        "Altri $leftAfterBatch brani verranno elaborati nei prossimi aggiornamenti."
                    } else {
                        "Analisi completata."
                    }
        )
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

    private fun attemptKey(trackId: Long) = "attempted_track_$trackId"

    companion object {
        private const val TAG = "LocalMusicScanner"

        // v3 invalidates the old cache, which also recorded failed AI classifications.
        private const val GENRE_PREFS = "genre_ai_scan_attempts_v3"
    }
}
