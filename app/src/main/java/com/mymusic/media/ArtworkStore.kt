
package com.mymusic.media

import android.content.Context
import android.net.Uri
import java.io.File
import java.security.MessageDigest

object ArtworkStore {

    private fun artworkDirectory(context: Context): File {
        return File(context.filesDir, "album_artwork").apply {
            if (!exists()) mkdirs()
        }
    }

    private fun artworkKey(
        album: String,
        artist: String,
        trackId: Long
    ): String {
        val identity = if (album.isNotBlank()) {
            "${artist.trim().lowercase()}_${album.trim().lowercase()}"
        } else {
            "track_$trackId"
        }

        return MessageDigest.getInstance("SHA-256")
            .digest(identity.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    fun artworkFile(
        context: Context,
        album: String,
        artist: String,
        trackId: Long
    ): File {
        return File(
            artworkDirectory(context),
            "${artworkKey(album, artist, trackId)}.jpg"
        )
    }

    fun artworkUri(
        context: Context,
        album: String,
        artist: String,
        trackId: Long
    ): Uri? {
        val file = artworkFile(context, album, artist, trackId)
        return if (file.isFile && file.length() > 0L) {
            Uri.fromFile(file)
        } else {
            null
        }
    }
    fun artworkBytes(
        context: Context,
        album: String,
        artist: String,
        trackId: Long
    ): ByteArray? {
        val file = artworkFile(context, album, artist, trackId)

        return if (file.isFile && file.length() > 0L) {
            runCatching { file.readBytes() }.getOrNull()
        } else {
            null
        }
    }
    fun saveArtwork(
        context: Context,
        album: String,
        artist: String,
        trackId: Long,
        imageBytes: ByteArray
    ): Uri? {
        if (imageBytes.isEmpty()) return null

        val file = artworkFile(context, album, artist, trackId)

        return runCatching {
            if (!file.exists() || file.length() == 0L) {
                file.writeBytes(imageBytes)
            }
            Uri.fromFile(file)
        }.getOrNull()
    }
}
