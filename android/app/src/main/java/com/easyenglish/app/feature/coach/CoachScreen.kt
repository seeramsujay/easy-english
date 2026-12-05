package com.easyenglish.app.feature.coach

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.easyenglish.app.container
import com.easyenglish.app.ui.components.IconBadge
import com.easyenglish.app.ui.components.rememberHapticClick
import com.easyenglish.app.ui.components.rememberMicPermission

const val GEMINI_KEY_URL = "https://aistudio.google.com/apikey"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CoachScreen(onBack: () -> Unit, onOpenAdvanced: () -> Unit) {
    val vm: CoachViewModel = viewModel {
        val c = container
        CoachViewModel(c.settings, c.secrets, c.coach, c.speechInput, c.speechOutput, c.buildCoachServerUrl, c.coachSession)
    }
    val state by vm.state.collectAsStateWithLifecycle()
    val status by vm.status.collectAsStateWithLifecycle()
    val requestMic = rememberMicPermission()
    var input by rememberSaveable { mutableStateOf("") }
    val colors = MaterialTheme.colorScheme

    LaunchedEffect(vm) { vm.drafts.collect { input = it } }

    Scaffold(
        // Insets: imePadding on the column; navigationBarsPadding on the input bar only applies
        // what the keyboard hasn't already covered.
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        containerColor = colors.background,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("AI Coach", style = MaterialTheme.typography.titleLarge)
                        status?.let { Text(it.label, style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant) }
                    }
                },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
                actions = {
                    if (status?.ready == true) {
                        IconButton(onClick = rememberHapticClick(vm::newSession)) { Icon(Icons.Rounded.Refresh, "New conversation") }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = colors.background),
            )
        },
    ) { padding ->
        val current = status ?: return@Scaffold
        Column(Modifier.fillMaxSize().padding(padding).imePadding()) {
            if (!current.ready) {
                SetupCard(
                    saving = state.savingKey,
                    error = state.error?.message,
                    onSave = vm::saveApiKey,
                    onOpenAdvanced = onOpenAdvanced,
                )
                return@Column
            }

            Conversation(
                state = state,
                onTopic = vm::selectTopic,
                onReplay = vm::replay,
                modifier = Modifier.weight(1f),
            )

            AnimatedVisibility(state.error != null, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                state.error?.let { err ->
                    ErrorBanner(
                        error = err,
                        onRetry = vm::retry,
                        onSettings = onOpenAdvanced,
                        onDismiss = vm::dismissError,
                    )
                }
            }
            AnimatedVisibility(state.listening, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                CaptionPanel(state.caption)
            }

            InputBar(
                text = input,
                onText = { input = it },
                thinking = state.thinking,
                listening = state.listening,
                micLevel = state.micLevel,
                onSend = {
                    vm.send(input)
                    input = ""
                },
                onMic = { if (state.listening) vm.toggleListening() else requestMic { ok -> if (ok) vm.toggleListening() else vm.micPermissionDenied() } },
            )
        }
    }
}

@Composable
private fun Conversation(state: CoachUiState, onTopic: (Topic) -> Unit, onReplay: (CoachMessage) -> Unit, modifier: Modifier) {
    val list = rememberLazyListState()
    // Items: topics header + messages + optional typing bubble. Re-run whenever the tail changes
    // (including "thinking" → reply, which keeps the same count).
    val lastIndex = state.messages.size + (if (state.thinking) 1 else 0)
    LaunchedEffect(lastIndex, state.thinking, state.messages.lastOrNull()?.id) { list.animateScrollToItem(lastIndex) }

    LazyColumn(
        state = list,
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "topics", contentType = "topics") {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 4.dp)) {
                items(COACH_TOPICS, key = { it.label }) { topic ->
                    FilterChip(
                        selected = state.topic == topic,
                        onClick = rememberHapticClick { onTopic(topic) },
                        enabled = !state.thinking,
                        label = { Text("${topic.emoji}  ${topic.label}") },
                        shape = RoundedCornerShape(12.dp),
                    )
                }
            }
        }
        items(state.messages, key = { it.id }, contentType = { if (it.fromUser) "user" else "coach" }) { message ->
            MessageBubble(message, onReplay = { onReplay(message) }, modifier = Modifier.animateItem())
        }
        if (state.thinking) item(key = "thinking", contentType = "thinking") { ThinkingBubble(Modifier.animateItem()) }
    }
}

