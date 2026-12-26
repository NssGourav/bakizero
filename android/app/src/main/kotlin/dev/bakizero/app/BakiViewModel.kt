package dev.bakizero.app

import android.Manifest
import android.app.Application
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
import dev.bakizero.ledger.Phrases
import dev.bakizero.ledger.Reading
import dev.bakizero.ledger.Undo
import dev.bakizero.ledger.categoryOf
import dev.bakizero.ledger.personCalled
import dev.bakizero.ledger.toDraft
import java.io.IOException
import java.time.ZoneId
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException

sealed interface Stage {
    data object Idle : Stage
    data object Listening : Stage
    data object Thinking : Stage
    data class Reply(val text: String, val said: String? = null) : Stage
    data class Trouble(val text: String) : Stage
}

class BakiViewModel(app: Application) : AndroidViewModel(app) {
    private val store = EntryStore(app)
    private val server = Server(BuildConfig.SERVER)
    private val recorder = Recorder()
    private val speaker = Speaker()
    private var work: Job? = null
    private var hindi = false

    /** Null until the saved entries have been read. */
    var ledger by mutableStateOf<Ledger?>(null); private set
    var stage by mutableStateOf<Stage>(Stage.Idle); private set
    var draft by mutableStateOf<Draft?>(null)

    init {
        viewModelScope.launch { ledger = withContext(Dispatchers.IO) { Ledger.replay(store.all()) } }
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

    fun cancel() { recorder.stop(); work?.cancel(); speaker.stop(); stage = Stage.Idle; draft = null }

    fun confirm(entry: Entry) {
        val spoken = draft?.said != null
        val phrases = Phrases(hindi && spoken)
        // The draft goes as soon as it is accepted, so a second tap has nothing left to save.
        if (save(listOf(entry)) { after -> reply(phrases.saved(entry, after), null, aloud = spoken) }) draft = null
    }

    fun undo(target: String) { save(listOf(Undo(newId(), now(), target))) { stage = Stage.Reply("Removed.") } }

    private fun act(reading: Reading) {
        val current = ledger ?: return
        hindi = reading.language == "hi-IN" || reading.transcript.any { it in '\u0900'..'\u097F' }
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
            Action.Yes, Action.No, Action.Unclear ->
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
    private fun save(entries: List<Entry>, then: (Ledger) -> Unit): Boolean {
        var next = ledger ?: return false
        val fresh = mutableListOf<Entry>()
        for (entry in entries) when (val result = next.add(entry)) {
            is AddResult.Added -> { next = result.ledger; fresh += entry }
            AddResult.AlreadyThere -> Unit
            is AddResult.Refused -> { stage = Stage.Trouble("That could not be saved. Check the details and try again."); return false }
        }
        viewModelScope.launch {
            withContext(Dispatchers.IO) { store.append(fresh) }
            ledger = Ledger.replay(withContext(Dispatchers.IO) { store.all() })
            then(ledger!!)
        }
        return true
    }

    private fun start(block: suspend () -> Unit) {
        work?.cancel()
        work = viewModelScope.launch {
            try { block() } catch (e: ServerException) {
                stage = Stage.Trouble(e.message!!)
            } catch (_: IOException) {
                stage = Stage.Trouble("Voice needs the internet. You can still add this by hand.")
            } catch (_: SerializationException) {
                stage = Stage.Trouble("I did not understand the answer. Please try again.")
            }
        }
    }

    private fun roommates() = ledger?.members.orEmpty().map { it.name }

    override fun onCleared() { recorder.stop(); speaker.stop(); store.close() }

    companion object {
        fun newId(): String = UUID.randomUUID().toString()
        fun now(): Long = System.currentTimeMillis()
    }
}
