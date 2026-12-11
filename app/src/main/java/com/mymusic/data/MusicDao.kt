package com.mymusic.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface MusicDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTracks(tracks: List<Track>)

    @Query("SELECT * FROM tracks ORDER BY title")
    fun getAllTracks(): Flow<List<Track>>

    @Query("SELECT * FROM tracks WHERE id = :id")
    suspend fun getTrack(id: Long): Track?

    @Query("SELECT * FROM tracks")
    suspend fun getAllTracksOnce(): List<Track>

    @Query("UPDATE tracks SET genre = :genre WHERE id = :id AND (genre IS NULL OR TRIM(genre) = '')")
    suspend fun updateGenreIfEmpty(id: Long, genre: String): Int

    @Query("SELECT * FROM tracks WHERE folderPath = :path ORDER BY title")
    fun getTracksInFolder(path: String): Flow<List<Track>>

    @Query("SELECT DISTINCT folderPath FROM tracks ORDER BY folderPath")
    fun getFolders(): Flow<List<String>>

    @Query("""
        SELECT
            albumId AS albumId,
            MAX(album) AS album,
            MAX(artist) AS artist,
            COUNT(*) AS trackCount
        FROM tracks
        WHERE albumId IS NOT NULL
        GROUP BY albumId
        ORDER BY MAX(album)
    """)
    fun getAlbums(): Flow<List<AlbumSummary>>

    @Query("SELECT * FROM tracks WHERE albumId = :albumId ORDER BY title")
    fun getTracksInAlbum(albumId: Long): Flow<List<Track>>

    @Insert
    suspend fun insertPlayEvent(event: PlayEvent): Long

    @Query("""
    UPDATE play_events
    SET msPlayed = :msPlayed,
        counted = :counted,
        completed = :completed
    WHERE id = :eventId
""")
    suspend fun updatePlayEventProgress(
        eventId: Long,
        msPlayed: Long,
        counted: Boolean,
        completed: Boolean
    )

    @Query("""
        SELECT * FROM play_events
        WHERE startedAt >= :start AND startedAt < :end
        ORDER BY startedAt DESC
    """)
    fun getEventsBetween(start: Long, end: Long): Flow<List<PlayEvent>>

    @Query("SELECT * FROM play_events ORDER BY startedAt ASC")
    suspend fun getAllPlayEventsOnce(): List<PlayEvent>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertPlayEvents(events: List<PlayEvent>)

    @Query("""
    UPDATE play_events
    SET genre = (
        SELECT tracks.genre
        FROM tracks
        WHERE tracks.id = play_events.trackId
    )
    WHERE trackId IN (
        SELECT id FROM tracks
        WHERE genre IS NOT NULL AND TRIM(genre) != ''
    )
""")
    suspend fun refreshPlayEventGenresFromTracks()

    @Query("""
    SELECT EXISTS(
        SELECT 1 FROM play_events
        WHERE title = :title
          AND artist = :artist
          AND album = :album
          AND startedAt = :startedAt
    )
""")
    suspend fun playEventExists(
        title: String,
        artist: String,
        album: String,
        startedAt: Long
    ): Boolean
}
