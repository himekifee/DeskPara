package ai.deskpara.waterbar.dock.legacy

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

class AndroidLegacyBlePlatform @Inject constructor(
    @param:ApplicationContext private val context: Context,
) : LegacyBlePlatform {
    private val manager = context.getSystemService(BluetoothManager::class.java)
    private val discovered = ConcurrentHashMap<String, BluetoothDevice>()

    override suspend fun scan(deviceName: String): LegacyBleScanResult {
        if (!context.hasPermission(Manifest.permission.BLUETOOTH_SCAN)) {
            return LegacyBleScanResult.Failed(LegacyEarFailure.PERMISSION_DENIED)
        }
        val scanner = manager.adapter?.takeIf { it.isEnabled }?.bluetoothLeScanner
            ?: return LegacyBleScanResult.Failed(LegacyEarFailure.BLUETOOTH_UNAVAILABLE)
        return withTimeoutOrNull(SCAN_TIMEOUT_MS) {
            suspendCancellableCoroutine { continuation ->
                val finished = AtomicBoolean(false)
                lateinit var callback: ScanCallback
                fun complete(result: LegacyBleScanResult) {
                    if (!finished.compareAndSet(false, true)) return
                    stopScanAfterPermissionRevocation(scanner, callback)
                    if (continuation.isActive) continuation.resume(result)
                }
                callback = object : ScanCallback() {
                    override fun onScanResult(callbackType: Int, result: ScanResult) {
                        val id = result.device.address
                        discovered[id] = result.device
                        complete(LegacyBleScanResult.Found(LegacyBleDevice(id)))
                    }

                    override fun onScanFailed(errorCode: Int) {
                        complete(LegacyBleScanResult.Failed(LegacyEarFailure.DEVICE_NOT_FOUND))
                    }
                }
                continuation.invokeOnCancellation {
                    if (finished.compareAndSet(false, true)) stopScanAfterPermissionRevocation(scanner, callback)
                }
                try {
                    scanner.startScan(
                        listOf(ScanFilter.Builder().setDeviceName(deviceName).build()),
                        ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(),
                        callback,
                    )
                } catch (_: SecurityException) {
                    complete(LegacyBleScanResult.Failed(LegacyEarFailure.PERMISSION_DENIED))
                } catch (_: IllegalStateException) {
                    complete(LegacyBleScanResult.Failed(LegacyEarFailure.BLUETOOTH_UNAVAILABLE))
                }
            }
        } ?: LegacyBleScanResult.Failed(LegacyEarFailure.DEVICE_NOT_FOUND)
    }

    override suspend fun connect(device: LegacyBleDevice): LegacyBleConnectResult {
        if (!context.hasPermission(Manifest.permission.BLUETOOTH_CONNECT)) {
            return LegacyBleConnectResult.Failed(LegacyEarFailure.PERMISSION_DENIED)
        }
        val bluetoothDevice = discovered.remove(device.opaqueId)
            ?: return LegacyBleConnectResult.Failed(LegacyEarFailure.CONNECT_FAILED)
        return AndroidLegacyGattLink.connect(context, bluetoothDevice)
    }

    private fun Context.hasPermission(permission: String): Boolean =
        checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    private fun stopScanAfterPermissionRevocation(
        scanner: android.bluetooth.le.BluetoothLeScanner,
        callback: ScanCallback,
    ) {
        try {
            scanner.stopScan(callback)
        } catch (_: SecurityException) {
            // Permission may be revoked between start and cleanup.
        }
    }

    companion object {
        private const val SCAN_TIMEOUT_MS = 5_000L
    }
}

private class AndroidLegacyGattLink private constructor() : BluetoothGattCallback(), LegacyGattLink {
    private val closed = AtomicBoolean(false)
    private val connectContinuation = AtomicReference<CancellableContinuation<LegacyBleConnectResult>?>(null)
    private val discoveryContinuation = AtomicReference<CancellableContinuation<LegacyDiscoveryResult>?>(null)
    private val writeContinuation = AtomicReference<CancellableContinuation<Boolean>?>(null)
    private var gatt: BluetoothGatt? = null
    private var characteristic: BluetoothGattCharacteristic? = null
    @Volatile private var unexpectedDisconnect: () -> Unit = {}
    @Volatile private var connected = false
    private var expectedServiceUuid = ""
    private var expectedCharacteristicUuid = ""

    override suspend fun discover(serviceUuid: String, characteristicUuid: String): LegacyDiscoveryResult =
        withTimeoutOrNull(DISCOVERY_TIMEOUT_MS) {
            suspendCancellableCoroutine { continuation ->
                expectedServiceUuid = serviceUuid
                expectedCharacteristicUuid = characteristicUuid
                discoveryContinuation.set(continuation)
                continuation.invokeOnCancellation { discoveryContinuation.compareAndSet(continuation, null) }
                val started = try {
                    gatt?.discoverServices() == true
                } catch (_: SecurityException) {
                    false
                }
                if (!started && discoveryContinuation.compareAndSet(continuation, null)) {
                    continuation.resume(LegacyDiscoveryResult.Failed(LegacyEarFailure.SERVICE_MISSING))
                }
            }
        } ?: LegacyDiscoveryResult.Failed(LegacyEarFailure.SERVICE_MISSING)

