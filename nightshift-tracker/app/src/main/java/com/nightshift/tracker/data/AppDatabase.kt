package com.nightshift.tracker.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        Shift::class,
        Job::class,
        Review::class,
        WardRound::class,
        Bed::class,
        ProcedureLog::class,
        LearningItem::class,
        Photo::class,
    ],
    version = 13,
    // Off deliberately: KSP args are global rather than per-flavor, so two
    // flavors exporting schemas in one build race on the same file. Room still
    // validates the hand-written migrations against the entities at runtime.
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun shiftDao(): ShiftDao

    abstract fun jobDao(): JobDao

    abstract fun reviewDao(): ReviewDao

    abstract fun wardRoundDao(): WardRoundDao

    abstract fun bedDao(): BedDao

    abstract fun procedureDao(): ProcedureDao

    abstract fun learningDao(): LearningDao

    abstract fun photoDao(): PhotoDao

    companion object {
        @Volatile private var instance: AppDatabase? = null

        // v2: reviews gain a 'done' flag (Completed drawer). Additive only —
        // existing rows default to not-done, nothing is dropped.
        private val MIGRATION_1_2 =
            object : Migration(1, 2) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE reviews ADD COLUMN done INTEGER NOT NULL DEFAULT 0")
                }
            }

        // v3: ward_rounds table (UroDay Rounds tab). Purely additive.
        private val MIGRATION_2_3 =
            object : Migration(2, 3) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS `ward_rounds` (" +
                            "`id` TEXT NOT NULL, `shiftId` TEXT NOT NULL, `bed` TEXT NOT NULL, " +
                            "`patientName` TEXT NOT NULL, `mrn` TEXT NOT NULL, `dxOp` TEXT NOT NULL, " +
                            "`overnight` TEXT NOT NULL, `exam` TEXT NOT NULL, `results` TEXT NOT NULL, " +
                            "`plan` TEXT NOT NULL, `priority` INTEGER NOT NULL, `seen` INTEGER NOT NULL, " +
                            "`createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`))",
                    )
                    db.execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_ward_rounds_shiftId` ON `ward_rounds` (`shiftId`)",
                    )
                }
            }

        // v4: break/handover fields, time-stamped escalation, and the two
        // cross-shift tables (procedure logbook, learning questions).
        private val MIGRATION_3_4 =
            object : Migration(3, 4) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE shifts ADD COLUMN lastBreakAt INTEGER")
                    db.execSQL("ALTER TABLE shifts ADD COLUMN handoverNote TEXT NOT NULL DEFAULT ''")
                    db.execSQL("ALTER TABLE reviews ADD COLUMN escalatedTo TEXT NOT NULL DEFAULT ''")
                    db.execSQL("ALTER TABLE reviews ADD COLUMN escalatedAt INTEGER")
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS `procedures` (" +
                            "`id` TEXT NOT NULL, `name` TEXT NOT NULL, `supervision` TEXT NOT NULL, " +
                            "`outcome` TEXT NOT NULL, `notes` TEXT NOT NULL, `shiftId` TEXT, " +
                            "`performedAt` INTEGER NOT NULL, PRIMARY KEY(`id`))",
                    )
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS `learning_items` (" +
                            "`id` TEXT NOT NULL, `question` TEXT NOT NULL, `answer` TEXT NOT NULL, " +
                            "`context` TEXT NOT NULL, `shiftId` TEXT, `createdAt` INTEGER NOT NULL, " +
                            "`answeredAt` INTEGER, `starred` INTEGER NOT NULL, PRIMARY KEY(`id`))",
                    )
                }
            }

        // v5: beds become real rows rather than a text label on each job, so a
        // bed can be created before it has any jobs. Existing jobs keep their
        // label and are back-filled onto generated bed rows — nothing is lost.
        private val MIGRATION_4_5 =
            object : Migration(4, 5) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS `beds` (" +
                            "`id` TEXT NOT NULL, `shiftId` TEXT NOT NULL, `label` TEXT NOT NULL, " +
                            "`patientName` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, " +
                            "PRIMARY KEY(`id`))",
                    )
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_beds_shiftId` ON `beds` (`shiftId`)")
                    db.execSQL("ALTER TABLE jobs ADD COLUMN bedId TEXT")
                    db.execSQL(
                        "INSERT INTO beds (id, shiftId, label, patientName, createdAt) " +
                            "SELECT DISTINCT shiftId || '::' || TRIM(bed), shiftId, TRIM(bed), '', " +
                            "MIN(createdAt) FROM jobs WHERE TRIM(bed) <> '' GROUP BY shiftId, TRIM(bed)",
                    )
                    db.execSQL(
                        "UPDATE jobs SET bedId = shiftId || '::' || TRIM(bed) WHERE TRIM(bed) <> ''",
                    )
                }
            }

        // v6: reviews can carry their own alarm.
        private val MIGRATION_5_6 =
            object : Migration(5, 6) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE reviews ADD COLUMN remindAt INTEGER")
                }
            }

        // v7: a review remembers which presentation it was started from, so the
        // card can show that template's differential and workup.
        private val MIGRATION_6_7 =
            object : Migration(6, 7) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE reviews ADD COLUMN templateKey TEXT NOT NULL DEFAULT ''")
                }
            }

        // v8: a bed carries the MRN, because the capture bar now reads one.
        private val MIGRATION_7_8 =
            object : Migration(7, 8) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE beds ADD COLUMN mrn TEXT NOT NULL DEFAULT ''")
                }
            }

        // v9: photos attached to a round or a review. Purely additive; the
        // images themselves live as files in app-private storage, not in here.
        private val MIGRATION_8_9 =
            object : Migration(8, 9) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS `photos` (" +
                            "`id` TEXT NOT NULL, `ownerId` TEXT NOT NULL, `fileName` TEXT NOT NULL, " +
                            "`caption` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`))",
                    )
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_photos_ownerId` ON `photos` (`ownerId`)")
                }
            }

        // v10: a bed can be flagged "watch". Additive.
        private val MIGRATION_9_10 =
            object : Migration(9, 10) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE beds ADD COLUMN watch INTEGER NOT NULL DEFAULT 0")
                }
            }

        // v11: jobs and reviews can be flagged for handover. Additive.
        private val MIGRATION_10_11 =
            object : Migration(10, 11) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE jobs ADD COLUMN handover INTEGER NOT NULL DEFAULT 0")
                    db.execSQL("ALTER TABLE reviews ADD COLUMN handover INTEGER NOT NULL DEFAULT 0")
                }
            }

        // v12: a shift records its pod and teams; jobs and reviews record their
        // team. Additive, same shape as every column added before it.
        private val MIGRATION_11_12 =
            object : Migration(11, 12) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE shifts ADD COLUMN pod TEXT NOT NULL DEFAULT ''")
                    db.execSQL("ALTER TABLE shifts ADD COLUMN teams TEXT NOT NULL DEFAULT ''")
                    db.execSQL("ALTER TABLE jobs ADD COLUMN team TEXT NOT NULL DEFAULT ''")
                    db.execSQL("ALTER TABLE reviews ADD COLUMN team TEXT NOT NULL DEFAULT ''")
                }
            }

        // v13: photo import (AI). Three nullable/defaulted columns on jobs;
        // nothing existing is touched.
        private val MIGRATION_12_13 =
            object : Migration(12, 13) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE jobs ADD COLUMN aiJson TEXT")
                    db.execSQL("ALTER TABLE jobs ADD COLUMN aiPending INTEGER NOT NULL DEFAULT 0")
                    db.execSQL("ALTER TABLE jobs ADD COLUMN aiSource TEXT")
                }
            }

        private const val DB_NAME = "nightshift.db"
        private const val DB_VERSION = 13

        /**
         * Before Room opens an older database to migrate it, copy the database
         * files as they are. The JSON backups already hold the last state, but a
         * byte-for-byte copy taken before any schema change is the one thing
         * that is certain to open in the old app if a migration ever goes wrong.
         */
        private fun copyBeforeMigration(context: Context) {
            runCatching {
                val db = context.getDatabasePath(DB_NAME)
                if (!db.exists()) return
                val version =
                    android.database.sqlite.SQLiteDatabase
                        .openDatabase(db.path, null, android.database.sqlite.SQLiteDatabase.OPEN_READONLY)
                        .use { it.version }
                if (version <= 0 || version >= DB_VERSION) return
                val dir = java.io.File(context.filesDir, "backups/pre-migration-v$version-to-v$DB_VERSION")
                if (dir.exists()) return
                dir.mkdirs()
                listOf("", "-wal", "-shm").forEach { suffix ->
                    val src = java.io.File(db.path + suffix)
                    if (src.exists()) src.copyTo(java.io.File(dir, db.name + suffix), overwrite = true)
                }
            }
        }

        fun get(context: Context): AppDatabase =
            instance ?: synchronized(this) {
                instance ?: copyBeforeMigration(context.applicationContext).let { Room
                    .databaseBuilder(
                        context.applicationContext,
                        AppDatabase::class.java,
                        DB_NAME,
                    )
                    // WAL: atomic, crash-safe commits; readers never block the writer.
                    .setJournalMode(JournalMode.WRITE_AHEAD_LOGGING)
                    .addMigrations(
                        MIGRATION_1_2,
                        MIGRATION_2_3,
                        MIGRATION_3_4,
                        MIGRATION_4_5,
                        MIGRATION_5_6,
                        MIGRATION_6_7,
                        MIGRATION_7_8,
                        MIGRATION_8_9,
                        MIGRATION_9_10,
                        MIGRATION_10_11,
                        MIGRATION_11_12,
                        MIGRATION_12_13,
                    )
                    // No destructive fallback — an app update must never wipe data.
                    .build()
                    .also { instance = it } }
            }
    }
}
