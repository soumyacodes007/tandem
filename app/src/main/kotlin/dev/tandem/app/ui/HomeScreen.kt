package dev.tandem.app.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.tandem.agent.Status
import dev.tandem.app.device.TandemService
import dev.tandem.app.runtime.Entry
import dev.tandem.app.runtime.Runtime
import java.text.DateFormat
import java.util.Date

@Composable
fun HomeScreen(runtime: Runtime, openModel: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val service by TandemService.running.collectAsStateWithLifecycle()
    val settings by runtime.settings.collectAsStateWithLifecycle()
    val status by runtime.overlay.status.collectAsStateWithLifecycle()
    val listening by runtime.overlay.listening.collectAsStateWithLifecycle()
    val heard by runtime.overlay.heard.collectAsStateWithLifecycle()
    val notice by runtime.notice.collectAsStateWithLifecycle()
    val log by runtime.log.all.collectAsStateWithLifecycle()

    // Permissions can change in Settings while we are away; re-read them on return.
    var refresh by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        runtime.warmUp()
        refresh++
        onPauseOrDispose { }
    }
    fun granted(permission: String) = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
    val mic = remember(refresh) { granted(Manifest.permission.RECORD_AUDIO) }
    val notifications = remember(refresh) { Build.VERSION.SDK_INT < 33 || granted(Manifest.permission.POST_NOTIFICATIONS) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { refresh++ }

    var task by rememberSaveable { mutableStateOf("") }
    var problem by remember { mutableStateOf<String?>(null) }
    val running = status is Status.Thinking || status is Status.Acting

    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
    ) {
        item {
            Text("Tell your phone what to do, and watch it happen.", style = MaterialTheme.typography.bodyLarge)
        }

        val steps = buildList {
            if (service == null) add(Step("Turn on Tandem in Accessibility", ACCESSIBILITY_HELP, "Open settings") {
                context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            })
            if (!mic) add(Step("Allow the microphone", "For talking to Tandem. Speech is recognised by your phone.", "Allow") {
                ask.launch(Manifest.permission.RECORD_AUDIO)
            })
            if (!notifications) add(Step("Allow notifications", "Shows that Tandem is listening, with a Stop button.", "Allow") {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) ask.launch(Manifest.permission.POST_NOTIFICATIONS)
            })
            if (!settings.ready) add(Step("Choose a model", "Add an API key (OpenRouter, Gemini, OpenAI) or a model on your own computer.", "Set up", openModel))
        }
        if (steps.isNotEmpty()) item { SetupCard(steps) }

        (notice ?: problem)?.let { text ->
            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                    Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(text, Modifier.weight(1f), color = MaterialTheme.colorScheme.onErrorContainer)
                        TextButton(onClick = {
                            runtime.clearNotice()
                            problem = null
                        }) { Text("OK") }
                    }
                }
            }
        }

        item {
            Card {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = task,
                        onValueChange = { task = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(if (running) "Add to the current task" else "What should Tandem do?") },
                        placeholder = { Text("Open Clock and set an alarm for 7 am") },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                        keyboardActions = KeyboardActions(onGo = {
                            problem = runtime.submit(task.trim())
                            if (problem == null) task = ""
                        }),
                        minLines = 2,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                problem = runtime.submit(task.trim())
                                if (problem == null) task = ""
                            },
                            enabled = task.isNotBlank(),
                        ) { Text(if (running) "Send" else "Run") }
                        FilledTonalButton(onClick = { problem = if (listening) null.also { runtime.stopListening() } else runtime.startListening() }) {
                            Text(if (listening) "Stop listening" else "Listen")
                        }
                        if (running) OutlinedButton(onClick = runtime::stop) { Text("Stop") }
                    }
                    StatusLine(status, listening, heard)
                }
            }
        }

        if (log.isNotEmpty()) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Activity", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    TextButton(onClick = runtime.log::clear) { Text("Clear") }
                }
            }
            items(log.asReversed(), key = { it.at.toString() + it.text.hashCode() }) { entry -> EntryRow(entry) }
        }
    }
}

private class Step(val title: String, val detail: String, val action: String, val onClick: () -> Unit)

@Composable
private fun SetupCard(steps: List<Step>) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("Set up", style = MaterialTheme.typography.titleMedium)
            for (step in steps) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(step.title, fontWeight = FontWeight.SemiBold)
                        Text(step.detail, style = MaterialTheme.typography.bodySmall)
                    }
                    FilledTonalButton(onClick = step.onClick) { Text(step.action) }
                }
            }
        }
    }
}

@Composable
private fun StatusLine(status: Status, listening: Boolean, heard: String) {
    val text = when (status) {
        Status.Idle -> when {
            heard.isNotEmpty() -> "“$heard”"
            listening -> "Listening. Say what you want done, or “stop”."
            else -> "Ready. Type a task, or tap Listen and talk."
        }
        is Status.Listening -> if (status.heard.isBlank()) "Listening. Talk to Tandem, or type below." else "“${status.heard}”"
        Status.Thinking -> "Thinking…"
        is Status.Acting -> status.what
        is Status.Finished -> status.summary
        is Status.Stopped -> status.reason
        is Status.Failed -> status.message
    }
    val color = when (status) {
        is Status.Failed -> MaterialTheme.colorScheme.error
        is Status.Finished -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Text(text, color = color, style = MaterialTheme.typography.bodyMedium)
}

@Composable
private fun EntryRow(entry: Entry) {
    val time = remember(entry.at) { DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(entry.at)) }
    val (tag, color) = when (entry.kind) {
        Entry.Kind.YOU -> "You" to MaterialTheme.colorScheme.primary
        Entry.Kind.ACTION -> "Did" to MaterialTheme.colorScheme.onSurfaceVariant
        Entry.Kind.FAILED -> "Problem" to MaterialTheme.colorScheme.error
        Entry.Kind.RESULT -> "Done" to MaterialTheme.colorScheme.tertiary
        Entry.Kind.NOTE -> "Note" to MaterialTheme.colorScheme.outline
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("$time  $tag", color = color, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 2.dp))
        Text(entry.text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
    }
}

private const val ACCESSIBILITY_HELP =
    "Lets Tandem read the screen and tap for you. Find “Tandem” under Downloaded apps. If it is greyed out: " +
        "Settings → Apps → Tandem → ⋮ → Allow restricted settings, then try again."
