package com.mymusic.data

class MusicRepository(private val dao: MusicDao) {
    fun getAllTracks() = dao.getAllTracks()
    fun getFolders() = dao.getFolders()
    fun getTracksInFolder(path: String) = dao.getTracksInFolder(path)
    fun getAlbums() = dao.getAlbums()
    fun getTracksInAlbum(albumId: Long) = dao.getTracksInAlbum(albumId)

    suspend fun saveTracks(tracks: List<Track>) = dao.upsertTracks(tracks)
    suspend fun getTrack(id: Long) = dao.getTrack(id)
    suspend fun getAllTracksOnce() = dao.getAllTracksOnce()
    suspend fun updateGenreIfEmpty(id: Long, genre: String) = dao.updateGenreIfEmpty(id, genre)

    suspend fun refreshPlayEventGenresFromTracks() = dao.refreshPlayEventGenresFromTracks()

    suspend fun savePlayEvent(event: PlayEvent) = dao.insertPlayEvent(event)
    fun getEventsBetween(start: Long, end: Long) = dao.getEventsBetween(start, end)

    suspend fun getAllPlayEventsOnce() = dao.getAllPlayEventsOnce()

    suspend fun insertPlayEvents(events: List<PlayEvent>) =
        dao.insertPlayEvents(events)
    suspend fun insertPlayEvent(event: PlayEvent) =
        dao.insertPlayEvent(event)

    suspend fun updatePlayEventProgress(
        eventId: Long,
        msPlayed: Long,
        counted: Boolean,
        completed: Boolean
    ) = dao.updatePlayEventProgress(
        eventId,
        msPlayed,
        counted,
        completed
    )

    suspend fun playEventExists(
        title: String,
        artist: String,
        album: String,
        startedAt: Long
    ) = dao.playEventExists(title, artist, album, startedAt)
}
