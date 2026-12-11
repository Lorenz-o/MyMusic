package com.mymusic.media

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.Log
import androidx.documentfile.provider.DocumentFile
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
        val pendingBatch = mutableListOf<Track>()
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
                val children = runCatching {
                    directory.listFiles().toList()
                }.getOrElse {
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
                    val modified = (child.lastModified() / 1000L).coerceAtLeast(0L)

                    val track = if (
                        old != null &&
                        old.uri == uri.toString() &&
                        modified > 0L &&
                        old.dateModified == modified
                    ) {
                        // File invariato: riutilizziamo i metadati già salvati.
                        old.copy(
                            folderPath = relativePath,
                            dateModified = modified
                        )
                    } else {
                        // File nuovo o modificato: leggiamo nuovamente i metadati.
                        val metadata = readMetadata(uri, child.name.orEmpty())

                        Track(
                            id = id,
                            title = metadata.title.takeIf { it.isNotBlank() }
                                ?: old?.title
                                ?: child.name?.substringBeforeLast('.')
                                ?: "Brano sconosciuto",

                            artist = metadata.artist.takeIf { it.isNotBlank() }
                                ?: old?.artist
                                ?: "Artista sconosciuto",

                            album = metadata.album.takeIf { it.isNotBlank() }
                                ?: old?.album
                                ?: "",

                            genre = metadata.genre.takeIf { it.isNotBlank() }
                                ?: old?.genre,

                            durationMs = metadata.durationMs.takeIf { it > 0L }
                                ?: old?.durationMs
                                ?: 0L,

                            uri = uri.toString(),
                            folderPath = relativePath,
                            dateModified = modified
                        )
                    }

                    if (!discovered.containsKey(id)) {
                        discovered[id] = track
                        pendingBatch.add(track)
                    }

                    if (pendingBatch.size >= 20) {
                        repository.saveTracks(pendingBatch.toList())
                        pendingBatch.clear()
                    }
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

        if (pendingBatch.isNotEmpty()) {
            repository.saveTracks(pendingBatch.toList())
            pendingBatch.clear()
        }

        repository.refreshPlayEventGenresFromTracks()

        onProgress("Scansione completata: ${discovered.size} brani trovati.")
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
                title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE).orEmpty(),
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


    companion object {
        private const val TAG = "LocalMusicScanner"
        private const val FOLDER_PREFS = "mymusic_music_folders"
        private const val FOLDER_URIS_KEY = "selected_tree_uris"
        private val AUDIO_EXTENSIONS = setOf(
            "mp3", "m4a", "aac", "flac", "wav", "ogg", "opus",
            "wma", "aiff", "alac", "3gp", "amr", "mid", "midi"
        )
    }
}
