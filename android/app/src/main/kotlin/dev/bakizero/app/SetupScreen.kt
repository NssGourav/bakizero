package dev.bakizero.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp

private const val MOST_ROOMMATES = 15

@Composable
fun SetupScreen(onDone: (List<String>) -> Unit) {
    var names by rememberSaveable { mutableStateOf(listOf("", "")) }
    val filled = names.map { it.trim() }.filter { it.isNotEmpty() }
    fun repeated(name: String) = name.isNotBlank() &&
        (name.trim().equals("me", true) || filled.count { it.equals(name.trim(), true) } > 1)
    val ready = filled.isNotEmpty() && names.none(::repeated)

    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 24.dp)) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Spacer(Modifier.height(40.dp))
            Text("Who do you live with?", style = MaterialTheme.typography.headlineSmall)
            Text(
                "Use the names you say out loud. Your roommates don't need the app, and this list stays on your phone apart from the names, which help Sarvam hear them correctly.",
                style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(4.dp))
            names.forEachIndexed { i, name ->
                OutlinedTextField(
                    value = name,
                    onValueChange = { typed -> names = names.toMutableList().also { it[i] = typed.take(40) } },
                    label = { Text("Roommate ${i + 1}") },
                    singleLine = true,
                    isError = repeated(name),
                    supportingText = if (repeated(name)) ({ Text("Use a different name for each person") }) else null,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Next),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (names.size < MOST_ROOMMATES) TextButton(onClick = { names = names + "" }) { Text("Add another") }
        }
        Button(onClick = { onDone(filled) }, enabled = ready, modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp).heightIn(min = 52.dp)) {
            Text("Open the book")
        }
    }
}
