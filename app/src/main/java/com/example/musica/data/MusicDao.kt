package com.mymusic.data
import androidx.room.*
import kotlinx.coroutines.flow.Flow
@Dao interface MusicDao {
 @Insert(onConflict=OnConflictStrategy.REPLACE) suspend fun upsertTracks(tracks:List<Track>)
 @Query("SELECT * FROM tracks ORDER BY title") fun getAllTracks():Flow<List<Track>>
 @Query("SELECT * FROM tracks WHERE id=:id") suspend fun getTrack(id:Long):Track?
 @Query("SELECT * FROM tracks WHERE folderPath=:path ORDER BY title") fun getTracksInFolder(path:String):Flow<List<Track>>
 @Query("SELECT DISTINCT folderPath FROM tracks ORDER BY folderPath") fun getFolders():Flow<List<String>>
 @Insert suspend fun insertPlayEvent(event:PlayEvent)
 @Query("SELECT * FROM play_events WHERE startedAt >= :start AND startedAt < :end ORDER BY startedAt DESC") fun getEventsBetween(start:Long,end:Long):Flow<List<PlayEvent>>
}
