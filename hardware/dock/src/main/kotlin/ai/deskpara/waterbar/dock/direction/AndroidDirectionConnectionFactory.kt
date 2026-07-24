package ai.deskpara.waterbar.dock.direction

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.ParcelUuid
import ai.deskpara.waterbar.dock.DirectionDockTransport
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

class AndroidDirectionConnectionFactory @Inject constructor(
    @param:ApplicationContext private val context: Context,
) : DirectionConnectionFactory {
    override suspend fun open(): DirectionGattLink? {
        if (!context.hasPermission(Manifest.permission.BLUETOOTH_SCAN) ||
            !context.hasPermission(Manifest.permission.BLUETOOTH_CONNECT)
        ) return null
        val manager = context.getSystemService(BluetoothManager::class.java)
        val scanner = manager.adapter?.takeIf { it.isEnabled }?.bluetoothLeScanner ?: return null
        val device = withTimeoutOrNull(SCAN_TIMEOUT_MS) {
            suspendCancellableCoroutine<BluetoothDevice?> { continuation ->
                val finished = AtomicBoolean(false)
                lateinit var callback: ScanCallback
                fun complete(found: BluetoothDevice?) {
                    if (!finished.compareAndSet(false, true)) return
                    stopScan(scanner, callback)
                    if (continuation.isActive) continuation.resume(found)
                }
                callback = object : ScanCallback() {
                    override fun onScanResult(callbackType: Int, result: ScanResult) = complete(result.device)
                    override fun onScanFailed(errorCode: Int) = complete(null)
                }
                continuation.invokeOnCancellation {
                    if (finished.compareAndSet(false, true)) stopScan(scanner, callback)
                }
                try {
                    scanner.startScan(
                        listOf(
                            ScanFilter.Builder()
                                .setServiceUuid(ParcelUuid.fromString(DirectionDockTransport.SERVICE_UUID))
                                .build(),
                        ),
                        ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(),
                        callback,
                    )
                } catch (_: SecurityException) {
                    complete(null)
                } catch (_: IllegalStateException) {
                    complete(null)
                }
            }
        } ?: return null
        return AndroidDirectionGattLink.connect(context, device)
    }

    private fun Context.hasPermission(permission: String): Boolean =
        checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    private fun stopScan(scanner: android.bluetooth.le.BluetoothLeScanner, callback: ScanCallback) {
        try {
            scanner.stopScan(callback)
        } catch (_: SecurityException) {
            // Permission may be revoked between scan start and cleanup.
        }
    }

    companion object {
        private const val SCAN_TIMEOUT_MS = 5_000L
    }
}

private class AndroidDirectionGattLink private constructor() : BluetoothGattCallback(), DirectionGattLink {
    private val closed = AtomicBoolean(false)
    private val connectContinuation = AtomicReference<CancellableContinuation<AndroidDirectionGattLink?>?>(null)
    private val subscriptionContinuation = AtomicReference<CancellableContinuation<Boolean>?>(null)
    private val writeContinuation = AtomicReference<CancellableContinuation<Boolean>?>(null)
    private var gatt: BluetoothGatt? = null
    private var rx: BluetoothGattCharacteristic? = null
    private var tx: BluetoothGattCharacteristic? = null
    private var expectedService = ""
    private var expectedRx = ""
    private var expectedTx = ""
    @Volatile private var notification: (ByteArray) -> Unit = {}
    @Volatile private var disconnected: () -> Unit = {}
    @Volatile private var connected = false

    override suspend fun subscribe(
        serviceUuid: String,
        rxUuid: String,
        txUuid: String,
        onNotification: (ByteArray) -> Unit,
        onDisconnect: () -> Unit,
    ): Boolean = withTimeoutOrNull(SUBSCRIBE_TIMEOUT_MS) {
        suspendCancellableCoroutine { continuation ->
            expectedService = serviceUuid
            expectedRx = rxUuid
            expectedTx = txUuid
            notification = onNotification
            disconnected = onDisconnect
            subscriptionContinuation.set(continuation)
            continuation.invokeOnCancellation { subscriptionContinuation.compareAndSet(continuation, null) }
            val started = try {
                gatt?.discoverServices() == true
            } catch (_: SecurityException) {
                false
            }
            if (!started && subscriptionContinuation.compareAndSet(continuation, null)) continuation.resume(false)
        }
    } ?: false

    override suspend fun write(rxUuid: String, frame: ByteArray): Boolean =
        withTimeoutOrNull(WRITE_TIMEOUT_MS) {
            suspendCancellableCoroutine { continuation ->
                val characteristic = rx
                if (characteristic == null || characteristic.uuid.toString() != rxUuid) {
                    continuation.resume(false)
                    return@suspendCancellableCoroutine
                }
                writeContinuation.set(continuation)
                continuation.invokeOnCancellation { writeContinuation.compareAndSet(continuation, null) }
                val accepted = try {
                    gatt?.writeCharacteristic(
                        characteristic,
                        frame.copyOf(),
                        BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT,
                    ) == BluetoothStatusCodes.SUCCESS
                } catch (_: SecurityException) {
                    false
                }
                if (!accepted && writeContinuation.compareAndSet(continuation, null)) continuation.resume(false)
            }
        } ?: false

