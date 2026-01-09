package com.example.bluetoothaudiosink

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.MediaMetadata
import android.media.browse.MediaBrowser
import android.media.session.MediaController
import android.media.session.PlaybackState
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Button
import android.widget.EditText
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.util.List

class MainActivity : AppCompatActivity() {

    private lateinit var bluetoothAdapter: BluetoothAdapter
    private lateinit var deviceAdapter: DeviceAdapter
    private lateinit var btnScan: Button
    private lateinit var btnDebug: Button
    private lateinit var btnSetName: Button
    private lateinit var etDeviceName: EditText
    private lateinit var tvStatus: TextView
    private lateinit var progressBar: ProgressBar

    // Media Browser Logic (Based on AtcBluetoothMedia reference)
    private var mMediaBrowser: MediaBrowser? = null
    private var mMediaController: MediaController? = null
    private val BT_BROWSED_PACKAGE = "com.android.bluetooth"
    private val BT_BROWSED_SERVICE = "com.android.bluetooth.avrcpcontroller.BluetoothMediaBrowserService"

    private val TAG = "BluetoothDebug"
    private var isRetryingPlay = false
    private val retryHandler = Handler(Looper.getMainLooper())

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val action = intent.action
            if (action != BluetoothAdapter.ACTION_DISCOVERY_STARTED && action != BluetoothAdapter.ACTION_DISCOVERY_FINISHED) {
                 Log.d(TAG, "BroadcastReceiver onReceive: $action")
            }
            