@Composable
private fun MessageBubble(message: CoachMessage, onReplay: () -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val user = message.fromUser
    Column(modifier.fillMaxWidth(), horizontalAlignment = if (user) Alignment.End else Alignment.Start) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                message.text,
                modifier = Modifier
                    .widthIn(max = 290.dp)
                    .background(
                        if (user) colors.primary else colors.surfaceContainerLowest,
                        RoundedCornerShape(20.dp, 20.dp, if (user) 6.dp else 20.dp, if (user) 20.dp else 6.dp),
                    )
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                color = if (user) colors.onPrimary else colors.onSurface,
                style = MaterialTheme.typography.bodyLarge,
            )
            if (!user && message.id != 0L) {
                IconButton(onClick = onReplay, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.AutoMirrored.Rounded.VolumeUp, "Read aloud", tint = colors.onSurfaceVariant, modifier = Modifier.size(18.dp))
                }
            }
        }
        if (message.hasCorrection) {
            Spacer(Modifier.height(6.dp))
            CorrectionCard(message.correctedText.orEmpty(), message.feedback)
        }
    }
}

@Composable
private fun CorrectionCard(better: String, feedback: String?) {
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier
            .widthIn(max = 290.dp)
            .background(colors.tertiaryContainer, RoundedCornerShape(16.dp))
            .padding(14.dp)
            .animateContentSize(),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Lightbulb, null, tint = colors.tertiary, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text("A more natural way", style = MaterialTheme.typography.labelLarge, color = colors.onTertiaryContainer)
        }
        Spacer(Modifier.height(6.dp))
        Text("“$better”", style = MaterialTheme.typography.bodyLarge, color = colors.onTertiaryContainer)
        if (!feedback.isNullOrBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(feedback, style = MaterialTheme.typography.bodyMedium, color = colors.onTertiaryContainer.copy(alpha = 0.8f))
        }
    }
}

@Composable
private fun ThinkingBubble(modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "thinking")
    val phase by transition.animateFloat(0f, 3f, infiniteRepeatable(tween(900), RepeatMode.Restart), label = "dots")
    Row(
        modifier
            .background(MaterialTheme.colorScheme.surfaceContainerLowest, RoundedCornerShape(20.dp, 20.dp, 20.dp, 6.dp))
            .padding(horizontal = 18.dp, vertical = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        repeat(3) { i ->
            Box(
                Modifier
                    .size(8.dp)
                    .graphicsLayer { alpha = if (phase.toInt() == i) 1f else 0.3f }
                    .background(MaterialTheme.colorScheme.primary, CircleShape),
            )
        }
    }
}

@Composable
private fun CaptionPanel(text: String) {
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .background(colors.primaryContainer, RoundedCornerShape(16.dp))
            .padding(14.dp),
    ) {
        Text("Listening…", style = MaterialTheme.typography.labelMedium, color = colors.primary)
        Spacer(Modifier.height(4.dp))
        Text(
            text.ifEmpty { "Go ahead, I'm listening" },
            style = MaterialTheme.typography.bodyLarge,
            color = colors.onPrimaryContainer.copy(alpha = if (text.isEmpty()) 0.6f else 1f),
            fontStyle = if (text.isEmpty()) FontStyle.Italic else FontStyle.Normal,
            modifier = Modifier.animateContentSize(),
        )
    }
}

@Composable
private fun InputBar(
    text: String,
    onText: (String) -> Unit,
    thinking: Boolean,
    listening: Boolean,
    micLevel: Float,
    onSend: () -> Unit,
    onMic: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val canSend = text.isNotBlank() && !thinking
    Row(
        Modifier
            .fillMaxWidth()
            .background(colors.surfaceContainerLowest)
            .navigationBarsPadding()
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextField(
            value = text,
            onValueChange = onText,
            modifier = Modifier.weight(1f).onPreviewKeyEvent { e ->
                // Hardware keyboards (Chromebooks, Bluetooth): Enter sends, Shift+Enter adds a line.
                if (e.key == Key.Enter && e.type == KeyEventType.KeyDown && !e.isShiftPressed) {
                    if (canSend) onSend()
                    true
                } else {
                    false
                }
            },
            placeholder = { Text("Type a message…") },
            shape = RoundedCornerShape(26.dp),
            maxLines = 4,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { if (canSend) onSend() }),
            trailingIcon = {
                AnimatedVisibility(text.isNotBlank(), enter = fadeIn(), exit = fadeOut()) {
                    IconButton(onClick = rememberHapticClick(onSend), enabled = canSend) {
                        Icon(Icons.AutoMirrored.Rounded.Send, "Send", tint = if (canSend) colors.primary else colors.outline)
                    }
                }
            },
            colors = TextFieldDefaults.colors(
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
                disabledIndicatorColor = Color.Transparent,
                focusedContainerColor = colors.surfaceContainerHigh,
                unfocusedContainerColor = colors.surfaceContainerHigh,
            ),
        )
        Spacer(Modifier.width(10.dp))
        MicButton(listening = listening, enabled = !thinking, level = micLevel, onClick = onMic)
    }
}

