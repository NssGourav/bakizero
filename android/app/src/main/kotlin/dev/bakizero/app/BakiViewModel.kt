package dev.bakizero.app

import android.Manifest
import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.annotation.RequiresPermission
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.bakizero.ledger.Action
import dev.bakizero.ledger.AddResult
import dev.bakizero.ledger.Draft
import dev.bakizero.ledger.Entry
import dev.bakizero.ledger.Ledger
import dev.bakizero.ledger.MemberAdded
import dev.bakizero.ledger.Payment
import dev.bakizero.ledger.Phrases
import dev.bakizero.ledger.Problem
import dev.bakizero.ledger.Reading
import dev.bakizero.ledger.RepaymentDraft
import dev.bakizero.ledger.Undo
import dev.bakizero.ledger.YOU
import dev.bakizero.ledger.answered
import dev.bakizero.ledger.categoryOf
import dev.bakizero.ledger.learn
import dev.bakizero.ledger.personCalled
import dev.bakizero.ledger.suggest
import dev.bakizero.ledger.toDraft
import java.io.IOException
import java.time.ZoneId
import java.util.UUID
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.serialization.SerializationException

sealed interface Stage {
    data object Idle : Stage
    /** Reading a question aloud, before listening for the answer. */
    data class Asking(val question: String) : Stage
    data object Listening : Stage
    data object ReadingFile : Stage
    data object Thinking : Stage
    data class Reply(val text: String, val said: String? = null) : Stage
    data class Trouble(val text: String) : Stage
}

class BakiViewModel(app: Application) : AndroidViewModel(app) {
    private val book = app.book
    private val settings = app.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val server = Server(BuildConfig.SERVER)
    private val recorder = Recorder()
    private val speaker = Speaker()
    private var work: Job? = null

    /** The language of the sentence being answered. */
    private var hindi = false

    /** The language for spoken questions. It follows whichever was spoken last, not what was typed. */
    private var asksInHindi: Boolean
        get() = settings.getBoolean("hindi", true)
        set(value) = settings.edit().putBoolean("hindi", value).apply()

    /** Null until the saved entries have been read. */
    var records by mutableStateOf<Records?>(null); private set
    val ledger: Ledger? get() = records?.ledger
    var stage by mutableStateOf<Stage>(Stage.Idle); private set
    var draft by mutableStateOf<Draft?>(null)

    /** The found payment now on screen, if [draft] came from one. */
    var checking by mutableStateOf<Payment?>(null); private set
    /** A shared file waiting for the flat to be set up, or for the user to agree to send it. */
    var shared by mutableStateOf<Uri?>(null); private set
    var alertsOn by mutableStateOf(false); private set
    private var opening: String? = null

    init {
        viewModelScope.launch {
            book.load()
            book.records.filterNotNull().collect { records = it; openWaiting() }
        }
    }

    fun createFlat(names: List<String>) { save(names.map { MemberAdded(newId(), now(), it.trim()) }) {} }

    @RequiresPermission(Manifest.permission.RECORD_AUDIO)
    fun listen() = start {
        speaker.stop()
        stage = Stage.Listening
        val wav = try { recorder.record() } catch (_: IllegalStateException) {
            stage = Stage.Trouble("The microphone is busy. Close other apps that use it and try again.")
            return@start
        }
        if (wav == null) { stage = Stage.Trouble("I could not hear you. Hold the phone closer and try again."); return@start }
        stage = Stage.Thinking
        act(server.listen(wav, roommates()))
    }

    fun stopListening() = recorder.stop()

    fun type(sentence: String) = start { stage = Stage.Thinking; act(server.understand(sentence.trim(), roommates())) }

    fun cancel() { stopAsking(); draft = null; checking = null }

    /** Stops the spoken question but leaves the payment on screen. */
    fun stopAsking() { recorder.stop(); work?.cancel(); speaker.stop(); stage = Stage.Idle }

    fun refreshAlerts() { alertsOn = PaymentAlerts.isOn(getApplication()) }

    /** Opens a payment from its notification, once the records are ready. */
    fun open(paymentId: String) { opening = paymentId; openWaiting() }

    private fun openWaiting() {
        val item = records?.inbox?.waiting?.firstOrNull { it.payment.id == opening } ?: return
        opening = null
        check(item.payment)
    }

