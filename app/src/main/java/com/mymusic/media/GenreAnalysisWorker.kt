
package com.mymusic.media

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.mymusic.ai.GenreClassifier
import com.mymusic.data.MusicDatabase
import com.mymusic.data.MusicRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class GenreAnalysisWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val repository = MusicRepository(
            MusicDatabase.getInstance(applicationContext).musicDao()
        )

        val prefs = applicationContext.getSharedPreferences(
            PREFS_NAME,
            Context.MODE_PRIVATE
        )

        try {
            val classifier = GenreClassifier(applicationContext)

            if (!classifier.smokeTest()) {
                Log.e(TAG, "Test iniziale del modello AI non riuscito.")
                return@withContext Result.retry()
            }

            val tracks = repository.getAllTracksOnce()

            val pendingTracks = tracks.filter { track ->
                track.genre.isNullOrBlank() &&
                    prefs.getLong(attemptKey(track.id), -1L) != track.dateModified
            }

            if (pendingTracks.isEmpty()) {
                repository.refreshPlayEventGenresFromTracks()
                return@withContext Result.success()
            }

            var classified = 0
            var failed = 0

            for (track in pendingTracks) {
                try {
                    val genre = classifier.classify(Uri.parse(track.uri))

                    if (genre.isNotBlank()) {
                        repository.updateGenreIfEmpty(track.id, genre)

                        prefs.edit()
                            .putLong(attemptKey(track.id), track.dateModified)
                            .apply()

                        classified++
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    failed++
                    Log.w(TAG, "Analisi AI non riuscita per ${track.title}", error)
                }
            }

            repository.refreshPlayEventGenresFromTracks()

            Log.i(
                TAG,
                "Analisi AI terminata. Assegnati: $classified. Da riprovare: $failed."
            )

            Result.success()

        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.e(TAG, "Errore durante l'inizializzazione dell'analisi AI.", error)
            Result.retry()
        }
    }

    private fun attemptKey(trackId: Long): String =
        "attempted_track_$trackId"

    companion object {
        private const val TAG = "GenreAnalysisWorker"
        private const val PREFS_NAME = "genre_ai_scan_attempts_saf_v1"
    }
}
