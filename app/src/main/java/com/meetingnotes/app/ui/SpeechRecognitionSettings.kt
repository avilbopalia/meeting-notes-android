package com.meetingnotes.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.meetingnotes.app.data.EnginePref
import com.meetingnotes.app.stt.SttModel
import java.util.Locale

internal data class SttModelGuide(
    val language: String,
    val size: String,
    val speedAccuracy: String,
    val bestFor: String,
    val recommended: Boolean = false,
)

internal fun sttModelGuide(model: SttModel): SttModelGuide = when (model) {
    SttModel.ZIPFORMER -> SttModelGuide(
        language = "English",
        size = "~66 MB",
        speedAccuracy = "Fast streaming · Lower accuracy",
        bestFor = "Smallest download and fastest live English text; use Parakeet when accuracy matters.",
    )
    SttModel.PARAKEET -> SttModelGuide(
        language = "English",
        size = "~661 MB",
        speedAccuracy = "Slower · Highest accuracy",
        bestFor = "Recommended for English accuracy on important meetings; uses more storage and battery.",
        recommended = true,
    )
    SttModel.HINDI -> SttModelGuide(
        language = "Hindi",
        size = "~198 MB",
        speedAccuracy = "Offline (VAD) · High accuracy",
        bestFor = "Best for Hindi meetings — outputs Hindi in Devanagari script.",
    )
    SttModel.GUJARATI -> SttModelGuide(
        language = "Gujarati",
        size = "~198 MB",
        speedAccuracy = "Offline (VAD) · High accuracy",
        bestFor = "Best for Gujarati meetings — outputs Gujarati script.",
    )
    SttModel.MULTI -> SttModelGuide(
        language = "8 languages",
        size = "~339 MB",
        speedAccuracy = "Fast streaming",
        bestFor = "Arabic, English, Indonesian, Japanese, Russian, Thai, Vietnamese and Chinese. Best for mixed-language meetings.",
    )
}

internal data class SpeechSetupSummary(
    val title: String,
    val detail: String,
    val needsAction: Boolean,
)

internal fun speechSetupSummary(
    enginePref: EnginePref,
    selectedModel: SttModel,
    selectedModelReady: Boolean,
    autoSelectModel: Boolean = false,
    languageIdReady: Boolean = true,
    anyOfflineModelReady: Boolean = selectedModelReady,
): SpeechSetupSummary = when {
    enginePref == EnginePref.ANDROID -> SpeechSetupSummary(
        title = "Phone built-in",
        detail = "Ready to record. Text only — no audio file is saved, so playback, clips and speaker labels are not available.",
        needsAction = false,
    )
    autoSelectModel && !languageIdReady -> SpeechSetupSummary(
        title = "Auto language detection · detector missing",
        detail = if (selectedModelReady) {
            "Download the language detector in Step 2 to auto-pick models. Until then recordings use ${selectedModel.label}."
        } else {
            "Download the language detector in Step 2, or turn auto-pick off. Until then recordings fall back to Phone built-in."
        },
        needsAction = true,
    )
    autoSelectModel && !anyOfflineModelReady -> SpeechSetupSummary(
        title = "Auto language detection · no offline model",
        detail = "Download at least one offline model in Step 2 so auto-pick can choose a model for the spoken language.",
        needsAction = true,
    )
    autoSelectModel -> SpeechSetupSummary(
        title = "Auto language detection",
        detail = if (selectedModelReady) {
            "Detects the spoken language at the start of recording and picks a matching downloaded model (fallback: ${selectedModel.label})."
        } else {
            "Detects the spoken language at the start of recording and picks a matching downloaded model."
        },
        needsAction = false,
    )
    enginePref == EnginePref.AUTO && selectedModelReady -> SpeechSetupSummary(
        title = "Auto · ${selectedModel.label} (offline ready)",
        detail = "Ready to record. Uses the offline model; falls back to Phone built-in if it becomes unavailable.",
        needsAction = false,
    )
    enginePref == EnginePref.AUTO -> SpeechSetupSummary(
        title = "Auto · Phone built-in fallback",
        detail = "Ready to record. No offline model is downloaded yet — download one below for private, offline transcription.",
        needsAction = false,
    )
    selectedModelReady -> SpeechSetupSummary(
        title = "Offline · ${selectedModel.label}",
        detail = "Ready to record. Runs on-device, saves the audio, and works with the screen off.",
        needsAction = false,
    )
    else -> SpeechSetupSummary(
        title = "Offline · Model missing",
        detail = "Action needed: download ${selectedModel.label} below, or switch to Auto. Until then recordings fall back to Phone built-in.",
        needsAction = true,
    )
}

