package com.solutions5060.aria.proximity

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.ParcelUuid
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import com.solutions5060.aria.AppScope
import com.solutions5060.aria.move.CallMoveCoordinator
import com.solutions5060.aria.pbx.StoredPbxAuth
import com.solutions5060.aria.pbx.withAuth
import com.solutions5060.aria.service.EngineManager
import com.solutions5060.aria.service.IncomingCallService
import com.solutions5060.aria.service.PbxApiClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The real clocks. */
internal object SystemBleClock : BleClock {
    override fun wallMillis(): Long = System.currentTimeMillis()
    override fun monoMillis(): Long = SystemClock.elapsedRealtime()
}

/** The PBX calls behind [BleEngine]: every device route names this device by its `sip_instance`. */
internal class PbxBleBackend(private val app: Context) : BleBackend {

    override suspend fun fetchToken(): BleTokenResult = withContext(Dispatchers.IO) {
        try {
            val auth = StoredPbxAuth(app)
            // Read each round: a gateway failover gives this device a new urn.
            val urn = CallMoveCoordinator.sipInstance(app)
            BleTokenResult.Ok(ProximityJson.bleToken(auth.withAuth { PbxApiClient(auth.apiUrl()).bleToken(it, urn) }))
        } catch (e: CancellationException) {
            throw e
        } catch (e: PbxApiClient.HttpException) {
            when (e.code) {
                403 -> BleTokenResult.OptedOut
                404 -> BleTokenResult.NoRegistration
                429 -> BleTokenResult.RateLimited
                else -> BleTokenResult.Failed
            }
        } catch (e: Exception) {
            Log.i(TAG, "Token not fetched: ${e.javaClass.simpleName}")
            BleTokenResult.Failed
        }
    }

    override suspend fun report(networkHash: String?, seen: List<BleSeen>): BleReportResult = withContext(Dispatchers.IO) {
        try {
            val auth = StoredPbxAuth(app)
            val urn = CallMoveCoordinator.sipInstance(app)
            auth.withAuth { PbxApiClient(auth.apiUrl()).reportProximity(it, urn, ProximityJson.proximityBody(networkHash, seen)) }
            BleReportResult.Ok
        } catch (e: CancellationException) {
            throw e
        } catch (e: PbxApiClient.HttpException) {
            if (e.code == 429) BleReportResult.RateLimited else BleReportResult.Failed
        } catch (e: Exception) {
            Log.i(TAG, "Sightings not reported: ${e.javaClass.simpleName}")
            BleReportResult.Failed
        }
    }

    private companion object {
        const val TAG = "BleProximity"
    }
}

/**
 * The Android radio, in the contract's two-packet layout: the service UUID in
 * the advertising data (what a filtered scan matches) and the 13-byte service
 * data in the scan response. Not connectable, low power, low TX power, no name.
 * Advertising uses the stack's resolvable private address; stopping and
 * starting at each rotation is the only lever the app has over it.
 */
internal class AndroidBleRadio(private val app: Context) : BleRadio {

    private var advertiseCallback: AdvertiseCallback? = null
    private var scanCallback: ScanCallback? = null

    private fun adapter(): BluetoothAdapter? = app.getSystemService(BluetoothManager::class.java)?.adapter

    @SuppressLint("MissingPermission")
    @Synchronized
    override fun startAdvertising(payload: ByteArray): Boolean {
        if (!BleProximity.hasPermissions(app)) return false
        val advertiser = adapter()?.bluetoothLeAdvertiser ?: return false
        stopAdvertising()
        val uuid = ParcelUuid(BleContract.SERVICE_UUID)
        val callback = object : AdvertiseCallback() {
            override fun onStartFailure(errorCode: Int) {
                Log.w(TAG, "Advertising failed: $errorCode")
            }
        }
        return try {
            advertiser.startAdvertising(
                AdvertiseSettings.Builder()
                    .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_POWER)
                    .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_LOW)
                    .setConnectable(false)
                    .setTimeout(0)
                    .build(),
                AdvertiseData.Builder()
                    .setIncludeDeviceName(false)
                    .setIncludeTxPowerLevel(false)
                    .addServiceUuid(uuid)
                    .build(),
                AdvertiseData.Builder()
                    .setIncludeDeviceName(false)
                    .setIncludeTxPowerLevel(false)
                    .addServiceData(uuid, payload)
                    .build(),
                callback,
            )
            advertiseCallback = callback
            true
        } catch (e: Exception) {
            Log.w(TAG, "Advertising not started: ${e.javaClass.simpleName}")
            false
        }
    }

    @SuppressLint("MissingPermission")
    @Synchronized
    override fun stopAdvertising() {
        val callback = advertiseCallback ?: return
        advertiseCallback = null
        if (!BleProximity.hasPermissions(app)) return
        runCatching { adapter()?.bluetoothLeAdvertiser?.stopAdvertising(callback) }
    }

    @SuppressLint("MissingPermission")
    @Synchronized
    override fun startScan(onHeard: (token: String, rssi: Int) -> Unit, onFailed: (code: Int) -> Unit): Boolean {
        if (!BleProximity.hasPermissions(app)) return false
        val scanner = adapter()?.bluetoothLeScanner ?: return false
        stopScan()
        val uuid = ParcelUuid(BleContract.SERVICE_UUID)
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val record = result.scanRecord ?: return
                val token = BleContract.tokenFrom(record.getServiceData(uuid), record.serviceUuids?.map { it.uuid }) ?: return
                onHeard(token, result.rssi)
            }

            override fun onScanFailed(errorCode: Int) {
                Log.w(TAG, "Scan failed: $errorCode")
                onFailed(errorCode)
            }
        }
        return try {
            scanner.startScan(
                // Always filtered on the service UUID: an unfiltered scan is stopped with the screen off.
                listOf(ScanFilter.Builder().setServiceUuid(uuid).build()),
                ScanSettings.Builder()
                    .setScanMode(ScanSettings.SCAN_MODE_BALANCED)
                    .setCallbackType(ScanSettings.CALLBACK_TYPE_ALL_MATCHES)
                    .build(),
                callback,
            )
            scanCallback = callback
            true
        } catch (e: Exception) {
            Log.w(TAG, "Scan not started: ${e.javaClass.simpleName}")
            false
        }
    }

    @SuppressLint("MissingPermission")
    @Synchronized
    override fun stopScan() {
        val callback = scanCallback ?: return
        scanCallback = null
        if (!BleProximity.hasPermissions(app)) return
        runCatching { adapter()?.bluetoothLeScanner?.stopScan(callback) }
    }

    private companion object {
        const val TAG = "BleProximity"
    }
}

