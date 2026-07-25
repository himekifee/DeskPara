package ai.deskpara.waterbar.dock.legacy

import ai.deskpara.waterbar.contracts.EarAction
import ai.deskpara.waterbar.dock.LegacyEarAction
import ai.deskpara.waterbar.dock.LegacyEarTransport
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout

@OptIn(ExperimentalCoroutinesApi::class)
@Timeout(5)
class LegacyEarClientTest {
    private val dispatcher = UnconfinedTestDispatcher()
    private val scope = TestScope(dispatcher)

    @Test
    fun preparedConnectionDoesNotMoveEars() = runBlocking(dispatcher) {
        val link = FakeLink()
        val client = LegacyEarClient(scope, FakePlatform(links = ArrayDeque(listOf(link))))

        assertEquals(LegacyEarResult.Prepared, client.prepareForSession())
        assertTrue(link.writes.isEmpty())
    }

    @Test
    fun catalogActionWritesTimedSetPoseFrames() = runBlocking(dispatcher) {
        val link = FakeLink()
        var elapsedMs = 0L
        val client = LegacyEarClient(
            scope = scope,
            platform = FakePlatform(links = ArrayDeque(listOf(link))),
            elapsedRealtimeMs = { elapsedMs },
            wait = { elapsedMs += it },
        )

        val result = client.playAction(EarAction.HAPPY)

        assertEquals(LegacyEarResult.TimelineAccepted(EarAction.HAPPY, 16), result)
        assertEquals("ca1937509265", link.writes.first().packet.toHex())
        assertEquals("ca195a506f65", link.writes.last().packet.toHex())
        assertEquals(3_000L, elapsedMs)
    }

    @Test
    fun resetOnlyProductionAdmissionFailsClosedWithoutPhysicalCompletion() = runBlocking(dispatcher) {
        val link = FakeLink()
        val platform = FakePlatform(links = ArrayDeque(listOf(link)))
        val client = LegacyEarClient(scope, platform)

        val result = client.send(LegacyEarAction.HAPPY)

        assertEquals(
            LegacyEarResult.TransportAccepted(LegacyEarAction.RELAX, qualificationFallback = true),
            result,
        )
        assertArrayEquals(hex("ca110000"), link.writes.single().packet)
        assertEquals(LegacyEarTransport.ANDROID_WRITE_TYPE_DEFAULT, link.writes.single().writeType)
        assertEquals(LegacyEarTransport.DEVICE_NAME, platform.scannedName)
        assertEquals(LegacyEarTransport.SERVICE_UUID, link.serviceUuid)
        assertEquals(LegacyEarTransport.RX_UUID, link.characteristicUuid)
        assertFalse(result.javaClass.simpleName.contains("Completed"))
    }

    @Test
    fun verifiedAdmissionSendsSemanticPacketButReportsTransportOnly() = runBlocking(dispatcher) {
        val link = FakeLink()
        val client = LegacyEarClient(
            scope,
            FakePlatform(links = ArrayDeque(listOf(link))),
            LegacyEarAdmission.verifiedForTests(setOf(LegacyEarAction.LISTEN)),
        )

        val result = client.send(LegacyEarAction.LISTEN)

        assertEquals(
            LegacyEarResult.TransportAccepted(LegacyEarAction.LISTEN, qualificationFallback = false),
            result,
        )
        assertArrayEquals(hex("ca130000"), link.writes.single().packet)
    }

    @Test
    fun scanConnectAndDiscoveryFailuresPreserveTypedReasonAndCloseExactlyOnce() = runBlocking(dispatcher) {
        val denied = LegacyEarClient(
            scope,
            FakePlatform(scanFailure = LegacyEarFailure.PERMISSION_DENIED),
        )
        assertEquals(
            LegacyEarResult.Failed(LegacyEarFailure.PERMISSION_DENIED),
            denied.send(LegacyEarAction.RELAX),
        )

        val missing = FakeLink(discovery = LegacyDiscoveryResult.Failed(LegacyEarFailure.SERVICE_MISSING))
        val missingClient = LegacyEarClient(scope, FakePlatform(links = ArrayDeque(listOf(missing))))
        assertEquals(
            LegacyEarResult.Failed(LegacyEarFailure.SERVICE_MISSING),
            missingClient.send(LegacyEarAction.RELAX),
        )
        assertEquals(1, missing.closeCalls)

        val writeFailure = FakeLink(writeResults = ArrayDeque(listOf(false)))
        val writeClient = LegacyEarClient(scope, FakePlatform(links = ArrayDeque(listOf(writeFailure))))
        assertEquals(
            LegacyEarResult.Failed(LegacyEarFailure.WRITE_FAILED),
            writeClient.send(LegacyEarAction.RELAX),
        )
        assertEquals(1, writeFailure.closeCalls)
    }

    @Test
    fun unexpectedDisconnectForcesResetBeforeFirstReconnectedActionAndIgnoresStaleCallback() = runBlocking(dispatcher) {
        val first = FakeLink()
        val second = FakeLink()
        val platform = FakePlatform(links = ArrayDeque(listOf(first, second)))
        val client = LegacyEarClient(
            scope,
            platform,
            LegacyEarAdmission.verifiedForTests(setOf(LegacyEarAction.HAPPY)),
        )
        client.send(LegacyEarAction.HAPPY)

        first.disconnect()
        await { client.state.value == LegacyEarTransportState.DISCONNECTED }
        assertEquals(1, first.closeCalls)

        val result = client.send(LegacyEarAction.HAPPY)

        assertInstanceOf(LegacyEarResult.TransportAccepted::class.java, result)
        assertEquals(listOf("ca110000", "ca120000"), second.writes.map { it.packet.toHex() })
        first.disconnect()
        yield()
        assertEquals(LegacyEarTransportState.READY, client.state.value)
        assertEquals(0, second.closeCalls)
    }

