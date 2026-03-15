package com.symbolscope.weargarage.presentation

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothDevice.ACTION_BOND_STATE_CHANGED
import android.bluetooth.BluetoothDevice.BOND_BONDED
import android.bluetooth.BluetoothDevice.BOND_NONE
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGatt.GATT_SUCCESS
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.wear.compose.material3.AppScaffold
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.Text
import com.symbolscope.weargarage.presentation.theme.WearGarageTheme
import java.util.UUID

class MainActivity : ComponentActivity() {

    private val serviceID = UUID.fromString("00001815-0000-1000-8000-00805f9b34fb")
    private val characteristicID = UUID.fromString("00002a57-0000-1000-8000-00805f9b34fb")
    private val handler = Handler(Looper.getMainLooper())

    private var hasDevice by mutableStateOf(false)
    private var status by mutableStateOf("Checking...")
    private var busy by mutableStateOf(false)

    private var gmDevice: BluetoothDevice? = null
    private var bondReceiverRegistered = false

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        if (grants.values.all { it }) checkBondedDevices()
        else status = "Bluetooth permission required"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            WearGarageTheme {
                GarageScreen(
                    hasDevice = hasDevice,
                    status = status,
                    busy = busy,
                    onOpen = ::triggerGarage,
                    onPair = ::startPairing,
                )
            }
        }
        checkPermissionsAndInit()
    }

    private fun checkPermissionsAndInit() {
        val required = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        val missing = required.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) checkBondedDevices()
        else permissionLauncher.launch(missing.toTypedArray())
    }

    @SuppressLint("MissingPermission")
    private fun checkBondedDevices() {
        val adapter = (getSystemService(BLUETOOTH_SERVICE) as BluetoothManager).adapter
        if (adapter == null) { status = "Bluetooth unavailable"; return }
        gmDevice = adapter.bondedDevices?.find { it.name?.startsWith("GM") == true }
        hasDevice = gmDevice != null
        status = if (hasDevice) "Ready" else "No garage device paired"
    }

    private fun triggerGarage() {
        val device = gmDevice ?: return
        if (busy) return
        busy = true
        status = "Connecting..."
        connectAndTrigger(device)
    }

    @SuppressLint("MissingPermission")
    private fun connectAndTrigger(gm: BluetoothDevice) {
        gm.connectGatt(this, false, object : BluetoothGattCallback() {
            override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    handler.post { this@MainActivity.status = "Connected..." }
                    handler.postDelayed({ g.discoverServices() }, 600)
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    handler.post { busy = false }
                }
            }

            override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
                val ch = g.getService(serviceID)?.getCharacteristic(characteristicID)
                if (ch != null) {
                    handler.post { this@MainActivity.status = "Triggering..." }
                    handler.postDelayed({
                        @Suppress("DEPRECATION")
                        g.readCharacteristic(ch)
                    }, 600)
                } else {
                    handler.post {
                        this@MainActivity.status = "Service not found"
                        busy = false
                    }
                    g.disconnect()
                }
            }

            override fun onCharacteristicRead(
                g: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                value: ByteArray,
                status: Int
            ) = handleRead(g, status)

            @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
            override fun onCharacteristicRead(
                g: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                status: Int
            ) = handleRead(g, status)

            private fun handleRead(g: BluetoothGatt, status: Int) {
                handler.post {
                    this@MainActivity.status = if (status == GATT_SUCCESS) "Done!" else "Error"
                    busy = false
                }
                handler.postDelayed({ g.disconnect() }, 500)
            }
        }, BluetoothDevice.TRANSPORT_LE)
    }

    private val bondReceiver = object : BroadcastReceiver() {
        @SuppressLint("MissingPermission")
        override fun onReceive(context: Context, intent: Intent) {
            @Suppress("DEPRECATION")
            val device: BluetoothDevice = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE) ?: return
            if (device.name?.startsWith("GM") != true) return
            when (device.bondState) {
                BOND_BONDED -> {
                    gmDevice = device
                    hasDevice = true
                    status = "Paired! Ready."
                    busy = false
                }
                BOND_NONE -> {
                    status = "Pairing failed"
                    busy = false
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun startPairing() {
        if (busy) return
        val adapter = (getSystemService(BLUETOOTH_SERVICE) as BluetoothManager).adapter
        if (adapter == null) { status = "Bluetooth unavailable"; return }
        busy = true
        status = "Scanning..."
        if (!bondReceiverRegistered) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(bondReceiver, IntentFilter(ACTION_BOND_STATE_CHANGED), RECEIVER_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                registerReceiver(bondReceiver, IntentFilter(ACTION_BOND_STATE_CHANGED))
            }
            bondReceiverRegistered = true
        }
        scanForDevice(adapter)
    }

    @SuppressLint("MissingPermission")
    private fun scanForDevice(adapter: BluetoothAdapter) {
        val scanner = adapter.bluetoothLeScanner
        val scanCB = object : ScanCallback() {
            override fun onScanFailed(errorCode: Int) {
                handler.post { status = "Scan failed ($errorCode)"; busy = false }
            }

            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val device = result.device ?: return
                if (device.name?.startsWith("GM") != true) return
                scanner.stopScan(this)
                if (device.bondState == BOND_NONE) {
                    // connectGatt must be called from the main thread
                    handler.post {
                        status = "Connecting to pair..."
                        connectToPair(device)
                    }
                } else {
                    handler.post {
                        gmDevice = device
                        hasDevice = true
                        status = "Ready"
                        busy = false
                    }
                }
            }
        }
        handler.postDelayed({
            if (busy) {
                scanner.stopScan(scanCB)
                status = "No device found"
                busy = false
            }
        }, 10000)
        scanner.startScan(scanCB)
    }

    // Connect via GATT with TRANSPORT_LE so the BLE stack triggers the secure pairing
    // handshake when it encounters the protected characteristic.
    // bondReceiver handles BOND_BONDED on success.
    @SuppressLint("MissingPermission")
    private fun connectToPair(device: BluetoothDevice) {
        // Timeout in case the GATT connection itself never completes
        val timeoutRunnable = Runnable {
            if (busy) {
                status = "Pair timed out"
                busy = false
            }
        }
        handler.postDelayed(timeoutRunnable, 15000)

        device.connectGatt(this, false, object : BluetoothGattCallback() {
            override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
                when (newState) {
                    BluetoothProfile.STATE_CONNECTED -> {
                        handler.post { this@MainActivity.status = "Pairing..." }
                        handler.postDelayed({ g.discoverServices() }, 600)
                    }
                    BluetoothProfile.STATE_DISCONNECTED -> {
                        handler.removeCallbacks(timeoutRunnable)
                        // bondReceiver sets busy=false on success; only reset here on plain disconnect
                        handler.post {
                            if (busy) {
                                this@MainActivity.status = "Connection lost"
                                busy = false
                            }
                        }
                    }
                }
            }

            override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
                val ch = g.getService(serviceID)?.getCharacteristic(characteristicID)
                if (ch != null) {
                    handler.postDelayed({
                        @Suppress("DEPRECATION")
                        g.readCharacteristic(ch)
                    }, 600)
                }
                // Even if the service isn't found, the GATT connection attempt is enough
                // to trigger the pairing handshake for most BLE devices.
            }

            @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
            override fun onCharacteristicRead(
                g: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                status: Int
            ) {
                handler.postDelayed({ g.disconnect() }, 500)
            }

            override fun onCharacteristicRead(
                g: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                value: ByteArray,
                status: Int
            ) {
                handler.postDelayed({ g.disconnect() }, 500)
            }
        }, BluetoothDevice.TRANSPORT_LE)
    }

    override fun onDestroy() {
        super.onDestroy()
        if (bondReceiverRegistered) {
            runCatching { unregisterReceiver(bondReceiver) }
        }
    }
}

@Composable
fun GarageScreen(
    hasDevice: Boolean,
    status: String,
    busy: Boolean,
    onOpen: () -> Unit,
    onPair: () -> Unit,
) {
    AppScaffold {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                if (hasDevice) {
                    Button(
                        onClick = onOpen,
                        enabled = !busy,
                        modifier = Modifier.size(120.dp),
                    ) {
                        Text("Open", fontSize = 22.sp)
                    }
                } else {
                    Button(
                        onClick = onPair,
                        enabled = !busy,
                    ) {
                        Text("Pair Device")
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(status, textAlign = TextAlign.Center)
            }
        }
    }
}
