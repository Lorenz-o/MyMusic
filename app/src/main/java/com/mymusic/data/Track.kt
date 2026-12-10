package com.mymusic.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "tracks")
data class Track(
    @PrimaryKey val id: Long,
    val title: String,
    val artist: String,
    val album: String,
    val genre: String?,
    val durationMs: Long,
    val uri: String,
    val folderPath: String,
    val dateModified: Long,
    val albumId: Long? = null
)