    fun check(payment: Payment) {
        val current = ledger ?: return
        cancel()
        checking = payment
        draft = payment.suggest(current, newId())
    }

    fun skip(payments: List<Payment>) {
        cancel()
        payments.forEach { PaymentAlerts.forget(getApplication(), it.id) }
        viewModelScope.launch { book.skip(payments.mapTo(HashSet()) { it.id }) }
    }

    /** The user says whose receipt this is, and the payment is told again from their side. */
    fun whose(payment: Payment, theirs: Boolean) {
        viewModelScope.launch {
            val told = book.whose(payment.id, theirs)
            records = told
            told.inbox.waiting.firstOrNull { it.payment.id == payment.id }?.let { check(it.payment) }
        }
    }

    /** The payment is already in the book, so it is tied to that entry and nothing is added. */
    fun alreadyWritten(payment: Payment, entry: Entry) {
        cancel()
        PaymentAlerts.forget(getApplication(), payment.id)
        viewModelScope.launch { book.write(emptyList(), settles = payment, entryId = entry.id) }
    }

    fun share(uri: Uri) { cancel(); shared = uri }

    fun forgetShared() { shared = null }

    val agreedToSend: Boolean get() = settings.getBoolean("agreed_to_send_files", false)

    fun readShared() {
        val uri = shared ?: return
        shared = null
        settings.edit().putBoolean("agreed_to_send_files", true).apply()
        start("Reading a file needs the internet. You can still add this by hand.") {
            stage = Stage.ReadingFile
            val found = server.payments(SharedFile.load(getApplication(), uri))
            val sorted = book.receive(found.toPayments(BakiViewModel.now(), ZoneId.systemDefault(), ::newId))
            val now = book.load()
            val added = sorted.fresh.mapTo(HashSet()) { it.id }
            val fresh = now.inbox.waiting.map { it.payment }.filter { it.id in added }
            val fromFlat = fresh.count(now.inbox::fromFlat)
            stage = Stage.Reply(
                when {
                    fresh.isEmpty() && sorted.repeats > 0 -> "You already have ${if (sorted.repeats == 1) "this payment" else "these ${sorted.repeats} payments"}."
                    fresh.isEmpty() -> "I found no completed payments in this file."
                    fresh.size == 1 -> "Found 1 new payment."
                    else -> "Found ${fresh.size} new payments, $fromFlat from your flat."
                } + if (found.skipped > 0) " Left out ${found.skipped} that failed or were not clear." else "",
            )
            if (fresh.size == 1) { checking = fresh.single(); draft = fresh.single().suggest(now.ledger, newId()) }
        }
    }

    /** Asks about the payment aloud, then listens for "haan", "nahi", a roommate or a bill. */
    @RequiresPermission(Manifest.permission.RECORD_AUDIO)
    fun askAloud() {
        val payment = checking ?: return
        val asked = draft as? RepaymentDraft ?: return
        val current = ledger ?: return
        start {
            val question = Phrases(asksInHindi).ask(payment, asked, current)
            stage = Stage.Asking(question)
            speaker.playToEnd(server.say(question, asksInHindi))
            stage = Stage.Listening
            val wav = try { recorder.record() } catch (_: IllegalStateException) {
                stage = Stage.Trouble("The microphone is busy. Close other apps that use it and try again.")
                return@start
            }
            if (wav == null) { stage = Stage.Trouble("I could not hear you. Hold the phone closer and try again."); return@start }
            stage = Stage.Thinking
            val people = asked.from?.let(::listOf) ?: current.members.map { it.id }
            val bills = people.flatMap { current.open(it, YOU) }.map { it.bill.title }.distinct().take(20)
            answer(server.listen(wav, roommates(), bills, asksInHindi), payment)
        }
    }

    private fun answer(reading: Reading, payment: Payment) {
        val current = ledger ?: return
        val before = draft as? RepaymentDraft ?: return
        hear(reading)
        fun stranger(problems: List<Problem>) = problems.firstOrNull()?.let { stage = Stage.Trouble("${it.detail} is not in your flat. Choose who sent it.") } != null
        when (val action = reading.action) {
            is Action.Yes -> if (!stranger(action.problems)) {
                val next = before.answered(current, action.person, action.bill)
                draft = next
                val entry = next.toEntry(current, payment.at)
                if (entry != null) confirm(entry, aloud = true)
                else stage = Stage.Trouble(if (next.from == null) "Who sent it? Choose below or say a name." else "Which bill is it for? Choose below or say its name.")
            }
            is Action.No -> if (!stranger(action.problems)) {
                val next = before.answered(current, action.person, action.bill)
                // A correction is shown first. "No" on its own never writes anything.
                stage = Stage.Trouble(if (next != before) "Changed. Save it if this is right." else "Nothing is written down. Change it below, or skip it.")
                draft = next
            }
            else -> stage = Stage.Trouble("I heard “${reading.transcript}”. Say “haan”, “nahi”, or the name of a bill.")
        }
    }

