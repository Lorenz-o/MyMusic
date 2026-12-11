
package com.mymusic.media

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.mymusic.data.MusicDatabase
import com.mymusic.data.MusicRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class ArtworkExtractionWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork() = withContext(Dispatchers.IO) {
        val repository = MusicRepository(
            MusicDatabase.getInstance(applicationContext).musicDao()
        )

        try {
            val tracks = repository.getAllTracksOnce()
            var extracted = 0
            var withoutArtwork = 0

            Log.i(TAG, "Brani da controllare: ${tracks.size}")

            for (track in tracks) {
                if (isStopped) {
                    return@withContext Result.success()
                }

                val cachedArtwork = ArtworkStore.artworkUri(
                    applicationContext,
                    track.album,
                    track.artist,
                    track.id
                )

                if (cachedArtwork != null) continue

                val retriever = MediaMetadataRetriever()

                try {
                    retriever.setDataSource(
                        applicationContext,
                        Uri.parse(track.uri)
                    )

                    val imageBytes = retriever.embeddedPicture

                    if (imageBytes != null && imageBytes.isNotEmpty()) {
                        val saved = ArtworkStore.saveArtwork(
                            applicationContext,
                            track.album,
                            track.artist,
                            track.id,
                            imageBytes
                        )

                        if (saved != null) {
                            extracted++
                            Log.i(TAG, "Copertina recuperata: ${track.title}")
                        } else {
                            withoutArtwork++
                        }
                    } else {
                        withoutArtwork++
                    }

                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    withoutArtwork++
                    Log.w(TAG, "Copertina non leggibile: ${track.title}", error)
                } finally {
                    runCatching { retriever.release() }
                }
            }

            Log.i(
                TAG,
                "Estrazione completata. Recuperate: $extracted. Senza copertina incorporata: $withoutArtwork."
            )

            Result.success()

        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.e(TAG, "Errore durante il recupero delle copertine.", error)
            Result.retry()
        }
    }

    companion object {
        private const val TAG = "ArtworkExtractionWorker"
    }
}