    override suspend fun write(characteristicUuid: String, packet: ByteArray, writeType: Int): Boolean =
        withTimeoutOrNull(WRITE_TIMEOUT_MS) {
            suspendCancellableCoroutine { continuation ->
                val target = characteristic
                if (target == null || target.uuid.toString() != characteristicUuid) {
                    continuation.resume(false)
                    return@suspendCancellableCoroutine
                }
                writeContinuation.set(continuation)
                continuation.invokeOnCancellation { writeContinuation.compareAndSet(continuation, null) }
                val accepted = try {
                    gatt?.writeCharacteristic(target, packet.copyOf(), writeType) == BluetoothStatusCodes.SUCCESS
                } catch (_: SecurityException) {
                    false
                }
                if (!accepted && writeContinuation.compareAndSet(continuation, null)) continuation.resume(false)
            }
        } ?: false

    override fun setUnexpectedDisconnectListener(listener: () -> Unit) {
        unexpectedDisconnect = listener
    }

    @SuppressLint("MissingPermission")
    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        connected = false
        connectContinuation.getAndSet(null)?.takeIf(CancellableContinuation<*>::isActive)?.resume(
            LegacyBleConnectResult.Failed(LegacyEarFailure.CONNECT_FAILED),
        )
        discoveryContinuation.getAndSet(null)?.takeIf(CancellableContinuation<*>::isActive)?.resume(
            LegacyDiscoveryResult.Failed(LegacyEarFailure.SERVICE_MISSING),
        )
        writeContinuation.getAndSet(null)?.takeIf(CancellableContinuation<*>::isActive)?.resume(false)
        try {
            gatt?.disconnect()
        } catch (_: SecurityException) {
            // Permission may be revoked while a link is active.
        }
        try {
            gatt?.close()
        } catch (_: SecurityException) {
            // Permission may be revoked while a link is active.
        }
        gatt = null
        characteristic = null
    }

    override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
        if (closed.get()) return
        if (status == BluetoothGatt.GATT_SUCCESS && newState == BluetoothProfile.STATE_CONNECTED) {
            connected = true
            connectContinuation.getAndSet(null)?.takeIf(CancellableContinuation<*>::isActive)?.resume(
                LegacyBleConnectResult.Connected(this),
            )
            return
        }
        if (newState == BluetoothProfile.STATE_DISCONNECTED) {
            val wasConnected = connected
            connected = false
            val initial = connectContinuation.getAndSet(null)
            if (initial?.isActive == true) {
                initial.resume(LegacyBleConnectResult.Failed(LegacyEarFailure.CONNECT_FAILED))
            } else if (wasConnected) {
                unexpectedDisconnect()
            }
        }
    }

    override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
        val continuation = discoveryContinuation.getAndSet(null) ?: return
        if (!continuation.isActive) return
        if (status != BluetoothGatt.GATT_SUCCESS) {
            continuation.resume(LegacyDiscoveryResult.Failed(LegacyEarFailure.SERVICE_MISSING))
            return
        }
        val service: BluetoothGattService = gatt.getService(UUID.fromString(expectedServiceUuid)) ?: run {
            continuation.resume(LegacyDiscoveryResult.Failed(LegacyEarFailure.SERVICE_MISSING))
            return
        }
        characteristic = service.getCharacteristic(UUID.fromString(expectedCharacteristicUuid)) ?: run {
            continuation.resume(LegacyDiscoveryResult.Failed(LegacyEarFailure.CHARACTERISTIC_MISSING))
            return
        }
        continuation.resume(LegacyDiscoveryResult.Ready)
    }

    override fun onCharacteristicWrite(
        gatt: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
        status: Int,
    ) {
        writeContinuation.getAndSet(null)?.takeIf(CancellableContinuation<*>::isActive)
            ?.resume(status == BluetoothGatt.GATT_SUCCESS)
    }

    companion object {
        private const val CONNECT_TIMEOUT_MS = 5_000L
        private const val DISCOVERY_TIMEOUT_MS = 3_000L
        private const val WRITE_TIMEOUT_MS = 3_000L
        @Suppress("DEPRECATION")
        suspend fun connect(context: Context, device: BluetoothDevice): LegacyBleConnectResult {
            val link = AndroidLegacyGattLink()
            val result = withTimeoutOrNull(CONNECT_TIMEOUT_MS) {
                suspendCancellableCoroutine { continuation ->
                    link.connectContinuation.set(continuation)
                    continuation.invokeOnCancellation { link.close() }
                    try {
                        link.gatt = device.connectGatt(context, false, link, BluetoothDevice.TRANSPORT_LE)
                        if (link.gatt == null) {
                            link.connectContinuation.set(null)
                            continuation.resume(LegacyBleConnectResult.Failed(LegacyEarFailure.CONNECT_FAILED))
                        }
                    } catch (_: SecurityException) {
                        link.connectContinuation.set(null)
                        continuation.resume(LegacyBleConnectResult.Failed(LegacyEarFailure.PERMISSION_DENIED))
                    }
                }
            }
            if (result == null) link.close()
            return result ?: LegacyBleConnectResult.Failed(LegacyEarFailure.CONNECT_FAILED)
        }
    }
}
