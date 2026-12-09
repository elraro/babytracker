package eu.elraro.babytracker.data.local

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Version 2: breastfeeding, medicines, temperature, foods, milestones and vaccines (server
 * migration 00003). A version 1 app already stored such events, received from a phone
 * that was updated first, but without the new columns. They are marked as never seen
 * (version 0) and the cursor is cleared, so the next pull fetches them again, complete
 * (docs/SYNC.md §3). Rows of the older types are unchanged and are skipped by that pull.
 */
val MIGRATION_1_2 =
    object : Migration(1, 2) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE events ADD COLUMN breast_side TEXT")
            db.execSQL("ALTER TABLE events ADD COLUMN temperature_c10 INTEGER")
            db.execSQL("ALTER TABLE events ADD COLUMN name TEXT")
            db.execSQL("ALTER TABLE events ADD COLUMN dose TEXT")
            db.execSQL(
                "UPDATE events SET version = 0 " +
                    "WHERE type NOT IN ('bottle', 'diaper', 'sleep', 'measurement', 'note')",
            )
            db.execSQL("UPDATE sync_state SET cursor = NULL")
        }
    }

/**
 * Version 3: how each baby is fed (server migration 00004). A version 2 app may already hold
 * a baby whose feeding another phone set, without that field; babies are marked as never seen
 * and the cursor is cleared, so the next pull stores them again, complete (as in version 2).
 */
val MIGRATION_2_3 =
    object : Migration(2, 3) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE babies ADD COLUMN feeding TEXT")
            db.execSQL("UPDATE babies SET version = 0")
            db.execSQL("UPDATE sync_state SET cursor = NULL")
        }
    }
