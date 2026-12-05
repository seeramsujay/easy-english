package com.easyenglish.app.feature.settings

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Badge
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.NoiseAware
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Router
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Vibration
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.easyenglish.app.container
import com.easyenglish.app.core.settings.Accent
import com.easyenglish.app.core.settings.AppSettings
import com.easyenglish.app.core.settings.CoachSource
import com.easyenglish.app.core.settings.ThemeMode
import com.easyenglish.app.feature.coach.GEMINI_KEY_URL
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private const val SOURCE_URL = "https://github.com/seeramsujay/easy-english"
private val TABS = listOf("General", "Advanced")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(initialTab: Int, onBack: () -> Unit) {
    val vm: SettingsViewModel = viewModel { SettingsViewModel(container) }
    val settings by vm.settings.collectAsStateWithLifecycle()
    val pager = rememberPagerState(initialPage = initialTab.coerceIn(0, 1)) { TABS.size }
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme

    Scaffold(
        containerColor = colors.background,
        topBar = {
            Column {
                TopAppBar(
                    title = { Text("Settings") },
                    navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = colors.background),
                )
                PrimaryTabRow(selectedTabIndex = pager.currentPage, containerColor = colors.background) {
                    TABS.forEachIndexed { i, label ->
                        Tab(
                            selected = pager.currentPage == i,
                            onClick = { scope.launch { pager.animateScrollToPage(i) } },
                            text = { Text(label, style = MaterialTheme.typography.titleSmall) },
                        )
                    }
                }
            }
        },
    ) { padding ->
        val s = settings ?: return@Scaffold
        HorizontalPager(state = pager, modifier = Modifier.fillMaxSize().padding(padding), beyondViewportPageCount = 1) { page ->
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 32.dp),
            ) {
                item {
                    if (page == 0) GeneralTab(s, vm) else AdvancedTab(s, vm)
                    Spacer(Modifier.navigationBarsPadding())
                }
            }
        }
    }
}

// ----- General ------------------------------------------------------------------------------------

@Composable
private fun GeneralTab(s: AppSettings, vm: SettingsViewModel) {
    var dialog by rememberSaveable { mutableStateOf<String?>(null) }
    val colors = MaterialTheme.colorScheme
    val uri = LocalUriHandler.current

    SettingsGroup("Profile") {
        ClickRow(Icons.Rounded.Person, "Name", s.displayName.ifBlank { "Not set — partners see “Learner”" }, colors.primary) { dialog = "name" }
    }

    SettingsGroup("Appearance") {
        ContentRow {
            ContentHeader(Icons.Rounded.DarkMode, "Theme")
            Spacer(Modifier.height(12.dp))
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(start = ContentIndent)) {
                ThemeMode.entries.forEachIndexed { i, mode ->
                    SegmentedButton(
                        selected = s.theme == mode,
                        onClick = { vm.update { it.copy(theme = mode) } },
                        shape = SegmentedButtonDefaults.itemShape(i, ThemeMode.entries.size),
                    ) { Text(mode.label) }
                }
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            RowDivider()
            SwitchRow(Icons.Rounded.Palette, "Match my wallpaper", "Use Material You colors from your wallpaper", s.dynamicColor) { on ->
                vm.update { it.copy(dynamicColor = on) }
            }
        }
    }

    SettingsGroup("Voice & speech") {
        ClickRow(Icons.Rounded.Language, "Accent", "${s.accent.label} English · used for listening and speaking", colors.primary) { dialog = "accent" }
        RowDivider()
        SwitchRow(Icons.Rounded.RecordVoiceOver, "Read replies aloud", "The coach speaks its answers", s.speakReplies) { on ->
            vm.update { it.copy(speakReplies = on) }
        }
        RowDivider()
        ContentRow {
            ContentHeader(Icons.Rounded.Speed, "Speaking speed", value = "${(s.speechRate * 100).roundToInt()}%")
            Column(Modifier.padding(start = ContentIndent)) {
                Slider(
                    value = s.speechRate,
                    onValueChange = { v -> vm.update { it.copy(speechRate = (v * 20).roundToInt() / 20f) } },
                    valueRange = 0.5f..1.5f,
                )
                OutlinedButton(onClick = { vm.previewVoice() }) { Text("Play a sample") }
            }
        }
        RowDivider()
        SwitchRow(Icons.AutoMirrored.Rounded.Send, "Send speech automatically", "Off: review and edit what you said before sending", s.autoSendSpeech) { on ->
            vm.update { it.copy(autoSendSpeech = on) }
        }
    }

    SettingsGroup("Feedback") {
        SwitchRow(Icons.Rounded.Vibration, "Haptic feedback", "A light tick when you tap buttons", s.haptics) { on -> vm.update { it.copy(haptics = on) } }
    }

    SettingsGroup("About", footer = "EasyEnglish is free and open source. No ads, no subscriptions, no account, no tracking.") {
        InfoRow(Icons.Rounded.Favorite, "Version", vm.version)
        RowDivider()
        ClickRow(Icons.Rounded.Code, "Source code", "github.com/seeramsujay/easy-english") { uri.openUri(SOURCE_URL) }
    }

    when (dialog) {
        "name" -> EditTextDialog(
            title = "Your name",
            initial = s.displayName,
            help = "Shown to the people you call.",
            placeholder = "e.g. Priya",
            keyboardType = KeyboardType.Text,
            validate = { if (it.length > 40) "Keep it under 40 characters" else null },
            onDismiss = { dialog = null },
            onSave = { v -> vm.update { it.copy(displayName = v) } },
        )
        "accent" -> ChoiceDialog(
            title = "Accent",
            options = Accent.entries,
            selected = s.accent,
            label = { "${it.label} English" },
            description = { it.languageTag },
            onDismiss = { dialog = null },
            onSelect = { a -> vm.update { it.copy(accent = a) } },
        )
    }
}

