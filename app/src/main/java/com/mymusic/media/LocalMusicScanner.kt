package com.mymusic.media

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.Log
import androidx.documentfile.provider.DocumentFile
import com.mymusic.ai.GenreClassifier
import com.mymusic.data.MusicRepository
import com.mymusic.data.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import java.nio.ByteBuffer
import java.security.MessageDigest

class LocalMusicScanner(
    private val context: Context,
    private val repository: MusicRepository
) {
    suspend fun scan(onProgress: suspend (String) -> Unit = {}) = withContext(Dispatchers.IO) {
        val prefs = context.getSharedPreferences(FOLDER_PREFS, Context.MODE_PRIVATE)
        val treeUris = prefs.getStringSet(FOLDER_URIS_KEY, emptySet()).orEmpty().toList()
        if (treeUris.isEmpty()) {
            onProgress("Nessuna cartella selezionata: aggiungi la cartella che contiene la musica.")
            return@withContext
        }

        val existingById = repository.getAllTracksOnce().associateBy { it.id }
        val discovered = linkedMapOf<Long, Track>()
        var inaccessible = 0

        treeUris.forEachIndexed { folderIndex, rawUri ->
            val treeUri = Uri.parse(rawUri)
            val root = runCatching {
                DocumentFile.fromTreeUri(context, treeUri)
            }.getOrNull()

            if (root == null || !root.canRead()) {
                inaccessible++
                return@forEachIndexed
            }

            val rootName = root.name?.takeIf { it.isNotBlank() } ?: "Musica ${folderIndex + 1}"
            val pending = ArrayDeque<Pair<DocumentFile, String>>()
            pending.add(root to rootName)

            while (pending.isNotEmpty()) {
                val (directory, relativePath) = pending.removeFirst()
                val children = runCatching { directory.listFiles().toList() }
                    .getOrElse {
                        Log.w(TAG, "Impossibile leggere $relativePath", it)
                        emptyList()
                    }

                for (child in children) {
                    if (child.isDirectory) {
                        val childName = child.name?.takeIf { it.isNotBlank() } ?: "Cartella"
                        pending.add(child to "$relativePath/$childName")
                        continue
                    }

                    if (!isAudioFile(child)) continue
                    val uri = child.uri
                    val id = stableId(uri)
                    val old = existingById[id]
                    val metadata = readMetadata(uri, child.name.orEmpty())
                    val track = Track(
                        id = id,
                        title = metadata.title.ifBlank { child.name?.substringBeforeLast('.') ?: "Brano sconosciuto" },
                        artist = metadata.artist.ifBlank { "Artista sconosciuto" },
                        album = metadata.album,
                        genre = metadata.genre.takeIf { it.isNotBlank() } ?: old?.genre,
                        durationMs = metadata.durationMs,
                        uri = uri.toString(),
                        folderPath = relativePath,
                        dateModified = (child.lastModified() / 1000L).coerceAtLeast(0L),
                    )
                    discovered[id] = track
                }
                yield()
            }
        }

        if (discovered.isEmpty()) {
            val message = if (inaccessible > 0) {
                "Non riesco ad accedere a una cartella autorizzata. Rimuovila e aggiungila di nuovo."
            } else {
                "Nessun file audio trovato nelle cartelle selezionate."
            }
            onProgress(message)
            return@withContext
        }

        val tracks = discovered.values.toList()
        repository.saveTracks(tracks)
        repository.refreshPlayEventGenresFromTracks()
        onProgress("Scansione completata: ${tracks.size} brani trovati.")

        // Il riconoscimento AI resta un passaggio successivo e non blocca la libreria.
        val attempts = context.getSharedPreferences(GENRE_PREFS, Context.MODE_PRIVATE)
        val tracksWithoutGenre = tracks.filter { track ->
            track.genre.isNullOrBlank() &&
                attempts.getLong(attemptKey(track.id), Long.MIN_VALUE) != track.dateModified
        }
        if (tracksWithoutGenre.isEmpty()) return@withContext

        val classifier = try {
            GenreClassifier(context.applicationContext).also {
                check(it.smokeTest()) { "Test iniziale del modello ExecuTorch non superato" }
            }
        } catch (error: Exception) {
            Log.e(TAG, "Riconoscimento AI non disponibile", error)
            onProgress("Libreria caricata (${tracks.size} brani); riconoscimento generi AI non disponibile.")
            return@withContext
        }

        var classified = 0
        var failed = 0
        tracksWithoutGenre.forEachIndexed { index, track ->
            onProgress("Musica caricata. Analisi generi ${index + 1}/${tracksWithoutGenre.size}: ${track.title}")
            try {
                val genre = classifier.classify(Uri.parse(track.uri)).trim()
                if (genre.isNotBlank()) {
                    if (repository.updateGenreIfEmpty(track.id, genre) > 0) classified++
                    attempts.edit().putLong(attemptKey(track.id), track.dateModified).apply()
                } else failed++
            } catch (error: Exception) {
                failed++
                Log.w(TAG, "Analisi genere fallita per ${track.title}", error)
            }
            yield()
        }
        repository.refreshPlayEventGenresFromTracks()
        onProgress("Scansione completata: ${tracks.size} brani. Generi AI assegnati: $classified${if (failed > 0) " ($failed da riprovare)" else ""}.")
    }

    private fun isAudioFile(file: DocumentFile): Boolean {
        val mime = file.type.orEmpty().lowercase()
        if (mime.startsWith("audio/")) return true
        val extension = file.name.orEmpty().substringAfterLast('.', "").lowercase()
        return extension in AUDIO_EXTENSIONS
    }

    private data class AudioMetadata(
        val title: String,
        val artist: String,
        val album: String,
        val genre: String,
        val durationMs: Long
    )

    private fun readMetadata(uri: Uri, fallbackName: String): AudioMetadata {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            AudioMetadata(
                title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE).orEmpty()
                    .ifBlank { fallbackName.substringBeforeLast('.') },
                artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST).orEmpty(),
                album = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM).orEmpty(),
                genre = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_GENRE).orEmpty(),
                durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull() ?: 0L
            )
        } catch (error: Exception) {
            Log.w(TAG, "Metadati non leggibili per $uri", error)
            AudioMetadata(
                title = fallbackName.substringBeforeLast('.'),
                artist = "",
                album = "",
                genre = "",
                durationMs = 0L
            )
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun stableId(uri: Uri): Long {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(uri.toString().toByteArray(Charsets.UTF_8))
        val value = ByteBuffer.wrap(digest, 0, 8).long and Long.MAX_VALUE
        return if (value == 0L) Long.MIN_VALUE + 1 else -value
    }

    private fun attemptKey(trackId: Long) = "attempted_track_$trackId"

    companion object {
        private const val TAG = "LocalMusicScanner"
        private const val FOLDER_PREFS = "mymusic_music_folders"
        private const val FOLDER_URIS_KEY = "selected_tree_uris"
        private const val GENRE_PREFS = "genre_ai_scan_attempts_saf_v1"
        private val AUDIO_EXTENSIONS = setOf(
            "mp3", "m4a", "aac", "flac", "wav", "ogg", "opus",
            "wma", "aiff", "alac", "3gp", "amr", "mid", "midi"
        )
    }
}
