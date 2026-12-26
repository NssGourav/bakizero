package dev.bakizero.app

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import dev.bakizero.ledger.Entry
import dev.bakizero.ledger.InboxItem
import dev.bakizero.ledger.Payment
import dev.bakizero.ledger.PaymentState
import kotlinx.serialization.json.Json

/** Entries are append-only. Payments are what was found, with what the user decided about each. Unique ids stop a retry from storing twice. */
class EntryStore(context: Context) : SQLiteOpenHelper(context, "bakizero.db", null, 2) {
    private val json = Json

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE entries (seq INTEGER PRIMARY KEY AUTOINCREMENT, id TEXT NOT NULL UNIQUE, payload TEXT NOT NULL)")
        createPayments(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) { if (oldVersion < 2) createPayments(db) }

    private fun createPayments(db: SQLiteDatabase) =
        db.execSQL("CREATE TABLE payments (seq INTEGER PRIMARY KEY AUTOINCREMENT, id TEXT NOT NULL UNIQUE, payload TEXT NOT NULL, state TEXT NOT NULL, entry_id TEXT)")

    fun entries(): List<Entry> = readableDatabase.rawQuery("SELECT payload FROM entries ORDER BY seq", null).use { rows ->
        buildList { while (rows.moveToNext()) add(json.decodeFromString<Entry>(rows.getString(0))) }
    }

    fun payments(): List<InboxItem> = readableDatabase.rawQuery("SELECT payload, state, entry_id FROM payments ORDER BY seq", null).use { rows ->
        buildList { while (rows.moveToNext()) add(InboxItem(json.decodeFromString<Payment>(rows.getString(0)), PaymentState.valueOf(rows.getString(1)), rows.getString(2))) }
    }

    /** Runs all the writes or none, so an entry and the payment behind it can never disagree. */
    fun change(block: Writer.() -> Unit) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            Writer(db).block()
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    inner class Writer(private val db: SQLiteDatabase) {
        fun append(entry: Entry) = insert("entries", entry.id, json.encodeToString<Entry>(entry)) {}
        fun found(payment: Payment) = insert("payments", payment.id, json.encodeToString(payment)) { put("state", PaymentState.NEW.name) }
        fun settle(paymentId: String, entryId: String) = update(paymentId) { put("state", PaymentState.SAVED.name); put("entry_id", entryId) }
        fun rewrite(payment: Payment) = update(payment.id) { put("payload", json.encodeToString(payment)) }
        /** A skipped payment gives up its name and note. */
        fun skip(payment: Payment) = update(payment.id) { put("state", PaymentState.IGNORED.name); put("payload", json.encodeToString(payment.forgotten())) }

        private fun insert(table: String, id: String, payload: String, more: ContentValues.() -> Unit) {
            val row = ContentValues().apply { put("id", id); put("payload", payload); more() }
            db.insertWithOnConflict(table, null, row, SQLiteDatabase.CONFLICT_IGNORE)
        }

        private fun update(id: String, values: ContentValues.() -> Unit) { db.update("payments", ContentValues().apply(values), "id = ?", arrayOf(id)) }
    }
}
