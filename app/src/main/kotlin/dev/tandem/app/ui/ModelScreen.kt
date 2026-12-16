package dev.tandem.app.ui

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.tandem.app.runtime.Runtime
import dev.tandem.app.settings.AppSettings
import dev.tandem.app.settings.LIVE_PRESETS
import dev.tandem.llm.ChatCompletionsModel
import dev.tandem.llm.Provider
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Which model Tandem uses, the key, and how it behaves. Changes apply from the next task. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ModelScreen(runtime: Runtime, done: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val saved by runtime.settings.collectAsStateWithLifecycle()
    var draft by remember { mutableStateOf(saved) }
    LaunchedEffect(saved) { if (draft == AppSettings()) draft = saved }
    var showKey by remember { mutableStateOf(false) }
    var check by remember { mutableStateOf<String?>(null) }
    var checking by remember { mutableStateOf(false) }
    var liveCheck by remember { mutableStateOf<String?>(null) }
    var menu by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    Column(
        modifier = modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            "Tandem sends your request, the on-screen text and a screenshot to this model. Any API that speaks the OpenAI chat format works.",
            style = MaterialTheme.typography.bodyMedium,
        )

        ExposedDropdownMenuBox(expanded = menu, onExpandedChange = { menu = it }) {
            OutlinedTextField(
                value = draft.provider.title,
                onValueChange = {},
                readOnly = true,
                label = { Text("Provider") },
                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = menu) },
                modifier = Modifier.fillMaxWidth().menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
            )
            ExposedDropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                for (p in Provider.entries) {
                    DropdownMenuItem(text = { Text(p.title) }, onClick = {
                        draft = draft.copy(provider = p, baseUrl = p.baseUrl, model = p.defaultModel)
                        menu = false
                        check = null
                    })
                }
            }
        }

        OutlinedTextField(
            value = draft.baseUrl,
            onValueChange = { draft = draft.copy(baseUrl = it) },
            label = { Text("Address") },
            supportingText = {
                when {
                    draft.insecure -> Text("Plain http outside your own network sends the key and screenshots unencrypted. Use https.", color = MaterialTheme.colorScheme.error)
                    !draft.provider.needsKey -> Text("Your computer's address on the same Wi-Fi, e.g. http://192.168.1.10:11434/v1")
                }
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = draft.model,
            onValueChange = { draft = draft.copy(model = it) },
            label = { Text("Model") },
            isError = draft.modelIsRealtime,
            supportingText = {
                if (draft.modelIsRealtime) {
                    Text("This is a realtime voice model: it only works in Conversation mode below. Use a normal model here, e.g. google/gemini-3.5-flash-lite.", color = MaterialTheme.colorScheme.error)
                } else {
                    Text("Needs a model that understands images.")
                }
            },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = draft.apiKey,
            onValueChange = { draft = draft.copy(apiKey = it.trim()) },
            label = { Text(if (draft.provider.needsKey) "API key" else "API key (optional)") },
            singleLine = true,
            visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = { TextButton(onClick = { showKey = !showKey }) { Text(if (showKey) "Hide" else "Show") } },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            modifier = Modifier.fillMaxWidth(),
        )
        draft.provider.keyUrl?.let { url ->
            TextButton(onClick = { context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri())) }) { Text("Get a ${draft.provider.title} key") }
        }
        Text("The key is encrypted on this phone and sent only to the address above.", style = MaterialTheme.typography.bodySmall)

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = {
                runtime.update { draft }
                done()
            }) { Text("Save") }
            OutlinedButton(
                enabled = !checking && draft.ready,
                onClick = {
                    checking = true
                    check = "Checking…"
                    scope.launch {
                        check = runCatching { "Works. The model replied: " + ChatCompletionsModel(draft.endpoint()).check().take(80) }
                            .getOrElse { "Problem: ${it.message}" }
                        checking = false
                    }
                },
            ) { Text("Test connection") }
        }
        check?.let { Text(it, color = if (it.startsWith("Problem")) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary) }

        HorizontalDivider()
        Text("Conversation mode", style = MaterialTheme.typography.titleMedium)
        Toggle(
            "Talk with a realtime voice model",
            "Listen opens a live voice session (Gemini Live, GPT-Realtime): you speak, it sees the screen and acts. Turn on to set up its key.",
            draft.liveEnabled,
        ) { draft = draft.copy(liveEnabled = it) }
        if (draft.liveEnabled) {
            Text("Service", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((title, url, model) in LIVE_PRESETS) {
                    FilterChip(
                        selected = draft.liveUrl == url,
                        onClick = {
                            draft = draft.copy(liveUrl = url, liveModel = model, liveVoice = "")
                            liveCheck = null
                        },
                        label = { Text(title) },
                    )
                }
            }
            val service = draft.liveService
            OutlinedTextField(
                value = draft.liveApiKey,
                onValueChange = {
                    draft = draft.copy(liveApiKey = it.trim())
                    liveCheck = null
                },
                label = { Text("Voice key: ${service.keyName}") },
                placeholder = { if (draft.liveSharesMainKey && draft.apiKey.isNotBlank()) Text("Same as the key above") else Text(service.keyHint) },
                isError = draft.liveKeyMissing,
                supportingText = {
                    when {
                        draft.liveKeyMissing -> Text(
                            "Paste your ${service.keyName} here." + if (!draft.liveSharesMainKey) " The key above is for ${draft.provider.title}, a different service." else "",
                            color = MaterialTheme.colorScheme.error,
                        )
                        draft.liveApiKey.isBlank() -> Text("Empty: uses the ${draft.provider.title} key above.")
                        else -> Text("Saved encrypted on this phone.")
                    }
                },
                singleLine = true,
                visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = { TextButton(onClick = { showKey = !showKey }) { Text(if (showKey) "Hide" else "Show") } },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth(),
            )
            service.keyUrl?.let { url ->
                TextButton(onClick = { context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri())) }) { Text("Get your ${service.keyName}") }
            }
            OutlinedTextField(
                value = draft.liveModel,
                onValueChange = { draft = draft.copy(liveModel = it.trim()) },
                label = { Text("Voice model") },
                supportingText = { Text("Gemini: gemini-4-live (fastest) or gemini-3.8-live. OpenRouter: google/gemini-3.8-live. OpenAI: gpt-realtime-2.1") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = draft.liveVoice,
                onValueChange = { draft = draft.copy(liveVoice = it.trim()) },
                label = { Text("Voice (optional)") },
                supportingText = { Text("Only matters with Talk back on. Gemini: e.g. Puck, Kore, Charon.") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = draft.liveUrl,
                onValueChange = { draft = draft.copy(liveUrl = it.trim()) },
                label = { Text("Address (set by the service above)") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedButton(
                enabled = liveCheck != "Connecting…" && !draft.liveKeyMissing,
                onClick = {
                    liveCheck = "Connecting…"
                    scope.launch { liveCheck = checkRealtime(draft) }
                },
            ) { Text("Test voice connection") }
            liveCheck?.let { Text(it, color = if (it.startsWith("Problem")) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary) }
        }

        HorizontalDivider()
        Text("Behaviour", style = MaterialTheme.typography.titleMedium)
        Toggle(
            "Talk back",
            "Off: Tandem just does the task quietly and shows short captions. On: it reads answers aloud and, in conversation mode, talks with you.",
            draft.talkBack,
        ) { draft = draft.copy(talkBack = it) }
        Toggle(
            "Fast replies",
            "Asks the model to skip long thinking, so it answers sooner. Turn off if it makes mistakes on hard tasks.",
            draft.fastReplies,
        ) { draft = draft.copy(fastReplies = it) }
        Text("Screenshots", style = MaterialTheme.typography.bodyLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((mode, title) in listOf(
                dev.tandem.agent.ScreenshotPolicy.AUTO to "When needed",
                dev.tandem.agent.ScreenshotPolicy.ALWAYS to "Always",
                dev.tandem.agent.ScreenshotPolicy.NEVER to "Never",
            )) {
                FilterChip(selected = draft.screenshots == mode, onClick = { draft = draft.copy(screenshots = mode) }, label = { Text(title) })
            }
        }
        Text(
            when (draft.screenshots) {
                dev.tandem.agent.ScreenshotPolicy.AUTO -> "Fastest: the on-screen text is usually enough; a screenshot goes along when it is not."
                dev.tandem.agent.ScreenshotPolicy.ALWAYS -> "Every step sends a screenshot: slower and costs more, sometimes more accurate."
                dev.tandem.agent.ScreenshotPolicy.NEVER -> "Only the on-screen text is sent: most private, can miss things in games and web pages."
            },
            style = MaterialTheme.typography.bodySmall,
        )
        Text("Ask before risky steps", style = MaterialTheme.typography.bodyLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((level, title) in listOf(
                dev.tandem.agent.AskLevel.NEVER to "Never",
                dev.tandem.agent.AskLevel.PAYMENTS to "Payments only",
                dev.tandem.agent.AskLevel.ALL to "Send, pay & delete",
            )) {
                FilterChip(selected = draft.askLevel == level, onClick = { draft = draft.copy(askLevel = level) }, label = { Text(title) })
            }
        }
        Text(
            when (draft.askLevel) {
                dev.tandem.agent.AskLevel.NEVER -> "Tandem just does what you asked, with no pauses. It still never types passwords."
                dev.tandem.agent.AskLevel.PAYMENTS -> "Sending, posting and deleting just happen. Paying, buying and wiping data get a short countdown you can cancel."
                dev.tandem.agent.AskLevel.ALL -> "Sending, posting, deleting and paying all get a short countdown you can cancel."
            },
            style = MaterialTheme.typography.bodySmall,
        )
        if (draft.askLevel != dev.tandem.agent.AskLevel.NEVER) {
            Text("Countdown: ${draft.confirmSeconds} s")
            Slider(
                value = draft.confirmSeconds.toFloat(),
                onValueChange = { draft = draft.copy(confirmSeconds = it.roundToInt()) },
                valueRange = 2f..10f,
                steps = 7,
            )
        }
        Text("Most steps per task: ${draft.maxSteps}")
        Slider(
            value = draft.maxSteps.toFloat(),
            onValueChange = { draft = draft.copy(maxSteps = it.roundToInt()) },
            valueRange = 5f..60f,
        )
    }
}

@Composable
private fun Toggle(title: String, detail: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title)
            Text(detail, style = MaterialTheme.typography.bodySmall)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

/** Opens a realtime session, waits for it to be configured, and closes it again. */
private suspend fun checkRealtime(settings: AppSettings): String {
    val result = kotlinx.coroutines.CompletableDeferred<String>()
    val client = dev.tandem.llm.LiveChannel.open(
        settings.realtime("Connection check. Say nothing.", emptyList(), inputRate = dev.tandem.llm.LiveChannel.inputRate(settings.liveUrl, 24_000)),
        object : dev.tandem.llm.RealtimeListener {
            override fun onReady() { result.complete("Works. The voice model is ready.") }
            override fun onError(message: String, fatal: Boolean) { result.complete("Problem: $message") }
            override fun onClosed(reason: String?) { result.complete("Problem: closed${reason?.let { " ($it)" } ?: ""}") }
        },
    )
    client.connect()
    return try {
        kotlinx.coroutines.withTimeoutOrNull(12_000) { result.await() } ?: "Problem: no answer within 12 seconds"
    } finally {
        client.close()
    }
}