    private fun hear(reading: Reading) {
        hindi = reading.language == "hi-IN" || reading.transcript.any { it in '\u0900'..'\u097F' }
        // Only speech comes with a language.
        if (reading.language != null) asksInHindi = hindi
    }

    fun confirm(entry: Entry, aloud: Boolean = draft?.said != null) {
        val current = ledger ?: return
        val payment = checking
        val phrases = Phrases(hindi && aloud)
        val lessons = payment?.let { current.learn(it, entry, now(), ::newId) }.orEmpty()
        // The draft goes as soon as it is accepted, so a second tap has nothing left to save.
        if (save(listOf(entry) + lessons, payment, entry.id) { after -> reply(phrases.saved(entry, after), null, aloud) }) {
            draft = null
            checking = null
            payment?.let { PaymentAlerts.forget(getApplication(), it.id) }
        }
    }

    fun undo(target: String) { save(listOf(Undo(newId(), now(), target))) { stage = Stage.Reply("Removed.") } }

    private fun act(reading: Reading) {
        val current = ledger ?: return
        hear(reading)
        val phrases = Phrases(hindi)
        when (val action = reading.action) {
            is Action.AskWhoOwes -> {
                val stranger = action.problems.firstOrNull()
                if (stranger != null) stage = Stage.Trouble("${stranger.detail} is not in your flat.")
                else reply(phrases.whoOwes(current, current.personCalled(action.person)), reading.transcript, aloud = true)
            }
            is Action.AskSpending ->
                reply(phrases.spending(current, categoryOf(action.category), action.period, now(), ZoneId.systemDefault()), reading.transcript, aloud = true)
            is Action.AddBill, is Action.AddRepayment -> {
                draft = action.toDraft(current, newId(), reading.transcript)
                stage = Stage.Idle
            }
            is Action.Yes, is Action.No, Action.Unclear ->
                stage = Stage.Trouble("I heard “${reading.transcript}”. Try something like “Rahul ne 300 bhej diye”.")
        }
    }

    private fun reply(text: String, said: String?, aloud: Boolean) {
        stage = Stage.Reply(text, said)
        if (!aloud) return
        // The written reply is already on screen, so a failed read-aloud is not worth an error.
        viewModelScope.launch { try { speaker.play(server.say(text, hindi)) } catch (_: IOException) {} }
    }

    /** Returns false, with a message on screen, if the ledger will not accept the entries. */
    private fun save(entries: List<Entry>, settles: Payment? = null, entryId: String? = null, then: (Ledger) -> Unit): Boolean {
        var next = ledger ?: return false
        val fresh = mutableListOf<Entry>()
        for (entry in entries) when (val result = next.add(entry)) {
            is AddResult.Added -> { next = result.ledger; fresh += entry }
            AddResult.AlreadyThere -> Unit
            is AddResult.Refused -> { stage = Stage.Trouble("That could not be saved. Check the details and try again."); return false }
        }
        viewModelScope.launch { then(book.write(fresh, settles, entryId).ledger) }
        return true
    }

    private fun start(offline: String = "Voice needs the internet. You can still add this by hand.", block: suspend () -> Unit) {
        work?.cancel()
        work = viewModelScope.launch {
            try { block() } catch (e: ServerException) {
                stage = Stage.Trouble(e.message!!)
            } catch (_: IOException) {
                stage = Stage.Trouble(offline)
            } catch (_: SerializationException) {
                stage = Stage.Trouble("I did not understand the answer. Please try again.")
            }
        }
    }

    private fun roommates() = ledger?.members.orEmpty().map { it.name }

    override fun onCleared() { recorder.stop(); speaker.stop() }

    companion object {
        fun newId(): String = UUID.randomUUID().toString()
        fun now(): Long = System.currentTimeMillis()
    }
}