    @SuppressLint("MissingPermission")
    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        connected = false
        connectContinuation.getAndSet(null)?.takeIf(CancellableContinuation<*>::isActive)?.resume(null)
        subscriptionContinuation.getAndSet(null)?.takeIf(CancellableContinuation<*>::isActive)?.resume(false)
        writeContinuation.getAndSet(null)?.takeIf(CancellableContinuation<*>::isActive)?.resume(false)
        try {
            gatt?.disconnect()
        } catch (_: SecurityException) {
            // Permission may be revoked while connected.
        }
        try {
            gatt?.close()
        } catch (_: SecurityException) {
            // Permission may be revoked while connected.
        }
        gatt = null
        rx = null
        tx = null
    }

    override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
        if (closed.get()) return
        if (status == BluetoothGatt.GATT_SUCCESS && newState == BluetoothProfile.STATE_CONNECTED) {
            connected = true
            connectContinuation.getAndSet(null)?.takeIf(CancellableContinuation<*>::isActive)?.resume(this)
        } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
            val wasConnected = connected
            connected = false
            val connecting = connectContinuation.getAndSet(null)
            if (connecting?.isActive == true) connecting.resume(null) else if (wasConnected) disconnected()
        }
    }

    @SuppressLint("MissingPermission")
    override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
        if (status != BluetoothGatt.GATT_SUCCESS) return completeSubscription(false)
        val service = gatt.getService(UUID.fromString(expectedService)) ?: return completeSubscription(false)
        val discoveredRx = service.getCharacteristic(UUID.fromString(expectedRx)) ?: return completeSubscription(false)
        val discoveredTx = service.getCharacteristic(UUID.fromString(expectedTx)) ?: return completeSubscription(false)
        if (discoveredRx.properties and BluetoothGattCharacteristic.PROPERTY_WRITE == 0 ||
            discoveredTx.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY == 0
        ) return completeSubscription(false)
        rx = discoveredRx
        tx = discoveredTx
        try {
            if (!gatt.setCharacteristicNotification(discoveredTx, true)) return completeSubscription(false)
            val descriptor = discoveredTx.getDescriptor(CLIENT_CHARACTERISTIC_CONFIG_UUID)
                ?: return completeSubscription(false)
            if (gatt.writeDescriptor(descriptor, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) !=
                BluetoothStatusCodes.SUCCESS
            ) completeSubscription(false)
        } catch (_: SecurityException) {
            completeSubscription(false)
        }
    }

    override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
        completeSubscription(
            descriptor.uuid == CLIENT_CHARACTERISTIC_CONFIG_UUID && status == BluetoothGatt.GATT_SUCCESS,
        )
    }

    override fun onCharacteristicChanged(
        gatt: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
        value: ByteArray,
    ) {
        if (characteristic.uuid.toString() == expectedTx) notification(value.copyOf())
    }

    override fun onCharacteristicWrite(
        gatt: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
        status: Int,
    ) {
        writeContinuation.getAndSet(null)?.takeIf(CancellableContinuation<*>::isActive)
            ?.resume(characteristic.uuid.toString() == expectedRx && status == BluetoothGatt.GATT_SUCCESS)
    }

    private fun completeSubscription(success: Boolean) {
        subscriptionContinuation.getAndSet(null)?.takeIf(CancellableContinuation<*>::isActive)?.resume(success)
    }

    companion object {
        private const val CONNECT_TIMEOUT_MS = 5_000L
        private const val SUBSCRIBE_TIMEOUT_MS = 3_000L
        private const val WRITE_TIMEOUT_MS = 1_000L
        private val CLIENT_CHARACTERISTIC_CONFIG_UUID: UUID =
            UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

        @Suppress("DEPRECATION")
        suspend fun connect(context: Context, device: BluetoothDevice): AndroidDirectionGattLink? {
            val link = AndroidDirectionGattLink()
            val result = withTimeoutOrNull(CONNECT_TIMEOUT_MS) {
                suspendCancellableCoroutine { continuation ->
                    link.connectContinuation.set(continuation)
                    continuation.invokeOnCancellation { link.close() }
                    try {
                        link.gatt = device.connectGatt(context, false, link, BluetoothDevice.TRANSPORT_LE)
                        if (link.gatt == null) {
                            link.connectContinuation.set(null)
                            continuation.resume(null)
                        }
                    } catch (_: SecurityException) {
                        link.connectContinuation.set(null)
                        continuation.resume(null)
                    }
                }
            }
            if (result == null) link.close()
            return result
        }
    }
}
