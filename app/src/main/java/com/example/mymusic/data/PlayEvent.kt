package com.mymusic.data
import androidx.room.Entity
import androidx.room.PrimaryKey
@Entity(tableName="play_events")
data class PlayEvent(@PrimaryKey(autoGenerate=true) val id:Long=0, val trackId:Long, val title:String, val artist:String, val album:String, val genre:String?, val folderPath:String, val startedAt:Long, val msPlayed:Long, val counted:Boolean, val completed:Boolean)