    @Test
    fun oneSlotQueueReplacesOlderPendingPose() = runBlocking(dispatcher) {
        val release = CompletableDeferred<Unit>()
        val link = FakeLink(firstWriteRelease = release)
        val client = LegacyEarClient(
            scope,
            FakePlatform(links = ArrayDeque(listOf(link))),
            LegacyEarAdmission.verifiedForTests(
                setOf(LegacyEarAction.ALERT, LegacyEarAction.HAPPY, LegacyEarAction.LISTEN),
            ),
        )

        val initial = async { client.send(LegacyEarAction.ALERT) }
        link.firstWriteStarted.await()
        assertEquals(LegacyEarResult.Queued, client.send(LegacyEarAction.HAPPY))
        assertEquals(LegacyEarResult.Queued, client.send(LegacyEarAction.LISTEN))
        release.complete(Unit)
        initial.await()

        assertEquals(listOf("ca170000", "ca130000"), link.writes.map { it.packet.toHex() })
    }

    @Test
    fun controlledDisconnectBestEffortResetsThenClosesAndCloseIsIdempotent() = runBlocking(dispatcher) {
        val link = FakeLink()
        val client = LegacyEarClient(scope, FakePlatform(links = ArrayDeque(listOf(link))))
        client.send(LegacyEarAction.RELAX)

        client.disconnectControlled()
        client.close()
        client.close()

        assertEquals(listOf("ca110000", "ca110000"), link.writes.map { it.packet.toHex() })
        assertEquals(1, link.closeCalls)
        assertEquals(LegacyEarTransportState.CLOSED, client.state.value)
        assertEquals(LegacyEarResult.Failed(LegacyEarFailure.CLOSED), client.send(LegacyEarAction.RELAX))
    }

    @Test
    fun closeDuringWriteRejectsLateTransportAcceptanceAndCannotRestoreReady() = runBlocking(dispatcher) {
        val release = CompletableDeferred<Unit>()
        val link = FakeLink(firstWriteRelease = release)
        val client = LegacyEarClient(scope, FakePlatform(links = ArrayDeque(listOf(link))))

        val pending = async { client.send(LegacyEarAction.RELAX) }
        link.firstWriteStarted.await()
        client.close()
        release.complete(Unit)

        assertEquals(LegacyEarResult.Failed(LegacyEarFailure.CLOSED), pending.await())
        assertEquals(LegacyEarTransportState.CLOSED, client.state.value)
        assertEquals(1, link.closeCalls)
    }

    private suspend fun await(condition: () -> Boolean) {
        repeat(100) {
            if (condition()) return
            yield()
        }
        throw AssertionError("condition not reached")
    }

    private class FakePlatform(
        private val links: ArrayDeque<FakeLink> = ArrayDeque(),
        private val scanFailure: LegacyEarFailure? = null,
        private val connectFailure: LegacyEarFailure? = null,
    ) : LegacyBlePlatform {
        var scannedName: String? = null

        override suspend fun scan(deviceName: String): LegacyBleScanResult {
            scannedName = deviceName
            return scanFailure?.let(LegacyBleScanResult::Failed)
                ?: LegacyBleScanResult.Found(LegacyBleDevice("synthetic-device"))
        }

        override suspend fun connect(device: LegacyBleDevice): LegacyBleConnectResult =
            connectFailure?.let(LegacyBleConnectResult::Failed)
                ?: LegacyBleConnectResult.Connected(links.removeFirst())
    }

    private class FakeLink(
        private val discovery: LegacyDiscoveryResult = LegacyDiscoveryResult.Ready,
        private val writeResults: ArrayDeque<Boolean> = ArrayDeque(),
        private val firstWriteRelease: CompletableDeferred<Unit>? = null,
    ) : LegacyGattLink {
        data class Write(val packet: ByteArray, val writeType: Int)

        val writes = CopyOnWriteArrayList<Write>()
        val firstWriteStarted = CompletableDeferred<Unit>()
        var serviceUuid: String? = null
        var characteristicUuid: String? = null
        var closeCalls = 0
        private var disconnectListener: () -> Unit = {}

        override suspend fun discover(serviceUuid: String, characteristicUuid: String): LegacyDiscoveryResult {
            this.serviceUuid = serviceUuid
            this.characteristicUuid = characteristicUuid
            return discovery
        }

        override suspend fun write(characteristicUuid: String, packet: ByteArray, writeType: Int): Boolean {
            writes += Write(packet.copyOf(), writeType)
            if (writes.size == 1) {
                firstWriteStarted.complete(Unit)
                firstWriteRelease?.await()
            }
            return if (writeResults.isEmpty()) true else writeResults.removeFirst()
        }

        override fun setUnexpectedDisconnectListener(listener: () -> Unit) {
            disconnectListener = listener
        }

        fun disconnect() = disconnectListener()

        override fun close() {
            closeCalls += 1
        }
    }
}

private fun hex(value: String): ByteArray = value.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it.toInt() and 0xff) }
