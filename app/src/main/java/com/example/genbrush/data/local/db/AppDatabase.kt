package com.example.genbrush.data.local.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [ImageEntity::class, GenerationTaskEntity::class],
    version = 2,
    exportSchema = true
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun imageDao(): ImageDao
    abstract fun generationTaskDao(): GenerationTaskDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "genbrush.db"
                )
                    .addMigrations(MIGRATION_1_2)
                    .build().also { INSTANCE = it }
            }
        }

        val MIGRATION_1_2 = object : androidx.room.migration.Migration(1, 2) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `generation_tasks` (" +
                        "`id` TEXT NOT NULL, `providerId` TEXT NOT NULL, `requestType` TEXT NOT NULL, " +
                        "`prompt` TEXT NOT NULL, `negativePrompt` TEXT, `model` TEXT NOT NULL, " +
                        "`size` TEXT NOT NULL, `baseUrl` TEXT, `credentialFingerprint` TEXT, " +
                        "`isAsync` INTEGER NOT NULL, `status` TEXT NOT NULL, `remoteTaskId` TEXT, " +
                        "`pollIntervalMillis` INTEGER NOT NULL, `resultImageId` TEXT, " +
                        "`errorMessage` TEXT, `sourceImagePath` TEXT, `createdAt` INTEGER NOT NULL, " +
                        "`updatedAt` INTEGER NOT NULL, `expiresAt` INTEGER, PRIMARY KEY(`id`))"
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_generation_tasks_status` ON `generation_tasks` (`status`)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_generation_tasks_providerId_remoteTaskId` ON `generation_tasks` (`providerId`, `remoteTaskId`)")
            }
        }
    }
}
