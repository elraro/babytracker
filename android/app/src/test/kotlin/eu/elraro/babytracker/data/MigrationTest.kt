package eu.elraro.babytracker.data

import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import eu.elraro.babytracker.data.local.AppDatabase
import eu.elraro.babytracker.data.local.MIGRATION_1_2
import eu.elraro.babytracker.data.local.MIGRATION_2_3
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/**
 * Builds a version 1 database from its exported schema, as an installed app has it, and
 * opens it with the current Room: Room runs the migrations and refuses to open a database
 * whose tables do not match the current schema exactly.
 */
@RunWith(RobolectricTestRunner::class)
class MigrationTest {
    private val context = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val file = context.getDatabasePath("migration-test").apply { parentFile?.mkdirs() }

    private fun createVersion1() =
        createVersion(1) { db ->
            db.execSQL(
                "INSERT INTO events (id, baby_id, type, started_at, ended_at, timezone, amount_ml, milk_kind, " +
                    "diaper_kind, sleep_kind, weight_g, height_mm, head_mm, notes, version, deleted_at) VALUES " +
                    "('bottle', 'b', 'bottle', 1, NULL, 'Europe/Madrid', 120, " +
                    "NULL, NULL, NULL, NULL, NULL, NULL, NULL, 3, NULL), " +
                    "('feed', 'b', 'breastfeed', 2, 3, 'Europe/Madrid', NULL, " +
                    "NULL, NULL, NULL, NULL, NULL, NULL, NULL, 2, NULL)",
            )
            db.execSQL(
                "INSERT INTO sync_state (id, cursor, last_success_at, server_time_offset_ms) VALUES (1, 'c', 5, 0)",
            )
        }

    /** Creates the tables of [version] from its exported schema, then lets [fill] add rows. */
    private fun createVersion(
        version: Int,
        fill: (SQLiteDatabase) -> Unit,
    ) {
        val schema = File("schemas/eu.elraro.babytracker.data.local.AppDatabase/$version.json").readText()
        val database =
            Json
                .parseToJsonElement(schema)
                .jsonObject
                .getValue("database")
                .jsonObject
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            database.getValue("entities").jsonArray.forEach { entity ->
                val table =
                    entity.jsonObject
                        .getValue("tableName")
                        .jsonPrimitive.content
                val statements =
                    listOf(entity.jsonObject.getValue("createSql")) +
                        (
                            entity.jsonObject["indices"]?.jsonArray?.map { it.jsonObject.getValue("createSql") }
                                ?: emptyList()
                        )
                statements.forEach { db.execSQL(it.jsonPrimitive.content.replace("\${TABLE_NAME}", table)) }
            }
            database.getValue("setupQueries").jsonArray.forEach { db.execSQL(it.jsonPrimitive.content) }
            fill(db)
            db.version = version
        }
    }

    @Test
    fun `version 2 fetches again the events a version 1 app could only keep incomplete`() =
        runBlocking {
            file.delete()
            createVersion1()
            val db =
                Room
                    .databaseBuilder(context, AppDatabase::class.java, file.absolutePath)
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                    .allowMainThreadQueries()
                    .build()
            try {
                val events = db.eventDao()
                assertEquals(3, events.get("bottle")?.version)
                // Marked as never seen, so the next pull stores it again with its side.
                val feed = events.get("feed")!!
                assertEquals(0, feed.version)
                assertNull(feed.breastSide)
                assertNull(db.syncStateDao().get()?.cursor)
                assertEquals(5L, db.syncStateDao().get()?.lastSuccessAt)
            } finally {
                db.close()
                file.delete()
            }
        }

    @Test
    fun `version 3 fetches the babies again, to learn how each is fed`() =
        runBlocking {
            file.delete()
            createVersion(2) { db ->
                db.execSQL(
                    "INSERT INTO babies (id, name, date_of_birth, sex, notes, version, deleted_at) " +
                        "VALUES ('b', 'Vera', '2026-07-01', NULL, NULL, 4, NULL)",
                )
                db.execSQL(
                    "INSERT INTO sync_state (id, cursor, last_success_at, server_time_offset_ms) VALUES (1, 'c', 5, 0)",
                )
            }
            val db =
                Room
                    .databaseBuilder(context, AppDatabase::class.java, file.absolutePath)
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                    .allowMainThreadQueries()
                    .build()
            try {
                val baby = db.babyDao().get("b")!!
                assertEquals(0, baby.version)
                assertNull(baby.feeding)
                assertNull(db.syncStateDao().get()?.cursor)
            } finally {
                db.close()
                file.delete()
            }
        }
}