            when (action) {
                BluetoothDevice.ACTION_FOUND -> {
                    val device = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                    } else {
                        @Suppress("DEPRECATION")
                        intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                    }
                    if (device != null) {
                        val deviceName = if (ActivityCompat.checkSelfPermission(
                                context,
                                Manifest.permission.BLUETOOTH_CONNECT
                            ) == PackageManager.PERMISSION_GRANTED
                        ) {
                            device.name ?: "Unknown"
                        } else {
                            "Permission Missing"
                        }
                        
                        if (deviceName != "Permission Missing" && deviceName != "Unknown") {
                             Log.d(TAG, "Device found: $deviceName [${device.address}]")
                             deviceAdapter.addDevice(device)
                        }
                    }
                }
                BluetoothAdapter.ACTION_DISCOVERY_STARTED -> {
                     Log.d(TAG, "Discovery Started")
                     appendStatus("Scanning...")
                }
                BluetoothAdapter.ACTION_DISCOVERY_FINISHED -> {
                    Log.d(TAG, "Discovery Finished")
                    progressBar.visibility = ProgressBar.GONE
                    btnScan.text = getString(R.string.btn_scan)
                    if (tvStatus.text == getString(R.string.status_scanning) || tvStatus.text == "Scanning...") {
                        tvStatus.text = getString(R.string.status_disconnected)
                    }
                }
                BluetoothDevice.ACTION_ACL_CONNECTED -> {
                    val device = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                    } else {
                        @Suppress("DEPRECATION")
                        intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                    }
                    device?.let {
                        Log.d(TAG, "ACL Connected: ${it.name} [${it.address}]")
                        appendStatus("Connected: ${it.name}")
                        deviceAdapter.setConnected(it.address, true)
                        
                        // Stop being discoverable to others once connected
                        setScanMode(BluetoothAdapter.SCAN_MODE_CONNECTABLE)
                        
                        // Force reconnection of MediaBrowser on new ACL connection
                        Log.d(TAG, "ACL Connected - Re-initializing MediaBrowser (delayed)...")
                        // Reset retry flag and delay connection to allow profiles to settle
                        Handler(Looper.getMainLooper()).postDelayed({
                            isRetryingPlay = true 
                            connectMediaBrowser()
                        }, 3000)
                    }
                }
                BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                    val device = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                    } else {
                        @Suppress("DEPRECATION")
                        intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                    }
                    device?.let {
                        Log.d(TAG, "ACL Disconnected: ${it.name} [${it.address}]")
                        appendStatus("Disconnected: ${it.name}")
                        deviceAdapter.setConnected(it.address, false)
                        isRetryingPlay = false
                        retryHandler.removeCallbacksAndMessages(null)
                        
                        // Re-enable discoverability when disconnected
                        setScanMode(BluetoothAdapter.SCAN_MODE_CONNECTABLE_DISCOVERABLE)
                    }
                }
                BluetoothDevice.ACTION_BOND_STATE_CHANGED -> {
                    val device = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                    } else {
                        @Suppress("DEPRECATION")
                        intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                    }
                    val state = intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.ERROR)
                    
                    if (state == BluetoothDevice.BOND_BONDED) {
                        Log.d(TAG, "Bonding Complete for ${device?.name}")
                        appendStatus("Paired: ${device?.name}")
                        deviceAdapter.notifyDataSetChanged()
                        // Turn off discoverability once paired
                        setScanMode(BluetoothAdapter.SCAN_MODE_CONNECTABLE)
                    }
                }
            }
        }
    }

    private val requestPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { permissions ->
            val allGranted = permissions.entries.all { it.value }
            if (allGranted) {
                startScan()
            } else {
                Toast.makeText(this, "Permissions required for Bluetooth scanning", Toast.LENGTH_SHORT).show()
                appendStatus("Permissions Denied")
            }
        }

    // Media Browser Callback
    private val mConnectionCallback = object : MediaBrowser.ConnectionCallback() {
        override fun onConnected() {
            Log.d(TAG, "MediaBrowser onConnected")
            try {
                val sessionToken = mMediaBrowser?.sessionToken
                if (sessionToken == null) {
                    Log.e(TAG, "No Session Token")
                    return
                }
                mMediaController = MediaController(this@MainActivity, sessionToken)
                mMediaController?.registerCallback(mMediaControllerCallback)
                
                // Connect to root to start receiving updates
                val root = mMediaBrowser?.root
                if (root != null) {
                     mMediaBrowser?.subscribe(root, object : MediaBrowser.SubscriptionCallback() {
                         override fun onChildrenLoaded(parentId: String, children: MutableList<MediaBrowser.MediaItem>) {
                             Log.d(TAG, "MediaBrowser children loaded: ${children.size}")
                         }
                     })
                }
                
                appendStatus("AVRCP Ready")
                
                // Force play aggressively
                attemptAutoPlay()
                
            } catch (e: Exception) {
                Log.e(TAG, "Error in onConnected", e)
            }
        }

        override fun onConnectionFailed() {
            Log.e(TAG, "MediaBrowser onConnectionFailed")
        }

        override fun onConnectionSuspended() {
            Log.d(TAG, "MediaBrowser onConnectionSuspended")
        }
    }

    private val mMediaControllerCallback = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) {
            Log.d(TAG, "PlaybackState changed: ${state?.state}")
            
            if (state?.state == PlaybackState.STATE_PLAYING) {
                appendStatus("Playing Audio")
                isRetryingPlay = false // Stop retrying if we succeed
                retryHandler.removeCallbacksAndMessages(null)
            } else if (state?.state == PlaybackState.STATE_PAUSED || state?.state == PlaybackState.STATE_STOPPED) {
                appendStatus("Audio Paused/Stopped")
                
                // If we are in the retry phase (just connected), keep hitting play!
                if (isRetryingPlay) {
                    Log.d(TAG, "State is Paused/Stopped, but forcing Retry...")
                    attemptAutoPlay()
                }
            }
        }

        override fun onMetadataChanged(metadata: MediaMetadata?) {
            Log.d(TAG, "Metadata changed: ${metadata?.description?.title}")
        }
    }
    
    private fun attemptAutoPlay() {
        // Clear pending handler tasks to prevent accumulation
        retryHandler.removeCallbacksAndMessages(null)

        // Send play command immediately
        if (mMediaController != null) {
            Log.d(TAG, "Attempting Play Command via TransportControls...")
            mMediaController?.transportControls?.play()
        } else {
            Log.w(TAG, "MediaController is null during auto-play attempt")
        }
        
        // And schedule another check/retry if we don't get to PLAYING state
        retryHandler.postDelayed({
            if (isRetryingPlay) {
                Log.d(TAG, "Retrying Play Command...")
                mMediaController?.transportControls?.play()
            }
        }, 1000) // Retry every 1000ms (1s) to be less aggressive but persistent
        
        // Stop retrying after 15 seconds to avoid infinite loop
        retryHandler.postDelayed({
            if (isRetryingPlay) {
                Log.d(TAG, "Auto-Play Retry Timeout")
                isRetryingPlay = false
            }
        }, 15000)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val bluetoothManager = getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
        bluetoothAdapter = bluetoothManager.adapter

        if (bluetoothAdapter == null) {
            Toast.makeText(this, "Bluetooth not supported", Toast.LENGTH_LONG).show()
            finish()
            return
        }

        btnScan = findViewById(R.id.btnScan)
        btnDebug = findViewById(R.id.btnDebug)
        btnSetName = findViewById(R.id.btnSetName)
        etDeviceName = findViewById(R.id.etDeviceName)
        tvStatus = findViewById(R.id.tvStatus)
        progressBar = findViewById(R.id.progressBar)
        val rvDevices = findViewById<RecyclerView>(R.id.rvDevices)

        // Pre-fill device name if possible
        if (ActivityCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED) {
            etDeviceName.setText(bluetoothAdapter.name)
        }

        deviceAdapter = DeviceAdapter { device ->
            onDeviceClick(device)
        }

        rvDevices.layoutManager = LinearLayoutManager(this)
        rvDevices.adapter = deviceAdapter

        btnScan.setOnClickListener {
            if (!hasPermissions()) {
                checkPermissions()
            } else {
                if (ActivityCompat.checkSelfPermission(
                        this,
                        Manifest.permission.BLUETOOTH_SCAN
                    ) == PackageManager.PERMISSION_GRANTED && bluetoothAdapter.isDiscovering
                ) {
                    stopScan()
                } else {
                    startScan()
                }
            }
        }

        btnDebug.setOnClickListener {
            showDebugInfo()
        }
        
        btnSetName.setOnClickListener {
            val newName = etDeviceName.text.toString()
            if (newName.isNotEmpty()) {
                changeDeviceName(newName)
            } else {
                Toast.makeText(this, "Enter a name first", Toast.LENGTH_SHORT).show()
            }
        }

        val filter = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_FOUND)
            addAction(BluetoothAdapter.ACTION_DISCOVERY_STARTED)
            addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED)
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
            addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            registerReceiver(receiver, filter)
        }
    }
    
    override fun onStart() {
        super.onStart()
        isRetryingPlay = true
        connectMediaBrowser()
        // Ensure discoverable on start
        setScanMode(BluetoothAdapter.SCAN_MODE_CONNECTABLE_DISCOVERABLE)
    }
    
    override fun onStop() {
        super.onStop()
        mMediaBrowser?.disconnect()
    }
    
    private fun setScanMode(mode: Int) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && ActivityCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_ADVERTISE) != PackageManager.PERMISSION_GRANTED) {
            return
        } else if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S && ActivityCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH) != PackageManager.PERMISSION_GRANTED) {
            return
        }
        // Reflection required for setScanMode as it's often hidden or system-only
        try {
            val setScanModeMethod = bluetoothAdapter.javaClass.getMethod("setScanMode", Int::class.javaPrimitiveType)
            setScanModeMethod.invoke(bluetoothAdapter, mode)
            Log.d(TAG, "Set Scan Mode to: $mode")
        } catch (e: Exception) {
            Log.w(TAG, "Failed to set scan mode: ${e.message}")
            // Fallback: If we can't set scan mode directly, we can try to rely on starting/stopping discovery
            // but discovery != discoverability. 
            // On newer Android, making device discoverable usually requires starting an Intent
            if (mode == BluetoothAdapter.SCAN_MODE_CONNECTABLE_DISCOVERABLE) {
                 val discoverableIntent = Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE).apply {
                     putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 300)
                 }
                 startActivity(discoverableIntent)
            }
        }
    }
    
    private fun changeDeviceName(newName: String) {
        if (ActivityCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
             Toast.makeText(this, "Permission missing for name change", Toast.LENGTH_SHORT).show()
             checkPermissions()
             return
        }

        val success = bluetoothAdapter.setName(newName)
        if (success) {
            Log.d(TAG, "Device name changed to $newName")
            Toast.makeText(this, "Name set to $newName", Toast.LENGTH_SHORT).show()
        } else {
            Log.e(TAG, "Failed to change device name")
            Toast.makeText(this, "Failed to change name", Toast.LENGTH_SHORT).show()
        }
    }
    
    private fun connectMediaBrowser() {
        if (mMediaBrowser != null) {
            Log.d(TAG, "Disconnecting existing MediaBrowser before reconnect...")
            mMediaBrowser?.disconnect()
            mMediaBrowser = null
        }
        try {
            mMediaBrowser = MediaBrowser(
                this,
                ComponentName(BT_BROWSED_PACKAGE, BT_BROWSED_SERVICE),
                mConnectionCallback,
                null
            )
            mMediaBrowser?.connect()
            Log.d(TAG, "Connecting to MediaBrowserService: $BT_BROWSED_SERVICE")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to create MediaBrowser", e)
        }
    }

    private fun showDebugInfo() {
        AlertDialog.Builder(this)
            .setTitle("Debug Info")
            .setMessage("Ready to receive connection from Source Device.")
            .setPositiveButton("OK", null)
            .show()
    }

    private fun appendStatus(msg: String) {
        runOnUiThread {
             Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
             tvStatus.text = msg
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        unregisterReceiver(receiver)
        mMediaBrowser?.disconnect()
        retryHandler.removeCallbacksAndMessages(null)
    }

    private fun hasPermissions(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val scan = ActivityCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED
            val connect = ActivityCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
            return scan && connect
        } else {
            val bt = ActivityCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH) == PackageManager.PERMISSION_GRANTED
            val admin = ActivityCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_ADMIN) == PackageManager.PERMISSION_GRANTED
            val loc = ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
            return bt && admin && loc
        }
    }

    private fun checkPermissions() {
        val permissions = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION
            )
        } else {
            arrayOf(
                Manifest.permission.BLUETOOTH,
                Manifest.permission.BLUETOOTH_ADMIN,
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION
            )
        }
        requestPermissionLauncher.launch(permissions)
    }

    private fun startScan() {
        if (!hasPermissions()) {
            checkPermissions()
            return
        }

        if (!bluetoothAdapter.isEnabled) {
             appendStatus("Please enable Bluetooth")
             return
        }

        deviceAdapter.clear()
        bluetoothAdapter.startDiscovery()
        progressBar.visibility = ProgressBar.VISIBLE
        btnScan.text = getString(R.string.btn_stop_scan)
        tvStatus.text = getString(R.string.status_scanning)
    }

    private fun stopScan() {
        if (ActivityCompat.checkSelfPermission(
                this,
                Manifest.permission.BLUETOOTH_SCAN
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        bluetoothAdapter.cancelDiscovery()
        progressBar.visibility = ProgressBar.GONE
        btnScan.text = getString(R.string.btn_scan)
    }

    private fun onDeviceClick(device: BluetoothDevice) {
        if (ActivityCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            checkPermissions()
            return
        }
        
        stopScan()
        
        if (device.bondState == BluetoothDevice.BOND_BONDED) {
             Toast.makeText(this, "Already bonded. Connect from your Phone.", Toast.LENGTH_SHORT).show()
        } else {
            Log.d(TAG, "Creating bond with ${device.name}...")
            device.createBond()
            Toast.makeText(this, "Pairing with ${device.name}...", Toast.LENGTH_SHORT).show()
        }
    }
}
