package com.easyenglish.app.feature.call

import android.content.ClipData
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeDown
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material.icons.rounded.CallEnd
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.easyenglish.app.container
import com.easyenglish.app.ui.components.LocalSnackbar
import com.easyenglish.app.ui.components.rememberHapticClick
import com.easyenglish.app.ui.theme.CallBackground
import com.easyenglish.app.ui.theme.CallSurface
import com.easyenglish.app.ui.theme.LiveGreen
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

private val Accent = Color(0xFF7DD3FC)
private val Muted = Color(0xFF94A3B8)
private val Danger = Color(0xFFEF4444)
private val Avatar = Color(0xFF4F46E5)

@Composable
fun CallScreen(mode: CallMode, onClose: () -> Unit) {
    val vm: CallViewModel = viewModel {
        val c = container
        CallViewModel(mode, c.settings, c::signalingConnector, c::fallbackConnector, c.webRtc, c.callEnvironment, c.appScope)
    }
    val state by vm.state.collectAsStateWithLifecycle()
    var showSas by rememberSaveable { mutableStateOf(false) }
    val phase = state.phase
    val inCall = phase is CallPhase.Connected || phase is CallPhase.Reconnecting

    KeepScreenOnWithLightStatusBar()
    BackHandler {
        if (phase is CallPhase.Ended) onClose() else vm.hangUp()
    }

    Box(Modifier.fillMaxSize().background(CallBackground).safeDrawingPadding()) {
        AnimatedContent(
            targetState = phase,
            contentKey = { it::class },
            transitionSpec = { (fadeIn(tween(350)) + scaleIn(tween(350), 0.94f)) togetherWith fadeOut(tween(150)) },
            modifier = Modifier.align(Alignment.Center).padding(horizontal = 24.dp),
            label = "callPhase",
        ) { p ->
            when (p) {
                CallPhase.Joining -> Status(icon = null, title = "Connecting…", subtitle = null)
                CallPhase.Matching -> Searching()
                is CallPhase.WaitingForFriend -> WaitingForFriend(p.code)
                is CallPhase.Connecting -> Partner(p.partner, subtitle = "Connecting audio…", seconds = null)
                is CallPhase.Connected -> Partner(p.partner, subtitle = "Peer-to-peer audio", seconds = vm.seconds)
                is CallPhase.Reconnecting -> Partner(p.partner, subtitle = "Reconnecting…", seconds = vm.seconds)
                is CallPhase.Ended -> Ended(p, onRetry = vm::retry, onClose = onClose)
            }
        }

        AnimatedVisibility(inCall && state.sas != null, enter = fadeIn() + slideInVertically { -it }, modifier = Modifier.align(Alignment.TopCenter)) {
            state.sas?.let { sas -> SasChip(sas, onClick = { showSas = true }) }
        }

        AnimatedVisibility(phase !is CallPhase.Ended, enter = fadeIn() + slideInVertically { it }, modifier = Modifier.align(Alignment.BottomCenter)) {
            Controls(
                muted = state.muted,
                speakerOn = state.speakerOn,
                showToggles = phase is CallPhase.Connecting || inCall,
                onMute = vm::toggleMute,
                onSpeaker = vm::toggleSpeaker,
                onEnd = vm::hangUp,
            )
        }
    }

    if (showSas) state.sas?.let { SasDialog(it) { showSas = false } }
}

/** The call stage is always dark: keep the display awake and the status bar icons light. */
@Composable
private fun KeepScreenOnWithLightStatusBar() {
    val view = LocalView.current
    val window = LocalActivity.current?.window
    DisposableEffect(view, window) {
        view.keepScreenOn = true
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        val wasLight = controller?.isAppearanceLightStatusBars
        controller?.isAppearanceLightStatusBars = false
        controller?.isAppearanceLightNavigationBars = false
        onDispose {
            view.keepScreenOn = false
            if (wasLight != null) {
                controller.isAppearanceLightStatusBars = wasLight
                controller.isAppearanceLightNavigationBars = wasLight
            }
        }
    }
}

