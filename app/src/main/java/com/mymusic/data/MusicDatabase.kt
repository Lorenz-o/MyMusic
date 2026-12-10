package com.mymusic.data

import android.content.Context
import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
 entities = [Track::class, PlayEvent::class],
 version = 2,
 exportSchema = false
)
abstract class MusicDatabase : RoomDatabase() {

 abstract fun musicDao(): MusicDao

 companion object {
  @Volatile
  private var instance: MusicDatabase? = null

  private val MIGRATION_1_2 = object : Migration(1, 2) {
   override fun migrate(db: SupportSQLiteDatabase) {
    db.execSQL("ALTER TABLE tracks ADD COLUMN albumId INTEGER")
   }
  }

  fun getInstance(context: Context): MusicDatabase =
   instance ?: synchronized(this) {
    instance ?: Room.databaseBuilder(
     context.applicationContext,
     MusicDatabase::class.java,
     "musica_database"
    )
     .addMigrations(MIGRATION_1_2)
     .build()
     .also { instance = it }
   }
 }
}