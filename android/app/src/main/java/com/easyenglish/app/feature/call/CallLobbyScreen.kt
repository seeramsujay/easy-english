package com.easyenglish.app.feature.call

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.AddIcCall
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.easyenglish.app.ui.components.IconBadge
import com.easyenglish.app.ui.components.PressableCard
import com.easyenglish.app.ui.components.SectionTitle
import com.easyenglish.app.ui.components.rememberHapticClick
import com.easyenglish.app.ui.components.rememberMicPermission

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CallLobbyScreen(
    callsReady: Boolean,
    viaPublicRelay: Boolean,
    onBack: () -> Unit,
    onStart: (CallMode) -> Unit,
    onOpenAdvanced: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val requestMic = rememberMicPermission()
    var code by rememberSaveable { mutableStateOf("") }
    val start: (CallMode) -> Unit = { mode -> requestMic { ok -> if (ok) onStart(mode) } }

    Scaffold(
        containerColor = colors.background,
        topBar = {
            TopAppBar(
                title = { Text("Voice call") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = colors.background),
            )
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (!callsReady) {
                NotConfigured(onOpenAdvanced)
                return@Column
            }

            SectionTitle("With a friend", Modifier.padding(top = 4.dp))
            Option(
                icon = Icons.Rounded.AddIcCall,
                title = "Create a room",
                body = "Get a 6-letter code and share it with a friend.",
                onClick = { start(CallMode.CreateRoom) },
            )
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(colors.surfaceContainerLowest, MaterialTheme.shapes.large)
                    .padding(20.dp),
            ) {
                Text("Have a code?", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = code,
                        onValueChange = { code = RoomCode.normalize(it) },
                        modifier = Modifier.weight(1f),
                        placeholder = { Text("ABC123", style = codeStyle()) },
                        textStyle = codeStyle(),
                        singleLine = true,
                        shape = MaterialTheme.shapes.medium,
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, imeAction = ImeAction.Go),
                        keyboardActions = KeyboardActions(onGo = { if (RoomCode.isValid(code)) start(CallMode.JoinRoom(code)) }),
                    )
                    Spacer(Modifier.width(12.dp))
                    FilledIconButton(
                        onClick = rememberHapticClick { start(CallMode.JoinRoom(code)) },
                        enabled = RoomCode.isValid(code),
                        modifier = Modifier.size(56.dp),
                    ) { Icon(Icons.AutoMirrored.Rounded.ArrowForward, "Join room") }
                }
            }

            SectionTitle("With someone new", Modifier.padding(top = 12.dp))
            Option(
                icon = Icons.Rounded.Shuffle,
                title = "Random partner",
                body = "Get matched with another learner who's looking right now.",
                onClick = { start(CallMode.Random) },
            )

            if (viaPublicRelay) {
                Row(
                    Modifier
                        .padding(top = 12.dp)
                        .fillMaxWidth()
                        .background(colors.surfaceContainerHigh, MaterialTheme.shapes.medium)
                        .clickable(onClick = onOpenAdvanced)
                        .padding(14.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Icon(Icons.Rounded.Public, null, tint = colors.onSurfaceVariant, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(10.dp))
                    Text(
                        "Connecting through the free public relay (ntfy.sh). Great for trying it out; for many users, set up your own server in Advanced settings.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
            Row(Modifier.padding(top = 12.dp, start = 4.dp, end = 4.dp), verticalAlignment = Alignment.Top) {
                Icon(Icons.Rounded.VerifiedUser, null, tint = colors.primary, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(10.dp))
                Text(
                    "Audio goes directly between the two phones, encrypted end to end. Compare the 4-digit code with your partner to be sure nobody is listening in.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun codeStyle() = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 20.sp, letterSpacing = 4.sp)

@Composable
private fun Option(icon: ImageVector, title: String, body: String, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    PressableCard(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
            IconBadge(icon, colors.secondary, size = 48.dp)
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(body, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            }
            Icon(Icons.AutoMirrored.Rounded.ArrowForward, null, tint = colors.onSurfaceVariant)
        }
    }
}

@Composable
private fun NotConfigured(onOpenAdvanced: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(top = 32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        IconBadge(Icons.Rounded.CloudOff, colors.onSurfaceVariant, size = 64.dp)
        Spacer(Modifier.height(20.dp))
        Text("Calls need a connection server", style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(8.dp))
        Text(
            "Phones find each other through a small, free signaling server (it never hears your audio). " +
                "This build doesn't include one and the public relay is turned off — set one up in Advanced settings.",
            style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurfaceVariant,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        Spacer(Modifier.height(20.dp))
        Button(onClick = onOpenAdvanced) { Text("Open Advanced settings") }
    }
}
