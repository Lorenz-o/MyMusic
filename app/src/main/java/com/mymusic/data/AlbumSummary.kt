package com.mymusic.data

data class AlbumSummary(
    val albumId: Long,
    val album: String?,
    val artist: String?,
    val trackCount: Int
)