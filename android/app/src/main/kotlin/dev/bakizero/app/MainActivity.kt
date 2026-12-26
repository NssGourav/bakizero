package dev.bakizero.app

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.core.content.IntentCompat

class MainActivity : ComponentActivity() {
    private val model by viewModels<BakiViewModel>()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) receive(intent)
        setContent {
            BakiTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    val records = model.records
                    when {
                        records == null -> Unit
                        records.ledger.members.isEmpty() -> SetupScreen(model::createFlat)
                        else -> HomeScreen(records, model)
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); receive(intent) }

    /** The user may be coming back from the settings page where alerts are turned on. */
    override fun onResume() { super.onResume(); model.refreshAlerts() }

    private fun receive(intent: Intent) {
        // Reopening from the recent apps list repeats the old request, which has been dealt with.
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        intent.getStringExtra(PAYMENT)?.let(model::open)
        if (intent.action == Intent.ACTION_SEND) IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)?.let(model::share)
    }

    companion object { const val PAYMENT = "dev.bakizero.app.PAYMENT" }
}