// ----- Advanced -----------------------------------------------------------------------------------

@Composable
private fun AdvancedTab(s: AppSettings, vm: SettingsViewModel) {
    var dialog by rememberSaveable { mutableStateOf<String?>(null) }
    val keyHint by vm.keyHint.collectAsStateWithLifecycle()
    val coachTest by vm.coachTest.collectAsStateWithLifecycle()
    val serverTest by vm.serverTest.collectAsStateWithLifecycle()
    val colors = MaterialTheme.colorScheme
    val uri = LocalUriHandler.current

    SettingsGroup(
        "AI Coach",
        footer = "Gemini keys from Google AI Studio are free. Your key is encrypted with the Android Keystore and only sent to Google.",
    ) {
        ClickRow(Icons.Rounded.Hub, "Coach source", s.coachSource.label, colors.primary) { dialog = "source" }
        RowDivider()
        ClickRow(Icons.Rounded.Key, "Gemini API key", keyHint?.let { "Saved · ends in $it" } ?: "Not set", colors.primary) { dialog = "key" }
        RowDivider()
        ClickRow(Icons.Rounded.Memory, "Model", s.geminiModel) { dialog = "model" }
        RowDivider()
        ContentRow {
            ContentHeader(Icons.Rounded.AutoAwesome, "Creativity", "Lower is more predictable, higher is more varied", "%.1f".format(s.creativity))
            Slider(
                value = s.creativity,
                onValueChange = { v -> vm.update { it.copy(creativity = (v * 10).roundToInt() / 10f) } },
                modifier = Modifier.padding(start = ContentIndent),
            )
        }
        RowDivider()
        ClickRow(Icons.Rounded.Dns, "Coach server", s.coachServerUrl.ifBlank { vm.buildCoachServer.ifBlank { "None" } }) { dialog = "coachServer" }
        RowDivider()
        ContentRow {
            Row(Modifier.padding(start = ContentIndent), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = vm::testCoach, enabled = coachTest?.running != true) { Text("Test connection") }
                OutlinedButton(onClick = { uri.openUri(GEMINI_KEY_URL) }) {
                    Text("Get a free key")
                    Spacer(Modifier.width(6.dp))
                    Icon(Icons.AutoMirrored.Rounded.OpenInNew, null, Modifier.size(16.dp))
                }
            }
        }
        TestResultLine(coachTest)
    }

    SettingsGroup(
        "Calls & network",
        footer = "The signaling server only introduces the two phones; audio flows directly between them. " +
            "Deploy your own free one from the /signaling folder (Cloudflare Workers).",
    ) {
        ClickRow(
            Icons.Rounded.Router,
            "Signaling server",
            s.signalingUrl.ifBlank { vm.buildSignalingServer.ifBlank { if (s.ntfyFallback) "Not set — using the public relay" else "Not set" } },
            colors.secondary,
        ) {
            dialog = "signaling"
        }
        RowDivider()
        ContentRow {
            FilledTonalButton(modifier = Modifier.padding(start = ContentIndent), onClick = vm::testSignaling, enabled = serverTest?.running != true) { Text("Test server") }
        }
        TestResultLine(serverTest)
        RowDivider()
        SwitchRow(
            Icons.Rounded.Public,
            "Public relay fallback",
            "If the signaling server is unset or unreachable, connect calls through ntfy.sh (free; limited daily use per network)",
            s.ntfyFallback,
        ) { on ->
            vm.update { it.copy(ntfyFallback = on) }
            vm.clearServerTest()
        }
        if (s.ntfyFallback) {
            RowDivider()
            ClickRow(null, "Relay server", s.ntfyServer.removePrefix("https://")) { dialog = "ntfy" }
        }
        RowDivider()
        ClickRow(Icons.Rounded.Tune, "STUN servers", s.stunServers.ifBlank { "None" }) { dialog = "stun" }
        RowDivider()
        ClickRow(Icons.Rounded.Dns, "TURN server", s.turnUrl.ifBlank { "Not set (optional)" }) { dialog = "turn" }
        if (s.turnUrl.isNotBlank()) {
            RowDivider()
            ClickRow(null, "TURN username", s.turnUsername.ifBlank { "Not set" }) { dialog = "turnUser" }
            RowDivider()
            ClickRow(null, "TURN password", if (s.turnPassword.isBlank()) "Not set" else "••••••••") { dialog = "turnPass" }
        }
        RowDivider()
        SwitchRow(
            Icons.Rounded.Shield,
            "Hide my IP address",
            if (s.turnUrl.isBlank()) "Needs a TURN server — routes audio through it" else "Route audio through the TURN relay only",
            s.relayOnly,
            enabled = s.turnUrl.isNotBlank() || s.relayOnly,
        ) { on -> vm.update { it.copy(relayOnly = on) } }
    }

    SettingsGroup("Call audio") {
        SwitchRow(Icons.Rounded.GraphicEq, "Echo cancellation", "Recommended when using the speaker", s.echoCancellation) { on ->
            vm.update { it.copy(echoCancellation = on) }
        }
        RowDivider()
        SwitchRow(Icons.Rounded.NoiseAware, "Noise suppression", "Reduce background noise", s.noiseSuppression) { on ->
            vm.update { it.copy(noiseSuppression = on) }
        }
    }

    SettingsGroup("Diagnostics") {
        InfoRow(Icons.Rounded.Mic, "Speech recognition", if (vm.speechRecognitionAvailable) "Available" else "Not available on this phone")
        RowDivider()
        InfoRow(Icons.Rounded.Info, "Built-in servers", "Coach: ${vm.buildCoachServer.ifBlank { "none" }}\nCalls: ${vm.buildSignalingServer.ifBlank { "none" }}")
    }

    SettingsGroup("Reset") {
        ClickRow(Icons.Rounded.Refresh, "Reset progress", "Streak, sentences and call minutes", colors.error) { dialog = "resetProgress" }
        RowDivider()
        ClickRow(Icons.Rounded.Badge, "Reset all settings", "Back to defaults (keeps your name and key)", colors.error) { dialog = "resetSettings" }
        if (keyHint != null) {
            RowDivider()
            ClickRow(Icons.Rounded.DeleteOutline, "Remove Gemini key", "Deletes it from this phone", colors.error) { dialog = "removeKey" }
        }
    }

    when (dialog) {
        "source" -> ChoiceDialog(
            title = "Coach source",
            options = CoachSource.entries,
            selected = s.coachSource,
            label = { it.label },
            description = { it.description },
            onDismiss = { dialog = null },
            onSelect = { v -> vm.update { it.copy(coachSource = v) } },
        )
        "key" -> EditTextDialog(
            title = "Gemini API key",
            initial = "",
            help = "Paste the key from aistudio.google.com/apikey. It's saved encrypted and tested right away.",
            placeholder = if (keyHint != null) "Replace key ending in $keyHint" else "AIza…",
            secret = true,
            validate = { if (it.isNotEmpty() && it.length < 20) "That looks too short for an API key" else null },
            onDismiss = { dialog = null },
            onSave = { v -> if (v.isNotBlank()) vm.saveApiKey(v) },
        )
        "model" -> ChoiceDialog(
            title = "Gemini model",
            options = (AppSettings.SUGGESTED_MODELS + s.geminiModel).distinct() + CUSTOM,
            selected = s.geminiModel,
            label = { if (it == CUSTOM) "Custom model name…" else it },
            description = {
                when (it) {
                    "gemini-flash-lite-latest" -> "Fastest, recommended for the free tier"
                    "gemini-flash-latest" -> "Smarter, a little slower"
                    else -> null
                }
            },
            onDismiss = { if (dialog == "model") dialog = null },
            onSelect = { v -> if (v == CUSTOM) dialog = "customModel" else vm.update { it.copy(geminiModel = v) } },
        )
        "customModel" -> EditTextDialog(
            title = "Custom model",
            initial = s.geminiModel,
            help = "Any model ID from ai.google.dev that supports generateContent.",
            keyboardType = KeyboardType.Ascii,
            validate = { if (it.isBlank() || it.contains(' ')) "Enter a model ID without spaces" else null },
            onDismiss = { dialog = null },
            onSave = { v -> vm.update { it.copy(geminiModel = v) } },
        )
        "coachServer" -> EditTextDialog(
            title = "Coach server",
            initial = s.coachServerUrl,
            help = "Full URL of a deployed api/coach.js, e.g. https://my-app.vercel.app/api/coach. Leave empty to use the built-in one.",
            placeholder = vm.buildCoachServer.ifBlank { "https://…/api/coach" },
            validate = { SettingsViewModel.httpUrlError(it) },
            onDismiss = { dialog = null },
            onSave = { v -> vm.update { it.copy(coachServerUrl = v) } },
        )
        "signaling" -> EditTextDialog(
            title = "Signaling server",
            initial = s.signalingUrl,
            help = "e.g. easyenglish-signaling.you.workers.dev. Leave empty to use the built-in one.",
            placeholder = vm.buildSignalingServer.ifBlank { "your-worker.workers.dev" },
            validate = { SettingsViewModel.signalingUrlError(it) },
            onDismiss = { dialog = null },
            onSave = { v ->
                vm.update { it.copy(signalingUrl = v) }
                vm.clearServerTest()
            },
        )
        "ntfy" -> EditTextDialog(
            title = "Relay server",
            initial = s.ntfyServer,
            help = "Any ntfy server. Use your own (docs.ntfy.sh/install) to avoid ntfy.sh's daily limits.",
            placeholder = AppSettings.DEFAULT_NTFY,
            validate = { SettingsViewModel.httpUrlError(it) },
            onDismiss = { dialog = null },
            onSave = { v ->
                vm.update { it.copy(ntfyServer = v.ifBlank { AppSettings.DEFAULT_NTFY }) }
                vm.clearServerTest()
            },
        )
        "stun" -> EditTextDialog(
            title = "STUN servers",
            initial = s.stunServers,
            help = "Comma-separated. Help phones discover how to reach each other.",
            validate = { v ->
                val bad = v.split(',').map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("stun:") && !it.startsWith("stuns:") }
                if (bad.isEmpty()) null else "Each entry must start with stun:"
            },
            onDismiss = { dialog = null },
            onSave = { v -> vm.update { it.copy(stunServers = v) } },
        )
        "turn" -> EditTextDialog(
            title = "TURN server",
            initial = s.turnUrl,
            help = "Relays audio when a direct connection isn't possible (strict mobile or office networks). e.g. turn:turn.example.com:3478",
            placeholder = "turn:host:3478",
            validate = { if (it.isBlank() || it.startsWith("turn:") || it.startsWith("turns:")) null else "Must start with turn: or turns:" },
            onDismiss = { dialog = null },
            onSave = { v -> vm.update { it.copy(turnUrl = v, relayOnly = it.relayOnly && v.isNotBlank()) } },
        )
        "turnUser" -> EditTextDialog(
            title = "TURN username",
            initial = s.turnUsername,
            keyboardType = KeyboardType.Ascii,
            onDismiss = { dialog = null },
            onSave = { v -> vm.update { it.copy(turnUsername = v) } },
        )
        "turnPass" -> EditTextDialog(
            title = "TURN password",
            initial = s.turnPassword,
            secret = true,
            onDismiss = { dialog = null },
            onSave = { v -> vm.update { it.copy(turnPassword = v) } },
        )
        "resetProgress" -> ConfirmDialog(
            "Reset progress?", "Your streak, sentence count and call minutes go back to zero.", "Reset",
            onDismiss = { dialog = null }, onConfirm = vm::resetProgress,
        )
        "resetSettings" -> ConfirmDialog(
            "Reset all settings?", "Theme, voice, coach and network settings return to their defaults. Your name and Gemini key are kept.", "Reset",
            onDismiss = { dialog = null }, onConfirm = vm::resetSettings,
        )
        "removeKey" -> ConfirmDialog(
            "Remove your Gemini key?", "The AI Coach will stop working until you add a key again.", "Remove",
            onDismiss = { dialog = null }, onConfirm = vm::clearApiKey,
        )
    }
}

private const val CUSTOM = "__custom__"
