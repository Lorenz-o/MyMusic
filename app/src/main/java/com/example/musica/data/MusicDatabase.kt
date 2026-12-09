package com.mymusic.data
import android.content.Context
import androidx.room.*
@Database(entities=[Track::class,PlayEvent::class],version=1,exportSchema=true)
abstract class MusicDatabase:RoomDatabase() {
 abstract fun musicDao():MusicDao
 companion object {
  @Volatile private var instance:MusicDatabase?=null
  fun getInstance(context:Context):MusicDatabase=instance ?: synchronized(this) {
   instance ?: Room.databaseBuilder(context.applicationContext,MusicDatabase::class.java,"musica_database").build().also { instance=it }
  }
 }
}
