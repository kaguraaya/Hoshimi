package com.acgcompass.data.local.migration

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.acgcompass.data.local.AcgCompassDatabase
import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 从每一个导出过的旧版本 schema 建库，再用正式的迁移列表升级到当前版本（Room 打开时会校验表结构）。
 *
 * 6 版的 schema 当年没有导出，没法直接从 6 版建库；5 → 6 → 7 这两步用「5 版建库、跑两步迁移、
 * 和导出的 7 版逐列对照」来测，效果和从 6 版建库再验证 7 版相同。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MigrationFromExportedSchemasRoomTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun everyVersionHasExportedSchemaExceptSix() {
        val current = currentVersion()
        val missing = (1..current).filter { !File(schemaPath(it)).exists() }
        assertEquals(listOf(6), missing)
    }

    @Test
    fun upgradesFromEveryExportedVersionToCurrent() {
        val current = currentVersion()
        val failures = (1 until current).filter { File(schemaPath(it)).exists() }.mapNotNull { version ->
            val name = "upgrade-from-$version.db"
            context.deleteDatabase(name)
            createFromSchema(name, version)
            runCatching {
                val db = Room.databaseBuilder(context, AcgCompassDatabase::class.java, name)
                    .addMigrations(*AcgMigrations.ALL)
                    .allowMainThreadQueries()
                    .build()
                try {
                    assertEquals(current, db.openHelper.writableDatabase.version)
                } finally {
                    db.close()
                    context.deleteDatabase(name)
                }
            }.exceptionOrNull()?.let { "从 $version 版升级失败：${it.message}" }
        }
        assertEquals(emptyList<String>(), failures)
    }

    @Test
    fun version5Through7MatchesExportedSchema7AndKeepsRows() {
        val name = "migration-5-7.db"
        context.deleteDatabase(name)
        createFromSchema(name, 5) { db ->
            db.execSQL(
                "INSERT INTO backlog_items (workId, priority, moodTags, riskTags, note, addedAt, dustDays, " +
                    "inDustMuseum) VALUES ('w1', 'HIGH', '[]', '[]', '旧备注', 1, 30, 1)",
            )
        }
        val config = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(name)
            .callback(
                object : SupportSQLiteOpenHelper.Callback(7) {
                    override fun onCreate(db: SupportSQLiteDatabase) = error("库应当已经存在")

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {
                        assertEquals(5, oldVersion)
                        AcgMigrations.ALL.filter { it.startVersion in 5..6 }.forEach { it.migrate(db) }
                    }
                },
            )
            .build()
        FrameworkSQLiteOpenHelperFactory().create(config).writableDatabase.use { db ->
            schemaEntities(7).forEach { entity ->
                val table = entity["tableName"]!!.jsonPrimitive.content
                val expected = entity["fields"]!!.jsonArray.map { field ->
                    val obj = field.jsonObject
                    Column(
                        name = obj["columnName"]!!.jsonPrimitive.content,
                        type = obj["affinity"]!!.jsonPrimitive.content,
                        notNull = obj["notNull"]!!.jsonPrimitive.boolean,
                    )
                }.sortedBy { it.name }
                assertEquals("表 $table", expected, columnsOf(db, table))
            }
            db.query("SELECT note, dustDays, prevStatus FROM backlog_items WHERE workId = 'w1'").use { cursor ->
                cursor.moveToFirst()
                assertEquals("旧备注", cursor.getString(0))
                assertEquals(30, cursor.getInt(1))
                assertNull(cursor.getString(2))
            }
        }
        context.deleteDatabase(name)
    }

    private data class Column(val name: String, val type: String, val notNull: Boolean)

    private fun columnsOf(db: SupportSQLiteDatabase, table: String): List<Column> =
        db.query("PRAGMA table_info(`$table`)").use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    add(
                        Column(
                            name = cursor.getString(cursor.getColumnIndexOrThrow("name")),
                            type = cursor.getString(cursor.getColumnIndexOrThrow("type")),
                            notNull = cursor.getInt(cursor.getColumnIndexOrThrow("notnull")) == 1,
                        ),
                    )
                }
            }
        }.sortedBy { it.name }

    /** 打开一个空的新库，看 Room 建出来的是第几版。 */
    private fun currentVersion(): Int {
        val name = "current-version.db"
        context.deleteDatabase(name)
        val db = Room.databaseBuilder(context, AcgCompassDatabase::class.java, name)
            .allowMainThreadQueries()
            .build()
        return try {
            db.openHelper.writableDatabase.version
        } finally {
            db.close()
            context.deleteDatabase(name)
        }
    }

    private fun schemaEntities(version: Int): List<JsonObject> =
        schemaOf(version)["entities"]!!.jsonArray.map { it.jsonObject }

    private fun schemaOf(version: Int): JsonObject =
        Json.parseToJsonElement(File(schemaPath(version)).readText()).jsonObject["database"]!!.jsonObject

    /** 按导出的 schema 建出 [version] 版的库（建表、索引、视图和 Room 的身份记录），[seed] 在建好后写入旧数据。 */
    private fun createFromSchema(name: String, version: Int, seed: (SupportSQLiteDatabase) -> Unit = {}) {
        val schema = schemaOf(version)
        val statements = buildList {
            schema["entities"]!!.jsonArray.forEach { entity ->
                val obj = entity.jsonObject
                val table = obj["tableName"]!!.jsonPrimitive.content
                add(obj["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", table))
                obj["indices"]?.jsonArray?.forEach { index ->
                    add(index.jsonObject["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", table))
                }
            }
            schema["views"]?.jsonArray?.forEach { view ->
                val obj = view.jsonObject
                val viewName = obj["viewName"]!!.jsonPrimitive.content
                add(obj["createSql"]!!.jsonPrimitive.content.replace("\${VIEW_NAME}", viewName))
            }
            schema["setupQueries"]!!.jsonArray.forEach { add(it.jsonPrimitive.content) }
        }
        val config = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(name)
            .callback(
                object : SupportSQLiteOpenHelper.Callback(version) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        statements.forEach(db::execSQL)
                        seed(db)
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                },
            )
            .build()
        FrameworkSQLiteOpenHelperFactory().create(config).writableDatabase.close()
    }

    private fun schemaPath(version: Int) = "schemas/com.acgcompass.data.local.AcgCompassDatabase/$version.json"
}