/** The ring around the mic grows with your voice, so you can see you're being heard. */
@Composable
private fun MicButton(listening: Boolean, enabled: Boolean, level: Float, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val ring by animateFloatAsState(if (listening) level else 0f, tween(120), label = "micRing")
    val container by animateColorAsState(if (listening) colors.error else colors.primary, label = "micColor")
    FilledIconButton(
        onClick = rememberHapticClick(onClick),
        enabled = enabled || listening,
        modifier = Modifier
            .size(56.dp)
            .drawBehind {
                if (ring > 0f) drawCircle(container.copy(alpha = 0.25f), radius = size.minDimension / 2 * (1f + 0.45f * ring))
            },
        colors = IconButtonDefaults.filledIconButtonColors(containerColor = container, contentColor = Color.White),
    ) {
        Icon(if (listening) Icons.Rounded.Stop else Icons.Rounded.Mic, if (listening) "Stop listening" else "Speak", Modifier.size(26.dp))
    }
}

@Composable
private fun ErrorBanner(error: CoachError, onRetry: () -> Unit, onSettings: () -> Unit, onDismiss: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .background(colors.errorContainer, RoundedCornerShape(16.dp))
            .padding(start = 14.dp, top = 6.dp, bottom = 6.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.ErrorOutline, null, tint = colors.error, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(10.dp))
        Text(error.message, style = MaterialTheme.typography.bodyMedium, color = colors.onErrorContainer, modifier = Modifier.weight(1f))
        when {
            error.kind == CoachException.Kind.BAD_KEY || error.kind == CoachException.Kind.SETUP -> TextButton(onClick = onSettings) { Text("Settings") }
            error.retryText != null -> TextButton(onClick = onRetry) { Text("Try again") }
        }
        IconButton(onClick = onDismiss, modifier = Modifier.size(36.dp)) {
            Icon(Icons.Rounded.Close, "Dismiss", tint = colors.onErrorContainer, modifier = Modifier.size(18.dp))
        }
    }
}

/** First-run setup: three short steps, right where the learner needs it. */
@Composable
private fun SetupCard(saving: Boolean, error: String?, onSave: (String) -> Unit, onOpenAdvanced: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val uri = LocalUriHandler.current
    var key by rememberSaveable { mutableStateOf("") }
    var visible by rememberSaveable { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp).navigationBarsPadding()) {
        IconBadge(Icons.Rounded.AutoAwesome, colors.primary, size = 56.dp)
        Spacer(Modifier.height(16.dp))
        Text("Set up your free AI coach", style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(8.dp))
        Text(
            "The coach runs on Google Gemini. Google gives every account a free API key — no card needed. You only do this once.",
            style = MaterialTheme.typography.bodyLarge,
            color = colors.onSurfaceVariant,
        )
        Spacer(Modifier.height(24.dp))
        Step(1, "Open Google AI Studio and sign in with any Google account.")
        OutlinedButton(onClick = { uri.openUri(GEMINI_KEY_URL) }, modifier = Modifier.padding(start = 40.dp, bottom = 12.dp)) {
            Text("Open AI Studio")
            Spacer(Modifier.width(8.dp))
            Icon(Icons.AutoMirrored.Rounded.OpenInNew, null, Modifier.size(16.dp))
        }
        Step(2, "Tap “Create API key” and copy it.")
        Step(3, "Paste it here:")
        OutlinedTextField(
            value = key,
            onValueChange = { key = it.trim() },
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            placeholder = { Text("AIza…") },
            leadingIcon = { Icon(Icons.Rounded.Key, null) },
            trailingIcon = {
                IconButton(onClick = { visible = !visible }) {
                    Icon(if (visible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, if (visible) "Hide key" else "Show key")
                }
            },
            singleLine = true,
            visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { if (key.isNotBlank()) onSave(key) }),
            isError = error != null,
            supportingText = { error?.let { Text(it) } },
            shape = MaterialTheme.shapes.medium,
        )
        Spacer(Modifier.height(12.dp))
        Button(
            onClick = rememberHapticClick { onSave(key) },
            enabled = key.length >= 20 && !saving,
            modifier = Modifier.fillMaxWidth().height(52.dp),
            shape = MaterialTheme.shapes.medium,
        ) {
            if (saving) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = colors.onPrimary)
                Spacer(Modifier.width(12.dp))
                Text("Checking key…")
            } else {
                Text("Save and start")
            }
        }
        Spacer(Modifier.height(16.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Lock, null, tint = colors.onSurfaceVariant, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                "Your key is encrypted on this phone and only ever sent to Google.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
            )
        }
        TextButton(onClick = onOpenAdvanced, modifier = Modifier.padding(top = 8.dp)) { Text("Use a coach server instead") }
    }
}

@Composable
private fun Step(n: Int, text: String) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(28.dp).background(colors.primaryContainer, CircleShape), contentAlignment = Alignment.Center) {
            Text(n.toString(), style = MaterialTheme.typography.labelLarge, color = colors.onPrimaryContainer)
        }
        Spacer(Modifier.width(12.dp))
        Text(text, style = MaterialTheme.typography.bodyLarge)
    }
}
