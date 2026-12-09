package com.mymusic.data

class MusicRepository(private val dao: MusicDao) {

 fun getAllTracks() = dao.getAllTracks()

 fun getFolders() = dao.getFolders()

 fun getTracksInFolder(path: String) = dao.getTracksInFolder(path)

 fun getAlbums() = dao.getAlbums()

 fun getTracksInAlbum(albumId: Long) = dao.getTracksInAlbum(albumId)

 suspend fun saveTracks(tracks: List<Track>) = dao.upsertTracks(tracks)

 suspend fun getTrack(id: Long) = dao.getTrack(id)

 suspend fun savePlayEvent(event: PlayEvent) = dao.insertPlayEvent(event)

 fun getEventsBetween(start: Long, end: Long) =
  dao.getEventsBetween(start, end)
}