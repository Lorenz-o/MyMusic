
package com.mymusic.data

import org.json.JSONArray
import org.json.JSONObject

object PlayHistoryBackup {

    private const val BACKUP_VERSION = 1

    fun export(events: List<PlayEvent>): String {
        val root = JSONObject()
        root.put("app", "MyMusic")
        root.put("version", BACKUP_VERSION)
        root.put("exportedAt", System.currentTimeMillis())

        val array = JSONArray()

        events.forEach { event ->
            val item = JSONObject().apply {
                put("trackId", event.trackId)
                put("title", event.title)
                put("artist", event.artist)
                put("album", event.album)
                put("genre", event.genre ?: JSONObject.NULL)
                put("folderPath", event.folderPath)
                put("startedAt", event.startedAt)
                put("msPlayed", event.msPlayed)
                put("counted", event.counted)
                put("completed", event.completed)
            }
            array.put(item)
        }

        root.put("events", array)
        return root.toString(2)
    }

    fun import(json: String): List<PlayEvent> {
        val root = JSONObject(json)

        require(root.optString("app") == "MyMusic") {
            "Questo file non è un backup di MyMusic."
        }

        require(root.optInt("version", -1) == BACKUP_VERSION) {
            "Versione del backup non supportata."
        }

        val array = root.optJSONArray("events")
            ?: throw IllegalArgumentException("Il backup non contiene lo storico.")

        return buildList {
            for (index in 0 until array.length()) {
                val item = array.getJSONObject(index)

                val title = item.optString("title").trim()
                val artist = item.optString("artist").trim()
                val startedAt = item.optLong("startedAt", 0L)

                require(title.isNotBlank() && startedAt > 0L) {
                    "Il backup contiene un ascolto non valido."
                }

                add(
                    PlayEvent(
                        id = 0L,
                        trackId = item.optLong("trackId", 0L),
                        title = title,
                        artist = artist,
                        album = item.optString("album"),
                        genre = if (item.isNull("genre")) {
                            null
                        } else {
                            item.optString("genre").takeIf { it.isNotBlank() }
                        },
                        folderPath = item.optString("folderPath"),
                        startedAt = startedAt,
                        msPlayed = item.optLong("msPlayed", 0L).coerceAtLeast(0L),
                        counted = item.optBoolean("counted", false),
                        completed = item.optBoolean("completed", false)
                    )
                )
            }
        }
    }
}
