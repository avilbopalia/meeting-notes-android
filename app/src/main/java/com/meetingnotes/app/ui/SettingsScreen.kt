package com.meetingnotes.app.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.meetingnotes.app.data.AppFontFamily
import com.meetingnotes.app.data.EnginePref
import com.meetingnotes.app.data.FontScale
import com.meetingnotes.app.data.LlmProvider
import com.meetingnotes.app.data.MinutesTemplate
import com.meetingnotes.app.data.ThemeMode
import com.meetingnotes.app.stt.SttModel
import com.meetingnotes.app.util.BatteryExemption
import com.meetingnotes.app.util.UrlValidator
import java.util.Locale

private data class EndpointPreset(
    val label: String,
    val baseUrl: String,
    val model: String,
)

private val ENDPOINT_PRESETS = listOf(
    EndpointPreset("OpenCode Go", "https://opencode.ai/zen/go/v1", "deepseek-v4.1-flash"),
    EndpointPreset("OpenAI", "https://api.openai.com/v1", "gpt-4o-mini"),
    EndpointPreset("OpenRouter", "https://openrouter.ai/api/v1", "openai/gpt-4o-mini"),
    EndpointPreset("Local", "http://127.0.0.1:11434/v1", "llama3.2"),
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(viewModel: AppViewModel) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val apiKeyState by viewModel.apiKeyState.collectAsStateWithLifecycle()
    val apiKeyEncrypted by viewModel.apiKeyEncrypted.collectAsStateWithLifecycle()
    val modelStates by viewModel.modelStates.collectAsStateWithLifecycle()
    val diarisationReady by viewModel.diarisationReady.collectAsStateWithLifecycle()
    val diarisationCorrupt by viewModel.diarisationCorrupt.collectAsStateWithLifecycle()
    val downloadProgress by viewModel.downloadProgress.collectAsStateWithLifecycle()
    val downloadLabel by viewModel.downloadLabel.collectAsStateWithLifecycle()
    val downloadTarget by viewModel.downloadTarget.collectAsStateWithLifecycle()
    val testResult by viewModel.testResult.collectAsStateWithLifecycle()
    val testRunning by viewModel.testRunning.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme

    var apiKey by remember { mutableStateOf(apiKeyState) }
    var lastSyncedApiKey by remember { mutableStateOf(apiKeyState) }
    LaunchedEffect(apiKeyState) {
        if (apiKey == lastSyncedApiKey) {
            apiKey = apiKeyState
        }
        lastSyncedApiKey = apiKeyState
    }

    var keyVisible by remember { mutableStateOf(false) }

    var baseUrl by remember { mutableStateOf(settings.baseUrl) }
    var lastSyncedBaseUrl by remember { mutableStateOf(settings.baseUrl) }
    LaunchedEffect(settings.baseUrl) {
        if (baseUrl == lastSyncedBaseUrl) {
            baseUrl = settings.baseUrl
        }
        lastSyncedBaseUrl = settings.baseUrl
    }
    var baseUrlError by remember { mutableStateOf<String?>(null) }

    var model by remember { mutableStateOf(settings.model) }
    var lastSyncedModel by remember { mutableStateOf(settings.model) }
    LaunchedEffect(settings.model) {
        if (model == lastSyncedModel) {
            model = settings.model
        }
        lastSyncedModel = settings.model
    }

    var customPrompt by remember { mutableStateOf(settings.customPromptInstruction) }
    var lastSyncedCustomPrompt by remember { mutableStateOf(settings.customPromptInstruction) }
    LaunchedEffect(settings.customPromptInstruction) {
        if (customPrompt == lastSyncedCustomPrompt) {
            customPrompt = settings.customPromptInstruction
        }
        lastSyncedCustomPrompt = settings.customPromptInstruction
    }

    var sttLanguageTag by remember { mutableStateOf(settings.sttLanguageTag) }
    var lastSyncedLanguageTag by remember { mutableStateOf(settings.sttLanguageTag) }
    LaunchedEffect(settings.sttLanguageTag) {
        if (sttLanguageTag == lastSyncedLanguageTag) {
            sttLanguageTag = settings.sttLanguageTag
        }
        lastSyncedLanguageTag = settings.sttLanguageTag
    }

    var confirmRepairStt by remember { mutableStateOf<SttModel?>(null) }
    var confirmRepairDiarisation by remember { mutableStateOf(false) }

    // Editing endpoint fields invalidates a previous connection test result.
    LaunchedEffect(baseUrl, model, apiKey) { viewModel.clearTestResult() }

    var overlayGranted by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
    var batteryExempt by remember { mutableStateOf(BatteryExemption.isExempt(context)) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                overlayGranted = Settings.canDrawOverlays(context)
                batteryExempt = BatteryExemption.isExempt(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    @Composable
    fun GroupCard(content: @Composable () -> Unit) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = colors.surface),
            border = BorderStroke(1.dp, colors.outlineVariant),
        ) { content() }
    }

    Box(Modifier.fillMaxSize()) {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp),
    ) {
        Spacer(Modifier.height(10.dp))

        // ---- Appearance ----
        SectionHeader("Appearance")
        GroupCard {
            Column(Modifier.padding(14.dp)) {
                Text("Theme", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(6.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ThemeMode.entries.forEach { mode ->
                        FilterChip(
                            selected = settings.themeMode == mode,
                            onClick = { viewModel.setThemeMode(mode) },
                            label = { Text(mode.label) },
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                Text("Text size", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(6.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FontScale.entries.forEach { scale ->
                        FilterChip(
                            selected = settings.fontScale == scale,
                            onClick = { viewModel.setFontScale(scale) },
                            label = { Text(scale.label) },
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                Text("Font", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppFontFamily.entries.forEach { family ->
                        FilterChip(
                            selected = settings.fontFamily == family,
                            onClick = { viewModel.setFontFamily(family) },
                            label = { Text(family.label) },
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    "Preview — live transcript & minutes text",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Spacer(Modifier.height(20.dp))

        // ---- Speech recognition ----
        SectionHeader("Speech recognition")
        GroupCard {
            Column {
                RadioRow(
                    title = "Auto",
                    subtitle = "Sherpa offline when downloaded, else Android recognizer",
                    selected = settings.enginePref == EnginePref.AUTO,
                ) { viewModel.setEnginePref(EnginePref.AUTO) }
                CardDivider()
                RadioRow(
                    title = "Sherpa offline",
                    subtitle = "On-device streaming · screen-off recording with audio",
                    selected = settings.enginePref == EnginePref.SHERPA,
                ) { viewModel.setEnginePref(EnginePref.SHERPA) }
                CardDivider()
                RadioRow(
                    title = "Android recognizer",
                    subtitle = "Phone's built-in speech service · text-only",
                    selected = settings.enginePref == EnginePref.ANDROID,
                ) { viewModel.setEnginePref(EnginePref.ANDROID) }
                CardDivider()
                Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = sttLanguageTag,
                            onValueChange = { sttLanguageTag = it },
                            modifier = Modifier.weight(1f),
                            label = { Text("Speech & TTS language tag") },
                            placeholder = { Text("Blank = device default (${Locale.getDefault().toLanguageTag()})") },
                            supportingText = {
                                Text("BCP-47 tag (e.g. en-US, ko-KR, de-DE) for Android recognizer & spoken answers. Leave blank for device default.")
                            },
                            singleLine = true,
                            shape = RoundedCornerShape(16.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        TextButton(
                            onClick = {
                                val normalized = sttLanguageTag.trim()
                                sttLanguageTag = normalized
                                lastSyncedLanguageTag = normalized
                                viewModel.setSttLanguageTag(normalized)
                            },
                            enabled = sttLanguageTag.trim() != settings.sttLanguageTag,
                        ) { Text("Save") }
                    }
                }
                CardDivider()
                SttModel.entries.forEachIndexed { idx, sttModel ->
                    val ready = modelStates[sttModel] == true
                    RadioRow(
                        title = sttModel.label,
                        subtitle = sttModel.sizeLabel,
                        selected = settings.sttModel == sttModel,
                        trailing = {
                            StatusPill(
                                if (ready) "Ready" else "Not downloaded",
                                if (ready) PillKind.SUCCESS else PillKind.NEUTRAL,
                            )
                        },
                    ) { viewModel.setSttModel(sttModel) }
                    if (idx < SttModel.entries.lastIndex) CardDivider()
                }
                val selectedModel = settings.sttModel
                val selectedDownloaded = modelStates[selectedModel] == true
                val modelIsCorrupt = remember(selectedModel, selectedDownloaded, downloadProgress) {
                    viewModel.modelCorrupt(selectedModel)
                }
                if (modelIsCorrupt) {
                    Column(Modifier.padding(horizontal = 14.dp, vertical = 4.dp)) {
                        Text(
                            "Model files are incomplete or damaged at their exact expected sizes.\n" +
                                "Repair deletes them and downloads a fresh copy.",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.error,
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(
                            onClick = { confirmRepairStt = selectedModel },
                            enabled = downloadProgress == null,
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Repair model (re-download)") }
                        Spacer(Modifier.height(10.dp))
                    }
                }
                if (!selectedDownloaded || (downloadProgress != null && downloadTarget == DownloadTarget.STT)) {
                    Column(Modifier.padding(horizontal = 14.dp, vertical = 4.dp)) {
                        if (!selectedDownloaded) {
                            Button(
                                onClick = { viewModel.downloadModel(selectedModel) },
                                enabled = downloadProgress == null,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Icon(Icons.Filled.Download, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text("Download ${selectedModel.label} (${selectedModel.sizeLabel})")
                            }
                        }
                        if (downloadProgress != null && downloadTarget == DownloadTarget.STT) {
                            Spacer(Modifier.height(12.dp))
                            LinearProgressIndicator(
                                progress = { downloadProgress ?: 0f },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Spacer(Modifier.height(6.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    "${((downloadProgress ?: 0f) * 100).toInt()}% \u00b7 ${downloadLabel ?: ""}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.onSurfaceVariant,
                                    modifier = Modifier.weight(1f),
                                )
                                OutlinedButton(onClick = { viewModel.cancelDownload() }) {
                                    Text("Cancel")
                                }
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                    }
                }
                CardDivider()
                SettingsRow(
                    icon = if (diarisationReady) Icons.Filled.Check else Icons.Filled.Download,
                    title = "Speaker identification",
                    subtitle = "Labels who spoke after recording \u00b7 ~28 MB \u00b7 WAV & M4A meetings",
                ) {
                    StatusPill(
                        when {
                            diarisationReady -> "Ready"
                            diarisationCorrupt -> "Needs repair"
                            else -> "Not downloaded"
                        },
                        when {
                            diarisationReady -> PillKind.SUCCESS
                            diarisationCorrupt -> PillKind.ERROR
                            else -> PillKind.NEUTRAL
                        },
                    )
                }
                if (diarisationCorrupt) {
                    Column(Modifier.padding(horizontal = 14.dp, vertical = 4.dp)) {
                        Text(
                            "Speaker-identification model files are incomplete or damaged.\n" +
                                "Repair deletes them and downloads a fresh ~28 MB copy.",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.error,
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(
                            onClick = { confirmRepairDiarisation = true },
                            enabled = downloadProgress == null,
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Repair (~28 MB)") }
                        Spacer(Modifier.height(10.dp))
                    }
                }
                if (!diarisationReady || (downloadProgress != null && downloadTarget == DownloadTarget.DIARISATION)) {
                    Column(Modifier.padding(horizontal = 14.dp, vertical = 4.dp)) {
                        if (!diarisationReady && !diarisationCorrupt) {
                            OutlinedButton(
                                onClick = { viewModel.downloadDiarisation() },
                                enabled = downloadProgress == null,
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text("Download speaker models (~28 MB)") }
                        }
                        if (downloadProgress != null && downloadTarget == DownloadTarget.DIARISATION) {
                            Spacer(Modifier.height(12.dp))
                            LinearProgressIndicator(
                                progress = { downloadProgress ?: 0f },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Spacer(Modifier.height(6.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    "${((downloadProgress ?: 0f) * 100).toInt()}% \u00b7 ${downloadLabel ?: ""}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.onSurfaceVariant,
                                    modifier = Modifier.weight(1f),
                                )
                                OutlinedButton(onClick = { viewModel.cancelDownload() }) {
                                    Text("Cancel")
                                }
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                    }
                }
            }
        }

        Spacer(Modifier.height(20.dp))

        // ---- Minutes AI ----
        SectionHeader("Minutes AI")
        GroupCard {
            Column {
                RadioRow(
                    title = "Cloud API (OpenCode-compatible)",
                    subtitle = "Best-quality minutes · needs internet\nDefault endpoint: OpenCode Go",
                    selected = settings.provider == LlmProvider.OPENCODE_GO,
                ) { viewModel.setProvider(LlmProvider.OPENCODE_GO) }
                CardDivider()
                RadioRow(
                    title = "On-device LLM",
                    subtitle = "Not available yet — cloud provider above is used",
                    selected = settings.provider == LlmProvider.LOCAL,
                    enabled = false,
                    trailing = { StatusPill("Soon", PillKind.INFO) },
                ) { viewModel.setProvider(LlmProvider.LOCAL) }

                if (settings.provider == LlmProvider.LOCAL) {
                    Text(
                        "The on-device LiteRT-LM engine plugs into the same interface; its model-download " +
                            "flow lands in the next update. Use the cloud provider for minutes now.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    )
                } else {
                    Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .toggleable(
                                    value = settings.webSearchEnabled,
                                    role = Role.Switch,
                                    onValueChange = viewModel::setWebSearchEnabled,
                                )
                                .semantics(mergeDescendants = true) {},
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                Icons.Filled.Language, contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.size(20.dp),
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text("Web research (DuckDuckGo)", style = MaterialTheme.typography.titleSmall)
                                Text(
                                    "Free search grounding for Galadriel\u2019s answers",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Switch(
                                checked = settings.webSearchEnabled,
                                onCheckedChange = null,
                            )
                        }
                        Spacer(Modifier.height(12.dp))
                        Text("Minutes template", style = MaterialTheme.typography.titleSmall)
                        Spacer(Modifier.height(6.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            MinutesTemplate.entries.forEach { template ->
                                FilterChip(
                                    selected = settings.minutesTemplate == template,
                                    onClick = { viewModel.setMinutesTemplate(template) },
                                    label = { Text(template.label) },
                                )
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(
                            value = customPrompt,
                            onValueChange = { customPrompt = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("Custom prompt instruction (optional)") },
                            placeholder = { Text("e.g. Highlight security risks and owner deadlines first") },
                            supportingText = {
                                Text("Appended to the system prompt when writing final minutes.")
                            },
                            minLines = 2,
                            maxLines = 4,
                            shape = RoundedCornerShape(16.dp),
                        )
                        Spacer(Modifier.height(12.dp))
                        Text("Provider presets", style = MaterialTheme.typography.titleSmall)
                        Spacer(Modifier.height(6.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            val normalizedInput = baseUrl.trim().trimEnd('/')
                            ENDPOINT_PRESETS.forEach { preset ->
                                FilterChip(
                                    selected = normalizedInput.equals(preset.baseUrl, ignoreCase = true),
                                    onClick = {
                                        baseUrl = preset.baseUrl
                                        model = preset.model
                                        baseUrlError = null
                                    },
                                    label = { Text(preset.label) },
                                )
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text("Key storage:", style = MaterialTheme.typography.labelMedium)
                            StatusPill(
                                if (apiKeyEncrypted) "Encrypted" else "Unencrypted fallback",
                                if (apiKeyEncrypted) PillKind.SUCCESS else PillKind.ERROR,
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        OutlinedTextField(
                            value = apiKey,
                            onValueChange = { apiKey = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("API key") },
                            placeholder = { Text("sk-… (OpenCode Go key)") },
                            supportingText = {
                                Text(
                                    if (apiKeyEncrypted) {
                                        "Encrypted with Android Keystore on this device — never sent anywhere except your chosen endpoint."
                                    } else {
                                        "Unencrypted fallback active because Android Keystore encryption failed on this device — stored in app-private preferences only."
                                    }
                                )
                            },
                            singleLine = true,
                            shape = RoundedCornerShape(16.dp),
                            visualTransformation = if (keyVisible) VisualTransformation.None
                            else PasswordVisualTransformation(),
                            trailingIcon = {
                                IconButton(onClick = { keyVisible = !keyVisible }) {
                                    Icon(
                                        if (keyVisible) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                        contentDescription = if (keyVisible) "hide key" else "show key",
                                    )
                                }
                            },
                        )
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(
                            value = baseUrl,
                            onValueChange = {
                                baseUrl = it
                                baseUrlError = null
                            },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("Base URL") },
                            isError = baseUrlError != null,
                            supportingText = baseUrlError?.let { err -> { Text(err) } },
                            singleLine = true,
                            shape = RoundedCornerShape(16.dp),
                        )
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(
                            value = model,
                            onValueChange = { model = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("Model") },
                            singleLine = true,
                            shape = RoundedCornerShape(16.dp),
                        )
                        Spacer(Modifier.height(14.dp))
                        Row {
                            Button(onClick = {
                                val normalized = UrlValidator.normalizeBaseUrl(baseUrl)
                                normalized.fold(
                                    onSuccess = { validUrl ->
                                        baseUrlError = null
                                        baseUrl = validUrl
                                        lastSyncedBaseUrl = validUrl
                                        val cleanModel = model.trim()
                                        model = cleanModel
                                        lastSyncedModel = cleanModel
                                        val cleanPrompt = customPrompt.trim()
                                        customPrompt = cleanPrompt
                                        lastSyncedCustomPrompt = cleanPrompt
                                        val cleanKey = apiKey.trim()
                                        apiKey = cleanKey
                                        lastSyncedApiKey = cleanKey
                                        viewModel.saveApiKey(cleanKey)
                                        viewModel.saveBaseUrl(validUrl)
                                        viewModel.saveModel(cleanModel)
                                        viewModel.setCustomPromptInstruction(cleanPrompt)
                                    },
                                    onFailure = { err ->
                                        baseUrlError = err.message ?: "Enter a valid HTTPS base URL"
                                    },
                                )
                            }) { Text("Save") }
                            Spacer(Modifier.width(8.dp))
                            OutlinedButton(
                                onClick = {
                                    val normalized = UrlValidator.normalizeBaseUrl(baseUrl)
                                    normalized.fold(
                                        onSuccess = { validUrl ->
                                            baseUrlError = null
                                            baseUrl = validUrl
                                            lastSyncedBaseUrl = validUrl
                                            val cleanModel = model.trim()
                                            model = cleanModel
                                            lastSyncedModel = cleanModel
                                            val cleanPrompt = customPrompt.trim()
                                            customPrompt = cleanPrompt
                                            lastSyncedCustomPrompt = cleanPrompt
                                            val cleanKey = apiKey.trim()
                                            apiKey = cleanKey
                                            lastSyncedApiKey = cleanKey
                                            viewModel.setCustomPromptInstruction(cleanPrompt)
                                            viewModel.saveEndpointAndTest(validUrl, cleanModel, cleanKey)
                                        },
                                        onFailure = { err ->
                                            baseUrlError = err.message ?: "Enter a valid HTTPS base URL"
                                        },
                                    )
                                },
                                enabled = !testRunning,
                            ) { Text(if (testRunning) "Testing…" else "Test connection") }
                        }
                        val result = testResult
                        if (result != null) {
                            val ok = result.startsWith("Connected")
                            val connecting = result.startsWith("Connecting")
                            Spacer(Modifier.height(12.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    when {
                                        connecting -> Icons.Filled.Info
                                        ok -> Icons.Filled.Check
                                        else -> Icons.Filled.ErrorOutline
                                    },
                                    contentDescription = null,
                                    tint = when {
                                        connecting -> colors.primary
                                        ok -> colors.secondary
                                        else -> colors.error
                                    },
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    result,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (ok || connecting) colors.onSurface else colors.error,
                                )
                            }
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(20.dp))

        // ---- Recording ----
        SectionHeader("Recording")
        GroupCard {
            Column {
                SettingsRow(
                    icon = Icons.Filled.AutoAwesome,
                    title = "Galadriel (live participant)",
                    subtitle = "Key points & answers as the conversation happens",
                    toggleChecked = settings.participantEnabled,
                    onToggle = viewModel::setParticipantEnabled,
                ) {
                    Switch(
                        checked = settings.participantEnabled,
                        onCheckedChange = null,
                    )
                }
                CardDivider()
                SettingsRow(
                    icon = Icons.AutoMirrored.Filled.VolumeUp,
                    title = "Speak answers aloud",
                    subtitle = "Text-to-speech for AI answers (the mic may hear it)",
                    toggleChecked = settings.ttsEnabled,
                    onToggle = viewModel::setTtsEnabled,
                ) {
                    Switch(
                        checked = settings.ttsEnabled,
                        onCheckedChange = null,
                    )
                }
                CardDivider()
                SettingsRow(
                    icon = Icons.Filled.Layers,
                    title = "Floating overlay",
                    subtitle = if (overlayGranted)
                        "Live AI feed over other apps while recording"
                    else "Tap to allow display over other apps",
                    onClick = {
                        if (!overlayGranted) {
                            runCatching {
                                context.startActivity(
                                    Intent(
                                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                        Uri.parse("package:${context.packageName}"),
                                    )
                                )
                            }
                        } else {
                            viewModel.setOverlayEnabled(!settings.overlayEnabled)
                        }
                    },
                ) {
                    when {
                        !overlayGranted -> StatusPill("Needs permission", PillKind.ERROR)
                        settings.overlayEnabled -> StatusPill("On", PillKind.SUCCESS)
                        else -> StatusPill("Off", PillKind.NEUTRAL)
                    }
                }
                CardDivider()
                SettingsRow(
                    icon = Icons.Filled.Call,
                    title = "Call & media audio",
                    subtitle = "With headphones on: also capture voices played through this device (online calls, videos) mixed with the mic \u00b7 permission prompt per recording",
                    toggleChecked = settings.playbackCaptureEnabled,
                    onToggle = viewModel::setPlaybackCaptureEnabled,
                ) {
                    Switch(
                        checked = settings.playbackCaptureEnabled,
                        onCheckedChange = null,
                    )
                }
            }
        }

        Spacer(Modifier.height(20.dp))

        // ---- Import & reliability ----
        SectionHeader("Reliability")
        GroupCard {
            Column {
                SettingsRow(
                    icon = Icons.Filled.PowerSettingsNew,
                    title = "Battery optimisation",
                    subtitle = when {
                        batteryExempt -> "Exempted — battery saver won't stop recordings"
                        android.os.Build.MANUFACTURER.equals("samsung", ignoreCase = true) ->
                            "Tap: App info → Battery → Unrestricted"
                        else -> "Allow unrestricted battery use so recordings survive"
                    },
                    onClick = { BatteryExemption.open(context) },
                ) {
                    StatusPill(
                        if (batteryExempt) "Exempted" else "Set up",
                        if (batteryExempt) PillKind.SUCCESS else PillKind.NEUTRAL,
                    )
                }
            }
        }

        Spacer(Modifier.height(22.dp))
        Column(
            Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            IconMedallion(Icons.Filled.Mic, iconSize = 20.dp)
            Spacer(Modifier.height(8.dp))
            Text(
                "Meeting Notes ${com.meetingnotes.app.BuildConfig.VERSION_NAME}",
                style = MaterialTheme.typography.labelLarge,
            )
            Text(
                "Offline speech · your choice of cloud or on-device minutes",
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(28.dp))
    }
        val currentMessage = message
        if (currentMessage != null) {
            Surface(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                shape = RoundedCornerShape(16.dp),
                color = colors.primaryContainer,
                contentColor = colors.onPrimaryContainer,
                tonalElevation = 6.dp,
                shadowElevation = 6.dp,
            ) {
                Row(
                    modifier = Modifier.padding(start = 14.dp, top = 4.dp, bottom = 4.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        currentMessage,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(
                        onClick = { viewModel.clearMessage() },
                        modifier = Modifier.size(48.dp),
                    ) {
                        Icon(Icons.Filled.Close, contentDescription = "Dismiss message")
                    }
                }
            }
        }
    }

    confirmRepairStt?.let { targetModel ->
        AlertDialog(
            onDismissRequest = { confirmRepairStt = null },
            title = { Text("Repair ${targetModel.label}?") },
            text = {
                Text(
                    "This deletes the existing local model files and re-downloads ${targetModel.sizeLabel}."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmRepairStt = null
                    viewModel.repairModel(targetModel)
                }) { Text("Repair") }
            },
            dismissButton = {
                TextButton(onClick = { confirmRepairStt = null }) { Text("Cancel") }
            },
        )
    }

    if (confirmRepairDiarisation) {
        AlertDialog(
            onDismissRequest = { confirmRepairDiarisation = false },
            title = { Text("Repair speaker identification?") },
            text = {
                Text("This deletes the incomplete speaker models and re-downloads ~28 MB.")
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmRepairDiarisation = false
                    viewModel.repairDiarisation()
                }) { Text("Repair") }
            },
            dismissButton = {
                TextButton(onClick = { confirmRepairDiarisation = false }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun CardDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(start = 68.dp),
        color = MaterialTheme.colorScheme.outlineVariant,
    )
}

@Composable
private fun RadioRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    enabled: Boolean = true,
    trailing: @Composable (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(selected = selected, enabled = enabled, onClick = onClick, role = Role.RadioButton)
            .padding(horizontal = 8.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null, enabled = enabled)
        Spacer(Modifier.width(6.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (trailing != null) {
            Spacer(Modifier.width(8.dp))
            trailing()
        }
    }
}
