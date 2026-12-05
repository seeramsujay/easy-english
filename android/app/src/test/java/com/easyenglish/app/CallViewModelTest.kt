package com.easyenglish.app

import com.easyenglish.app.feature.call.CallEnvironment
import com.easyenglish.app.feature.call.CallMode
import com.easyenglish.app.feature.call.CallPhase
import com.easyenglish.app.feature.call.CallViewModel
import com.easyenglish.app.feature.call.MediaEvent
import com.easyenglish.app.feature.call.MediaSession
import com.easyenglish.app.feature.call.MediaState
import com.easyenglish.app.feature.call.SasCode
import com.easyenglish.app.feature.call.SignalEvent
import com.easyenglish.app.feature.call.SignalingConnection
import com.easyenglish.app.feature.call.SignalingConnector
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CallViewModelTest {
    private lateinit var main: TestDispatcher

    private class FakeConnection(val path: String) : SignalingConnection {
        val incoming = Channel<SignalEvent>(Channel.UNLIMITED)
        val sent = mutableListOf<JsonObject>()
        var closed = false
        override val events: Flow<SignalEvent> = incoming.receiveAsFlow()
        override fun sendSignal(data: JsonObject) { sent += data }
        override fun close() {
            closed = true
            incoming.close()
        }
    }

    private class FakeMedia : MediaSession {
        val flow = MutableSharedFlow<MediaEvent>(extraBufferCapacity = 16)
        var offered = false
        var micOff = false
        var closed = false
        val handled = mutableListOf<JsonObject>()
        override val events: Flow<MediaEvent> = flow
        override suspend fun createOffer() {
            offered = true
            flow.emit(MediaEvent.LocalSignal(buildJsonObject { put("sdp", JsonPrimitive("offer")) }))
        }
        override suspend fun handleSignal(data: JsonObject) { handled += data }
        override fun setMuted(muted: Boolean) { micOff = muted }
        override fun sas() = SasCode("1234", listOf("🐱", "🚀", "🌟", "🍎"))
        override fun close() { closed = true }
    }

    private class FakeEnvironment : CallEnvironment {
        var started = false
        var stopped = false
        var speaker: Boolean? = null
        override fun start(partnerName: String, speakerOn: Boolean) { started = true; speaker = speakerOn }
        override fun setSpeaker(on: Boolean) { speaker = on }
        override fun stop() { stopped = true }
    }

    private val connections = mutableListOf<FakeConnection>()
    private val media = FakeMedia()
    private val env = FakeEnvironment()
    private val settings = memorySettings()

    @Before fun setUp() {
        main = StandardTestDispatcher()
        Dispatchers.setMain(main)
    }

    @After fun tearDown() = Dispatchers.resetMain()

    private val backups = mutableListOf<FakeConnection>()

    private fun TestScope.vm(mode: CallMode, withBackup: Boolean = false) = CallViewModel(
        mode = mode,
        settingsRepo = settings,
        connectorFor = { SignalingConnector { path -> FakeConnection(path).also { connections += it } } },
        fallbackFor = { if (withBackup) SignalingConnector { path -> FakeConnection(path).also { backups += it } } else null },
        media = { media },
        environment = env,
        appScope = backgroundScope,
        connectTimeoutMs = 10_000,
    )

    @Test
    fun `creating a room shows the code, then connects when a friend joins`() = runTest(main) {
        settings.update { it.copy(displayName = "Asha") }
        val vm = vm(CallMode.CreateRoom)
        runCurrent()
        val room = connections.single()
        assertTrue(room.path.startsWith("/room/"))
        assertTrue(room.path.endsWith("?name=Asha"))
        room.incoming.send(SignalEvent.Welcome(isHost = true))
        runCurrent()
        val code = (vm.state.value.phase as CallPhase.WaitingForFriend).code
        assertTrue(room.path.contains(code))

        room.incoming.send(SignalEvent.PeerJoined("Ben"))
        runCurrent()
        assertEquals(CallPhase.Connecting("Ben"), vm.state.value.phase)
        assertTrue("host makes the offer", media.offered)
        assertTrue(env.started)
        assertEquals(1, room.sent.size)

        media.flow.emit(MediaEvent.State(MediaState.CONNECTED))
        runCurrent()
        assertEquals(CallPhase.Connected("Ben"), vm.state.value.phase)
        assertEquals("1234", vm.state.value.sas!!.digits)

        advanceTimeBy(65_000)
        runCurrent()
        assertEquals(65, vm.seconds.value)
        vm.hangUp()
        runCurrent()
        val ended = vm.state.value.phase as CallPhase.Ended
        assertFalse(ended.canRetry)
        assertTrue(room.closed && media.closed && env.stopped)
        advanceUntilIdle()
        assertEquals(1, settings.progress.first().callMinutes)
    }

    @Test
    fun `a guest answers instead of offering and relays signals`() = runTest(main) {
        val vm = vm(CallMode.JoinRoom("ABC234"))
        runCurrent()
        val room = connections.single()
        assertTrue(room.path.startsWith("/room/ABC234"))
        room.incoming.send(SignalEvent.Welcome(isHost = false))
        room.incoming.send(SignalEvent.PeerJoined("Asha"))
        val offer = buildJsonObject { put("sdp", JsonPrimitive("x")) }
        room.incoming.send(SignalEvent.Signal(offer))
        runCurrent()
        assertFalse(media.offered)
        assertEquals(listOf(offer), media.handled)
        assertEquals(CallPhase.Connecting("Asha"), vm.state.value.phase)
    }

    @Test
    fun `random mode waits in the lobby then joins the matched room`() = runTest(main) {
        val vm = vm(CallMode.Random)
        runCurrent()
        assertEquals(CallPhase.Matching, vm.state.value.phase)
        val lobby = connections.single()
        assertEquals("/match", lobby.path)
        lobby.incoming.send(SignalEvent.Matched("MXYZ2345"))
        runCurrent()
        assertTrue(lobby.closed)
        assertTrue(connections[1].path.startsWith("/room/MXYZ2345"))
        connections[1].incoming.send(SignalEvent.Welcome(isHost = true))
        runCurrent()
        assertTrue("random rooms don't show a code", vm.state.value.phase !is CallPhase.WaitingForFriend)
    }

    @Test
    fun `a full room ends without retry`() = runTest(main) {
        val vm = vm(CallMode.JoinRoom("ABC234"))
        runCurrent()
        connections.single().incoming.send(SignalEvent.RoomFull)
        runCurrent()
        val ended = vm.state.value.phase as CallPhase.Ended
        assertEquals("That room is full", ended.title)
        assertFalse(ended.canRetry)
    }

    @Test
    fun `audio that never connects times out with a network hint and can retry`() = runTest(main) {
        val vm = vm(CallMode.JoinRoom("ABC234"))
        runCurrent()
        connections.single().incoming.send(SignalEvent.PeerJoined("Asha"))
        runCurrent()
        advanceTimeBy(10_001)
        runCurrent()
        val ended = vm.state.value.phase as CallPhase.Ended
        assertTrue(ended.canRetry)
        assertEquals(CallViewModel.NAT_HINT, ended.detail)

        vm.retry()
        runCurrent()
        assertEquals(2, connections.size)
    }

    @Test
    fun `partner leaving ends the call and keeps the talk time`() = runTest(main) {
        val vm = vm(CallMode.CreateRoom)
        runCurrent()
        val room = connections.single()
        room.incoming.send(SignalEvent.Welcome(true))
        room.incoming.send(SignalEvent.PeerJoined("Ben"))
        runCurrent()
        media.flow.emit(MediaEvent.State(MediaState.CONNECTED))
        advanceTimeBy(5_000)
        runCurrent()
        room.incoming.send(SignalEvent.PeerLeft)
        runCurrent()
        val ended = vm.state.value.phase as CallPhase.Ended
        assertEquals("Call ended", ended.title)
        assertEquals(5, ended.seconds)
    }

    @Test
    fun `mute and speaker reach the media and audio routing`() = runTest(main) {
        val vm = vm(CallMode.CreateRoom)
        runCurrent()
        connections.single().incoming.send(SignalEvent.PeerJoined("Ben"))
        runCurrent()
        vm.toggleMute()
        vm.toggleSpeaker()
        assertTrue(media.micOff)
        assertEquals(false, env.speaker)
        assertTrue(vm.state.value.muted)
    }

    @Test
    fun `relay-only without TURN refuses to start`() = runTest(main) {
        settings.update { it.copy(relayOnly = true) }
        val vm = vm(CallMode.CreateRoom)
        advanceUntilIdle()
        assertTrue(vm.state.value.phase is CallPhase.Ended)
        assertTrue(connections.isEmpty())
    }

    @Test
    fun `an unreachable server fails over to the backup relay with the same room code`() = runTest(main) {
        val vm = vm(CallMode.CreateRoom, withBackup = true)
        runCurrent()
        val primary = connections.single()
        primary.incoming.send(SignalEvent.Failed("Couldn't reach the call server."))
        runCurrent()
        val backup = backups.single()
        assertEquals("same room on both relays", primary.path, backup.path)
        backup.incoming.send(SignalEvent.Welcome(isHost = true))
        runCurrent()
        assertTrue(vm.state.value.phase is CallPhase.WaitingForFriend)
    }

    @Test
    fun `problems after the server answered do not fail over`() = runTest(main) {
        val vm = vm(CallMode.JoinRoom("ABC234"), withBackup = true)
        runCurrent()
        connections.single().incoming.send(SignalEvent.RoomFull)
        runCurrent()
        assertTrue(vm.state.value.phase is CallPhase.Ended)
        assertTrue(backups.isEmpty())
    }

    @Test
    fun `random matching fails over to the backup lobby`() = runTest(main) {
        val vm = vm(CallMode.Random, withBackup = true)
        runCurrent()
        connections.single().incoming.send(SignalEvent.Failed("down"))
        runCurrent()
        val lobby = backups.single()
        assertEquals("/match", lobby.path)
        lobby.incoming.send(SignalEvent.Matched("MABCDEFG"))
        runCurrent()
        assertTrue("room joined on the relay that matched", backups[1].path.startsWith("/room/MABCDEFG"))
        assertEquals(1, connections.size)
    }

    @Test
    fun `without a backup an unreachable server ends with retry`() = runTest(main) {
        val vm = vm(CallMode.CreateRoom)
        runCurrent()
        connections.single().incoming.send(SignalEvent.Failed("down"))
        runCurrent()
        assertTrue((vm.state.value.phase as CallPhase.Ended).canRetry)
    }
}