/**
 * Bluetooth proximity: opt in (Settings > Call handoff, off by default) and
 * signed in only. It advertises and scans while the app is in the foreground
 * or a call is in progress (the call's own foreground service keeps the
 * process alive; no service is started for this). Android 12 and later: below
 * that, scanning needs the location permission, which a phone-calling app that
 * derives no location should not ask for.
 *
 * [refresh] is the one entry point: it starts or stops the [BleEngine] to match
 * [BleGate], and is called whenever one of the conditions can have changed.
 */
object BleProximity {

    private const val TAG = "BleProximity"

    fun supported(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    /** BLUETOOTH_SCAN (declared neverForLocation) and BLUETOOTH_ADVERTISE; neither scanning nor advertising needs CONNECT. */
    val permissions: Array<String> =
        if (supported()) arrayOf(Manifest.permission.BLUETOOTH_ADVERTISE, Manifest.permission.BLUETOOTH_SCAN) else emptyArray()

    fun hasPermissions(context: Context): Boolean = supported() && permissions.all {
        ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
    }

    private val controller = BleController()
    private var receiver: BroadcastReceiver? = null

    private fun bluetoothOn(app: Context): Boolean =
        app.getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled == true

    private fun active(): Boolean =
        ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) || IncomingCallService.isRunning()

    /** Start or stop to match the opt-in, the sign-in, the permissions, Bluetooth and whether the app is active. */
    @Synchronized
    fun refresh(context: Context) {
        val app = context.applicationContext
        val inputs = BleInputs(
            optedIn = HandoffPrefs.load(app).ble,
            signedIn = EngineManager.savedCredentials(app) != null,
            supported = supported(),
            permissionsGranted = hasPermissions(app),
            bluetoothOn = bluetoothOn(app),
            active = active(),
        )
        controller.refresh(
            inputs,
            object : BleStateListener {
                override fun listen() = this@BleProximity.listen(app)
                override fun unlisten() = this@BleProximity.unlisten(app)
            },
        ) {
            BleEngine(
                scope = AppScope.scope,
                radio = AndroidBleRadio(app),
                backend = PbxBleBackend(app),
                clock = SystemBleClock,
                networkHash = ProximityMonitor::currentHash,
                onStopped = { reason -> onEngineStopped(app, reason) },
            )
        }
    }

    /** The account was signed out or removed: nothing may advertise or scan for it a moment longer. */
    fun onSignedOut(context: Context) = refresh(context)

    private fun onEngineStopped(app: Context, reason: BleStopReason) {
        Log.i(TAG, "Stopped by the PBX: $reason")
        synchronized(this) {
            controller.engineEnded()
            if (reason == BleStopReason.OptedOut) {
                // The PBX has Bluetooth off for this extension: so does this phone, until the user turns it on.
                HandoffPrefs.save(app, HandoffPrefs.load(app).copy(ble = false))
                unlisten(app)
            }
        }
    }

    /** Bluetooth turned on or off while the feature would run: follow it. */
    private fun listen(app: Context) {
        if (receiver != null) return
        val r = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = refresh(context)
        }
        receiver = r
        ContextCompat.registerReceiver(app, r, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    private fun unlisten(app: Context) {
        val r = receiver ?: return
        receiver = null
        runCatching { app.unregisterReceiver(r) }
    }
}
