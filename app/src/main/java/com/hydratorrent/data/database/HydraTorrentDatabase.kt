package com.hydratorrent.data.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        TorrentEntity::class,
        TorrentFileEntity::class,
        TrackerEntity::class
    ],
    version = 6,
    exportSchema = false
)
abstract class HydraTorrentDatabase : RoomDatabase() {
    abstract fun torrentDao(): TorrentDao

    companion object {
        private const val DB_NAME = "nutorrent.db"

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE torrents ADD COLUMN isMagnet INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE torrents ADD COLUMN uploadedBytes INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE torrents ADD COLUMN priority INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE torrents ADD COLUMN selectedFiles TEXT NOT NULL DEFAULT ''")
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE torrents ADD COLUMN sequentialDownload INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE torrents ADD COLUMN category TEXT NOT NULL DEFAULT ''")
            }
        }

        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE torrents ADD COLUMN lastError TEXT DEFAULT NULL")
            }
        }

        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE torrents ADD COLUMN completedPieces INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE torrents ADD COLUMN verifiedBytes INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE torrents ADD COLUMN isCompleted INTEGER NOT NULL DEFAULT 0")
            }
        }

        @Volatile
        private var instance: HydraTorrentDatabase? = null

        fun getInstance(context: Context): HydraTorrentDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    HydraTorrentDatabase::class.java,
                    DB_NAME
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6)
                    .fallbackToDestructiveMigration()
                    .build()
                    .also { instance = it }
            }
        }
    }
}
