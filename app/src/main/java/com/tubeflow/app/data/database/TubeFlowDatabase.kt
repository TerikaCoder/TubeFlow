package com.tubeflow.app.data.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.tubeflow.app.data.database.dao.HistoryDao
import com.tubeflow.app.data.database.dao.PlaylistDao
import com.tubeflow.app.data.database.dao.SearchHistoryDao
import com.tubeflow.app.data.database.entity.HistoryEntity
import com.tubeflow.app.data.database.entity.PlaylistEntity
import com.tubeflow.app.data.database.entity.PlaylistVideoEntity
import com.tubeflow.app.data.database.entity.SearchHistoryEntity

@Database(
    entities = [
        HistoryEntity::class,
        PlaylistEntity::class,
        PlaylistVideoEntity::class,
        SearchHistoryEntity::class
    ],
    version = 3,
    exportSchema = true
)
abstract class TubeFlowDatabase : RoomDatabase() {
    abstract fun historyDao(): HistoryDao
    abstract fun playlistDao(): PlaylistDao
    abstract fun searchHistoryDao(): SearchHistoryDao

    companion object {
        private const val DATABASE_NAME = "tubeflow.db"

        /**
         * Version 1 contained only the history table. Version 2 adds saved playlists.
         */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `playlists` (" +
                        "`playlistId` TEXT NOT NULL, " +
                        "`title` TEXT NOT NULL, " +
                        "`uploader` TEXT, " +
                        "`description` TEXT, " +
                        "`thumbnailUrl` TEXT, " +
                        "`webpageUrl` TEXT NOT NULL, " +
                        "`videoCount` INTEGER NOT NULL, " +
                        "`lastOpenedAt` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`playlistId`))"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `playlist_videos` (" +
                        "`playlistId` TEXT NOT NULL, " +
                        "`videoId` TEXT NOT NULL, " +
                        "`position` INTEGER NOT NULL, " +
                        "`title` TEXT NOT NULL, " +
                        "`channel` TEXT, " +
                        "`thumbnailUrl` TEXT, " +
                        "`durationSeconds` INTEGER, " +
                        "`webpageUrl` TEXT NOT NULL, " +
                        "PRIMARY KEY(`playlistId`, `videoId`), " +
                        "FOREIGN KEY(`playlistId`) REFERENCES `playlists`(`playlistId`) " +
                        "ON UPDATE NO ACTION ON DELETE CASCADE )"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_playlist_videos_playlistId` " +
                        "ON `playlist_videos` (`playlistId`)"
                )
            }
        }

        /**
         * Version 3 adds local search history.
         */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `search_history` (" +
                        "`query` TEXT NOT NULL, " +
                        "`lastSearchedAt` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`query`))"
                )
            }
        }

        @Volatile
        private var instance: TubeFlowDatabase? = null

        fun getInstance(context: Context): TubeFlowDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    TubeFlowDatabase::class.java,
                    DATABASE_NAME
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                    .build()
                    .also { instance = it }
            }
        }
    }
}