@Composable
private fun Status(icon: ImageVector?, title: String, subtitle: String?) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        if (icon != null) {
            Icon(icon, null, tint = Muted, modifier = Modifier.size(48.dp))
            Spacer(Modifier.height(16.dp))
        }
        Text(title, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        subtitle?.let {
            Spacer(Modifier.height(8.dp))
            Text(it, color = Muted, fontSize = 15.sp, textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun Searching() {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        PulseRings(Modifier.size(200.dp), color = LiveGreen) {
            Box(Modifier.size(84.dp).background(LiveGreen.copy(alpha = 0.18f), CircleShape), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Mic, null, tint = LiveGreen, modifier = Modifier.size(36.dp))
            }
        }
        Spacer(Modifier.height(24.dp))
        Text("Finding a partner…", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(6.dp))
        Text("You'll be connected as soon as another learner is looking.", color = Muted, fontSize = 15.sp, textAlign = TextAlign.Center)
    }
}

@Composable
private fun WaitingForFriend(code: String) {
    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val message = "Let's practice English together! Open EasyEnglish → Voice call → Have a code? and enter: $code"
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text("Share this code with your friend", color = Muted, fontSize = 15.sp)
        Spacer(Modifier.height(16.dp))
        Text(
            code.chunked(3).joinToString(" "),
            color = Color.White,
            fontSize = 44.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            letterSpacing = 4.sp,
            modifier = Modifier
                .background(CallSurface, RoundedCornerShape(20.dp))
                .padding(horizontal = 28.dp, vertical = 16.dp),
        )
        Spacer(Modifier.height(20.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            FilledTonalButton(onClick = {
                context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, message), "Invite a friend"))
            }) {
                Icon(Icons.Rounded.Share, null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Share")
            }
            OutlinedButton(onClick = {
                scope.launch {
                    clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("Room code", code)))
                    snackbar.showSnackbar("Code copied")
                }
            }) {
                Icon(Icons.Rounded.ContentCopy, null, Modifier.size(18.dp), tint = Color.White)
                Spacer(Modifier.width(8.dp))
                Text("Copy", color = Color.White)
            }
        }
        Spacer(Modifier.height(32.dp))
        PulseRings(Modifier.size(72.dp), color = LiveGreen) {}
        Spacer(Modifier.height(8.dp))
        Text("Waiting for your friend to join…", color = Muted, fontSize = 14.sp)
    }
}

@Composable
private fun Partner(name: String, subtitle: String, seconds: StateFlow<Int>?) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        PulseRings(Modifier.size(220.dp), color = Avatar) {
            Box(Modifier.size(112.dp).background(Avatar, CircleShape), contentAlignment = Alignment.Center) {
                Text(name.firstOrNull()?.uppercase() ?: "?", color = Color.White, fontSize = 44.sp, fontWeight = FontWeight.Bold)
            }
        }
        Spacer(Modifier.height(20.dp))
        Text(name, color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).background(if (seconds != null) LiveGreen else Muted, CircleShape))
            Spacer(Modifier.width(8.dp))
            Text(subtitle, color = Muted, fontSize = 15.sp)
        }
        if (seconds != null) {
            Spacer(Modifier.height(10.dp))
            CallTimer(seconds)
        }
    }
}

/** Only this composable recomposes every second. */
@Composable
private fun CallTimer(seconds: StateFlow<Int>) {
    val value by seconds.collectAsStateWithLifecycle()
    Text(CallViewModel.formatDuration(value), color = Accent, fontSize = 18.sp, fontWeight = FontWeight.Medium, letterSpacing = 1.5.sp)
}

@Composable
private fun Ended(phase: CallPhase.Ended, onRetry: () -> Unit, onClose: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Status(
            icon = if (phase.canRetry) Icons.Rounded.WifiOff else null,
            title = phase.title,
            subtitle = listOfNotNull(
                phase.detail,
                phase.seconds.takeIf { it > 0 }?.let { "Talk time ${CallViewModel.formatDuration(it)}" },
            ).joinToString("\n").ifEmpty { null },
        )
        Spacer(Modifier.height(28.dp))
        if (phase.canRetry) {
            Button(onClick = rememberHapticClick(onRetry), modifier = Modifier.width(220.dp).height(52.dp)) { Text("Try again") }
            Spacer(Modifier.height(8.dp))
            TextButton(onClick = onClose) { Text("Back", color = Color.White) }
        } else {
            Button(onClick = rememberHapticClick(onClose), modifier = Modifier.width(220.dp).height(52.dp)) { Text("Done") }
        }
    }
}