@Composable
internal fun SpeechRecognitionSection(
    enginePref: EnginePref,
    selectedModel: SttModel,
    autoSelectModel: Boolean,
    modelStates: Map<SttModel, Boolean>,
    selectedModelCorrupt: Boolean,
    diarisationReady: Boolean,
    diarisationCorrupt: Boolean,
    languageIdReady: Boolean,
    languageIdCorrupt: Boolean,
    downloadProgress: Float?,
    downloadLabel: String?,
    downloadTarget: DownloadTarget?,
    languageTag: String,
    savedLanguageTag: String,
    onLanguageTagChange: (String) -> Unit,
    onSaveLanguageTag: () -> Unit,
    onEnginePrefSelected: (EnginePref) -> Unit,
    onModelSelected: (SttModel) -> Unit,
    onAutoSelectModelChange: (Boolean) -> Unit,
    onDownloadModel: (SttModel) -> Unit,
    onDownloadLanguageId: () -> Unit,
    onCancelDownload: () -> Unit,
    onDownloadDiarisation: () -> Unit,
    onRepairModel: (SttModel) -> Unit,
    onRepairDiarisation: () -> Unit,
    onRepairLanguageId: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val selectedModelReady = modelStates[selectedModel] == true
    val anyOfflineModelReady = modelStates.values.any { it }
    val selectedGuide = sttModelGuide(selectedModel)
    val summary = speechSetupSummary(
        enginePref = enginePref,
        selectedModel = selectedModel,
        selectedModelReady = selectedModelReady,
        autoSelectModel = autoSelectModel,
        languageIdReady = languageIdReady,
        anyOfflineModelReady = anyOfflineModelReady,
    )
    var showModelsForAndroid by remember { mutableStateOf(false) }
    var advancedExpanded by remember { mutableStateOf(false) }
    val sttDownloadActive = downloadProgress != null && downloadTarget == DownloadTarget.STT
    val languageIdDownloadActive =
        downloadProgress != null && downloadTarget == DownloadTarget.LANGUAGE_ID
    val showModelList = enginePref != EnginePref.ANDROID || showModelsForAndroid || sttDownloadActive
    val showLanguageDetector =
        (autoSelectModel && enginePref != EnginePref.ANDROID) || languageIdDownloadActive
    val deviceLanguage = Locale.getDefault().toLanguageTag()
    val effectiveLanguage = languageTag.trim().ifEmpty { deviceLanguage }

    SectionHeader("Speech recognition")
    Text(
        "Choose how meetings become text. Start with Auto — you can change this anytime.",
        style = MaterialTheme.typography.bodySmall,
        color = colors.onSurfaceVariant,
        modifier = Modifier.padding(bottom = 10.dp),
    )

    // ---- Current setup summary ----
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = if (summary.needsAction) colors.errorContainer else colors.surfaceVariant.copy(alpha = 0.55f),
        contentColor = if (summary.needsAction) colors.onErrorContainer else colors.onSurface,
        border = BorderStroke(
            1.dp,
            if (summary.needsAction) colors.error.copy(alpha = 0.35f) else colors.outlineVariant,
        ),
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Text(
                "CURRENT SETUP",
                style = MaterialTheme.typography.labelSmall,
                color = if (summary.needsAction) colors.onErrorContainer else colors.onSurfaceVariant,
            )
            Spacer(Modifier.height(4.dp))
            Text(summary.title, style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(2.dp))
            Text(
                summary.detail,
                style = MaterialTheme.typography.bodySmall,
                color = if (summary.needsAction) colors.onErrorContainer else colors.onSurfaceVariant,
            )
        }
    }

    Spacer(Modifier.height(12.dp))

    // ---- Step 1: recognition engine (required) ----
    GroupCard {
        Column {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "1. Recognition engine",
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.weight(1f),
                    )
                    StatusPill("Required", PillKind.INFO)
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    "Pick one way to recognize speech. Not sure? Keep Auto.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
            CardDivider()
            EngineOptionRow(
                title = "Auto",
                badge = "Recommended",
                subtitle = "Best for most people. Uses a downloaded offline model when available; otherwise falls back to the phone's built-in recognizer.",
                selected = enginePref == EnginePref.AUTO,
            ) {
                if (enginePref == EnginePref.ANDROID) showModelsForAndroid = false
                onEnginePrefSelected(EnginePref.AUTO)
            }
            CardDivider()
            EngineOptionRow(
                title = "Offline (Sherpa)",
                subtitle = "Private on-device transcription. Works without internet and with the screen off.",
                caveat = "Needs a downloaded model below and saves the audio file for playback and speaker labels.",
                selected = enginePref == EnginePref.SHERPA,
            ) {
                if (enginePref == EnginePref.ANDROID) showModelsForAndroid = false
                onEnginePrefSelected(EnginePref.SHERPA)
            }
            CardDivider()
            EngineOptionRow(
                title = "Phone built-in (Android)",
                subtitle = "Uses your phone's speech service — no download or setup needed.",
                caveat = "Text only: no audio file is saved, so playback, clips and speaker labels are unavailable. May use network depending on your phone's speech service.",
                selected = enginePref == EnginePref.ANDROID,
            ) {
                showModelsForAndroid = false
                onEnginePrefSelected(EnginePref.ANDROID)
            }
            if (enginePref == EnginePref.SHERPA && !selectedModelReady &&
                !(autoSelectModel && languageIdReady && anyOfflineModelReady)
            ) {
                CardDivider()
                Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                    Text(
                        "${selectedModel.label} is not downloaded yet. Download it in Step 2, or switch to Auto. Until then recordings fall back to Phone built-in.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.error,
                    )
                }
            }
        }
    }

    Spacer(Modifier.height(12.dp))

    // ---- Step 2: offline model (conditional) ----
    GroupCard {
        Column {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "2. Offline model",
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.weight(1f),
                    )
                    StatusPill(
                        when (enginePref) {
                            EnginePref.SHERPA -> "Required"
                            EnginePref.AUTO -> "Optional"
                            EnginePref.ANDROID -> "Not used"
                        },
                        when (enginePref) {
                            EnginePref.SHERPA -> PillKind.INFO
                            else -> PillKind.NEUTRAL
                        },
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    when {
                        enginePref == EnginePref.ANDROID ->
                            "Phone built-in does not use an offline model. Download one only if you plan to switch to Auto or Offline."
                        autoSelectModel ->
                            "Auto-pick is on. Download the models you want it to choose from; the radio-selected model is the fallback."
                        enginePref == EnginePref.AUTO ->
                            "Used by Auto when downloaded. You only need one model — choose the language and the speed/accuracy balance you want."
                        else ->
                            "Required for Offline. Choose the language and the speed/accuracy balance you want, then download it."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
            CardDivider()
            val autoPickAllowed = enginePref != EnginePref.ANDROID
            Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .toggleable(
                            value = autoSelectModel,
                            enabled = autoPickAllowed,
                            role = Role.Switch,
                            onValueChange = onAutoSelectModelChange,
                        )
                        .semantics(mergeDescendants = true) {},
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "Auto-pick model from audio",
                            style = MaterialTheme.typography.titleSmall,
                            color = if (autoPickAllowed) colors.onSurface else colors.onSurfaceVariant,
                        )
                        Text(
                            if (!autoPickAllowed) {
                                "Not used with Phone built-in. Switch Engine to Auto or Offline to enable."
                            } else {
                                "Detects Hindi, Gujarati, English and other supported languages from the audio, then uses a matching downloaded model. Your selected model is the fallback."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Switch(
                        checked = autoSelectModel,
                        onCheckedChange = null,
                        enabled = autoPickAllowed,
                    )
                }
                if (showLanguageDetector) {
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "Language detector (Whisper tiny, ~103 MB)",
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.weight(1f),
                        )
                        StatusPill(
                            when {
                                languageIdReady -> "Ready"
                                languageIdCorrupt -> "Needs repair"
                                else -> "Not downloaded"
                            },
                            when {
                                languageIdReady -> PillKind.SUCCESS
                                languageIdCorrupt -> PillKind.ERROR
                                else -> PillKind.NEUTRAL
                            },
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Downloaded once. Required for auto-pick; runs fully on-device and never uploads audio.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                    if (languageIdCorrupt) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "Language-detector files are incomplete or damaged.\n" +
                                "Repair deletes them and downloads a fresh ~103 MB copy.",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.error,
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(
                            onClick = onRepairLanguageId,
                            enabled = downloadProgress == null,
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Repair language detector (~103 MB)") }
                    } else if (!languageIdReady) {
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(
                            onClick = onDownloadLanguageId,
                            enabled = downloadProgress == null,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Filled.Download, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text("Download language detector (~103 MB)")
                        }
                    }
                    if (languageIdDownloadActive) {
                        Spacer(Modifier.height(10.dp))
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
                            OutlinedButton(onClick = onCancelDownload) {
                                Text("Cancel")
                            }
                        }
                    }
                }
            }
            CardDivider()
            if (!showModelList) {
                Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                    Text(
                        "Offline models are ignored while Phone built-in is selected.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = { showModelsForAndroid = true },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Filled.Download, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Show offline models")
                    }
                }
            } else {
                if (enginePref == EnginePref.ANDROID) {
                    Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                        Text(
                            "These models are not used by Phone built-in. Your choice and download will be kept for when you switch to Auto or Offline.",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                        )
                    }
                    CardDivider()
                }
                SttModel.entries.forEachIndexed { idx, sttModel ->
                    val ready = modelStates[sttModel] == true
                    SttModelOptionRow(
                        model = sttModel,
                        guide = sttModelGuide(sttModel),
                        selected = selectedModel == sttModel,
                        ready = ready,
                    ) { onModelSelected(sttModel) }
                    if (idx < SttModel.entries.lastIndex) CardDivider()
                }
                if (selectedModelCorrupt) {
                    CardDivider()
                    Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
                        Text(
                            "Model files are incomplete or damaged at their exact expected sizes.\n" +
                                "Repair deletes them and downloads a fresh copy.",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.error,
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(
                            onClick = { onRepairModel(selectedModel) },
                            enabled = downloadProgress == null,
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Repair model (re-download)") }
                        Spacer(Modifier.height(4.dp))
                    }
                }
                if (!selectedModelReady || sttDownloadActive) {
                    CardDivider()
                    Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                        if (!selectedModelReady) {
                            Button(
                                onClick = { onDownloadModel(selectedModel) },
                                enabled = downloadProgress == null,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Icon(Icons.Filled.Download, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text("Download ${selectedModel.label} (${selectedGuide.size})")
                            }
                        }
                        if (sttDownloadActive) {
                            if (!selectedModelReady) Spacer(Modifier.height(12.dp))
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
                                OutlinedButton(onClick = onCancelDownload) {
                                    Text("Cancel")
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    Spacer(Modifier.height(12.dp))

    // ---- Optional add-ons ----
    GroupCard {
        Column {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "3. Optional add-ons",
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.weight(1f),
                    )
                    StatusPill("Optional", PillKind.NEUTRAL)
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    "Not needed to record. Add these only if you want the extra features below.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
            CardDivider()
            SettingsRow(
                icon = Icons.Filled.RecordVoiceOver,
                title = "Speaker identification",
                subtitle = when (enginePref) {
                    EnginePref.ANDROID ->
                        "Optional add-on · labels who spoke after recording. Not available with Phone built-in because no audio file is saved."
                    else ->
                        "Optional add-on · labels who spoke (Speaker 1, Speaker 2…) after recording · ~28 MB · saved WAV & M4A meetings up to 30 min"
                },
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
                CardDivider()
                Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
                    Text(
                        "Speaker-identification model files are incomplete or damaged.\n" +
                            "Repair deletes them and downloads a fresh ~28 MB copy.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.error,
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = onRepairDiarisation,
                        enabled = downloadProgress == null,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Repair (~28 MB)") }
                    Spacer(Modifier.height(4.dp))
                }
            }
            if (!diarisationReady || (downloadProgress != null && downloadTarget == DownloadTarget.DIARISATION)) {
                CardDivider()
                Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                    if (!diarisationReady && !diarisationCorrupt) {
                        OutlinedButton(
                            onClick = onDownloadDiarisation,
                            enabled = downloadProgress == null,
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Download speaker models (~28 MB)") }
                    }
                    if (downloadProgress != null && downloadTarget == DownloadTarget.DIARISATION) {
                        if (!diarisationReady && !diarisationCorrupt) Spacer(Modifier.height(12.dp))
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
                            OutlinedButton(onClick = onCancelDownload) {
                                Text("Cancel")
                            }
                        }
                    }
                }
            }
            CardDivider()
            SettingsRow(
                icon = Icons.Filled.Tune,
                title = "Advanced: language & technical details",
                subtitle = "Language: $effectiveLanguage · engine and model comparison",
                onClick = { advancedExpanded = !advancedExpanded },
            ) {
                Icon(
                    if (advancedExpanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                    contentDescription = if (advancedExpanded) "Collapse advanced details" else "Expand advanced details",
                    tint = colors.onSurfaceVariant,
                )
            }
            AnimatedVisibility(visible = advancedExpanded) {
                Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                    HorizontalDivider(color = colors.outlineVariant)
                    Spacer(Modifier.height(12.dp))
                    Text("Language tag (optional)", style = MaterialTheme.typography.titleSmall)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "BCP-47 tag such as en-US, ko-KR or de-DE. Used by Phone built-in and spoken answers (TTS). " +
                            "Offline models ignore this — pick a model for the language above. Leave blank for device default ($deviceLanguage).",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = languageTag,
                            onValueChange = onLanguageTagChange,
                            modifier = Modifier.weight(1f),
                            label = { Text("Language tag") },
                            placeholder = { Text("Device default ($deviceLanguage)") },
                            singleLine = true,
                            shape = RoundedCornerShape(16.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        TextButton(
                            onClick = onSaveLanguageTag,
                            enabled = languageTag.trim() != savedLanguageTag,
                        ) { Text("Save") }
                    }
                    Spacer(Modifier.height(16.dp))
                    HorizontalDivider(color = colors.outlineVariant)
                    Spacer(Modifier.height(12.dp))
                    Text("Engine comparison", style = MaterialTheme.typography.titleSmall)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "• Auto: Offline when the selected model is downloaded; otherwise Phone built-in.\n" +
                            "• Offline (Sherpa): on-device recognition; saves audio; works screen-off; supports playback, clips and speaker labels.\n" +
                            "• Phone built-in (Android): uses Android SpeechRecognizer (on-device when available); saves transcript only — no audio file, playback, clips or speaker labels; may use network depending on the phone's speech service.\n" +
                            "• Auto-pick: captures ~4 s of speech at start (waits up to ~12 s for speech), runs the Whisper-tiny language detector on-device, then picks a matching downloaded model. Adds a few seconds before live text appears; buffered speech is still transcribed.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(12.dp))
                    Text("Model comparison", style = MaterialTheme.typography.titleSmall)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "• Zipformer EN 20M — English, ~66 MB, streaming, fastest, default.\n" +
                            "• Parakeet TDT 0.6B — English, ~661 MB, VAD-segmented offline recognizer; highest accuracy but heavier and slower.\n" +
                            "• IndicConformer Hindi — Hindi, ~198 MB, VAD-segmented NeMo CTC; high accuracy, outputs Devanagari script.\n" +
                            "• IndicConformer Gujarati — Gujarati, ~198 MB, VAD-segmented NeMo CTC; high accuracy, outputs Gujarati script.\n" +
                            "• Zipformer Multi-lingual — AR/EN/ID/JA/RU/TH/VI/ZH, ~339 MB, streaming.\n" +
                            "Zipformer live transcripts may appear in ALL CAPS; exported minutes are normalised.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(12.dp))
                    Text("Speaker identification (optional)", style = MaterialTheme.typography.titleSmall)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "~28 MB. Runs after recording on saved WAV or M4A audio up to 30 minutes, labelling clusters as Speaker 1, Speaker 2… Names are added only when spoken in the transcript.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun EngineOptionRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    badge: String? = null,
    caveat: String? = null,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(selected = selected, onClick = onClick, role = Role.RadioButton)
            .padding(horizontal = 8.dp, vertical = 10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        RadioButton(selected = selected, onClick = null)
        Spacer(Modifier.width(6.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f),
                )
                if (badge != null) {
                    Spacer(Modifier.width(8.dp))
                    StatusPill(badge, PillKind.SUCCESS)
                }
            }
            Spacer(Modifier.height(2.dp))
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
            )
            if (caveat != null) {
                Spacer(Modifier.height(3.dp))
                Text(
                    caveat,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun SttModelOptionRow(
    model: SttModel,
    guide: SttModelGuide,
    selected: Boolean,
    ready: Boolean,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(selected = selected, onClick = onClick, role = Role.RadioButton)
            .padding(horizontal = 8.dp, vertical = 10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        RadioButton(selected = selected, onClick = null)
        Spacer(Modifier.width(6.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    model.label,
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                StatusPill(
                    if (ready) "Ready" else "Not downloaded",
                    if (ready) PillKind.SUCCESS else PillKind.NEUTRAL,
                )
            }
            Spacer(Modifier.height(2.dp))
            Text(
                listOfNotNull(
                    guide.language,
                    guide.size,
                    guide.speedAccuracy,
                    "Recommended".takeIf { guide.recommended },
                ).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurface,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                guide.bestFor,
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun GroupCard(content: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = colors.surface),
        border = BorderStroke(1.dp, colors.outlineVariant),
    ) { content() }
}

@Composable
private fun CardDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(start = 68.dp),
        color = MaterialTheme.colorScheme.outlineVariant,
    )
}
