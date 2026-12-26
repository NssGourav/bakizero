package dev.bakizero.app

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import dev.bakizero.ledger.Entry
import kotlinx.serialization.json.Json

/** An append-only table. The unique id means a retried save cannot be stored twice. */
class EntryStore(context: Context) : SQLiteOpenHelper(context, "bakizero.db", null, 1) {
    private val json = Json

    override fun onCreate(db: SQLiteDatabase) =
        db.execSQL("CREATE TABLE entries (seq INTEGER PRIMARY KEY AUTOINCREMENT, id TEXT NOT NULL UNIQUE, payload TEXT NOT NULL)")

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = error("No upgrade from version $oldVersion")

    fun all(): List<Entry> = readableDatabase.rawQuery("SELECT payload FROM entries ORDER BY seq", null).use { rows ->
        buildList { while (rows.moveToNext()) add(json.decodeFromString<Entry>(rows.getString(0))) }
    }

    fun append(entries: List<Entry>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (entry in entries) {
                val row = ContentValues().apply { put("id", entry.id); put("payload", json.encodeToString<Entry>(entry)) }
                db.insertWithOnConflict("entries", null, row, SQLiteDatabase.CONFLICT_IGNORE)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }
}