/** Expanding rings drawn in the draw phase — smooth without recomposing. */
@Composable
private fun PulseRings(modifier: Modifier, color: Color, content: @Composable () -> Unit) {
    val transition = rememberInfiniteTransition(label = "pulse")
    val t by transition.animateFloat(0f, 1f, infiniteRepeatable(tween(2000, easing = LinearEasing), RepeatMode.Restart), label = "pulseT")
    Box(
        modifier.drawBehind {
            val base = size.minDimension * 0.26f
            val reach = size.minDimension * 0.5f - base
            for (offset in listOf(0f, 0.5f)) {
                val p = (t + offset) % 1f
                drawCircle(color.copy(alpha = 0.3f * (1f - p)), radius = base + reach * p)
            }
        },
        contentAlignment = Alignment.Center,
    ) { content() }
}

@Composable
private fun SasChip(sas: SasCode, onClick: () -> Unit) {
    Row(
        Modifier
            .padding(top = 12.dp)
            .background(Color.Black.copy(alpha = 0.35f), RoundedCornerShape(18.dp))
            .border(1.dp, LiveGreen.copy(alpha = 0.5f), RoundedCornerShape(18.dp))
            .clickable(onClickLabel = "Verify encryption", onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Lock, null, tint = LiveGreen, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(8.dp))
        Text("${sas.digits}  ${sas.emojiString}", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun Controls(muted: Boolean, speakerOn: Boolean, showToggles: Boolean, onMute: () -> Unit, onSpeaker: () -> Unit, onEnd: () -> Unit) {
    Row(
        Modifier
            .padding(horizontal = 24.dp, vertical = 28.dp)
            .fillMaxWidth()
            .background(CallSurface.copy(alpha = 0.92f), RoundedCornerShape(36.dp))
            .padding(vertical = 14.dp, horizontal = 20.dp),
        horizontalArrangement = if (showToggles) Arrangement.SpaceEvenly else Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (showToggles) {
            ToggleButton(muted, if (muted) Icons.Rounded.MicOff else Icons.Rounded.Mic, if (muted) "Unmute" else "Mute", Danger, onMute)
        }
        FilledIconButton(
            onClick = rememberHapticClick(onEnd),
            modifier = Modifier.size(64.dp),
            colors = IconButtonDefaults.filledIconButtonColors(containerColor = Danger, contentColor = Color.White),
        ) { Icon(Icons.Rounded.CallEnd, contentDescription = if (showToggles) "End call" else "Cancel", modifier = Modifier.size(30.dp)) }
        if (showToggles) {
            ToggleButton(
                speakerOn,
                if (speakerOn) Icons.AutoMirrored.Rounded.VolumeUp else Icons.AutoMirrored.Rounded.VolumeDown,
                if (speakerOn) "Speaker on" else "Speaker off",
                Accent,
                onSpeaker,
            )
        }
    }
}

@Composable
private fun ToggleButton(on: Boolean, icon: ImageVector, label: String, onColor: Color, onClick: () -> Unit) {
    val tint by animateColorAsState(if (on) onColor else Color.White, label = "toggleTint")
    val bg by animateColorAsState(if (on) onColor.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.06f), label = "toggleBg")
    IconButton(
        onClick = rememberHapticClick(onClick),
        modifier = Modifier.size(52.dp),
        colors = IconButtonDefaults.iconButtonColors(containerColor = bg),
    ) { Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(26.dp)) }
}

@Composable
private fun SasDialog(sas: SasCode, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Outlined.VerifiedUser, null, tint = MaterialTheme.colorScheme.primary) },
        title = { Text("Check your connection is private") },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Ask your partner to read their code aloud. If it matches yours, nobody else can hear you.")
                Spacer(Modifier.height(16.dp))
                Text(
                    "${sas.digits}   ${sas.emojiString}",
                    modifier = Modifier
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest, RoundedCornerShape(12.dp))
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("It matches") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}
