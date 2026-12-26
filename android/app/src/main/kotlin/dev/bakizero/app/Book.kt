package dev.bakizero.app

import android.app.Application
import android.content.Context
import dev.bakizero.ledger.Entry
import dev.bakizero.ledger.Inbox
import dev.bakizero.ledger.Ledger
import dev.bakizero.ledger.Payment
import dev.bakizero.ledger.Sorted
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class BakiApp : Application() {
    val book by lazy { Book(this) }
}

val Context.book: Book get() = (applicationContext as BakiApp).book

/** The ledger and the inbox, always read together so that they agree. */
data class Records(val ledger: Ledger, val inbox: Inbox)

/** The one place that reads and writes records. The screens and the alert listener share it, one change at a time. */
class Book(context: Context) {
    private val store = EntryStore(context)
    private val turn = Mutex()
    private val latest = MutableStateFlow<Records?>(null)
    val records: StateFlow<Records?> = latest

    suspend fun load(): Records = turn.withLock { latest.value ?: read() }

    /** Writes the entries and, if they came from a found payment, marks that payment as dealt with. */
    suspend fun write(entries: List<Entry>, settles: Payment? = null, entryId: String? = null): Records = change {
        entries.forEach(::append)
        if (settles != null && entryId != null) settle(settles.id, entryId)
    }

    suspend fun receive(found: List<Payment>): Sorted = turn.withLock {
        val sorted = (latest.value ?: read()).inbox.sort(found)
        if (sorted.fresh.isNotEmpty()) { save { sorted.fresh.forEach(::found) }; read() }
        sorted
    }

    suspend fun skip(ids: Set<String>): Records = change { it.filter { payment -> payment.id in ids }.forEach(::skip) }

    /** Remembers whether a receipt belongs to a roommate or to the user. */
    suspend fun whose(id: String, theirs: Boolean): Records = change { it.filter { payment -> payment.id == id }.forEach { payment -> rewrite(payment.copy(theirs = theirs)) } }

    /** The block is given the payments as they were found, which is how they must be stored. */
    private suspend fun change(block: EntryStore.Writer.(List<Payment>) -> Unit): Records = turn.withLock {
        val stored = (latest.value ?: read()).inbox.items.map { it.payment }
        save { block(stored) }
        read()
    }

    private suspend fun save(block: EntryStore.Writer.() -> Unit) = withContext(Dispatchers.IO) { store.change(block) }

    private suspend fun read(): Records = withContext(Dispatchers.IO) {
        val ledger = Ledger.replay(store.entries())
        Records(ledger, Inbox(store.payments(), ledger))
    }.also { latest.value = it }
}
