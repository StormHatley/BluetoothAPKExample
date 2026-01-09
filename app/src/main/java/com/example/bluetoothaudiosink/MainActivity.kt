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
import java.lang.reflect.InvocationTargetException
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

    // Experimental support for A2DP Sink (Standard Android doesn't expose this normally)
    private var a2dpSinkProxy: BluetoothProfile? = null
    // Constant for A2DP Sink Profile (usually 11 in Android source)
    private val A2DP_SINK_PROFILE_ID = 11

    // Media Browser Logic (Based on AtcBluetoothMedia reference)
    private var mMediaBrowser: MediaBrowser? = null
    private var mMediaController: MediaController? = null
    private val BT_BROWSED_PACKAGE = "com.android.bluetooth"
    private val BT_BROWSED_SERVICE = "com.android.bluetooth.avrcpcontroller.BluetoothMediaBrowserService"

    private val TAG = "BluetoothDebug"
    private var proxyMethodNames: String = "No Proxy Connected"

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
                        
                        if (deviceName != "Unknown" && deviceName != "Permission Missing") {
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
                        // Trigger profile connection
                        connectToDevice(it)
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
                        device?.let { connectToDevice(it) }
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
                
                appendStatus("AVRCP Connected")
                
                // Try to force play if connected
                mMediaController?.transportControls?.play()
                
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
            // 3 = STATE_PLAYING
            if (state?.state == PlaybackState.STATE_PLAYING) {
                appendStatus("Playing Audio")
            } else if (state?.state == PlaybackState.STATE_PAUSED) {
                appendStatus("Audio Paused")
            }
        }

        override fun onMetadataChanged(metadata: MediaMetadata?) {
            Log.d(TAG, "Metadata changed: ${metadata?.description?.title}")
        }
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

        getA2dpSinkProxy()
        
        // Initialize MediaBrowser to control AVRCP
        connectMediaBrowser()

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
            mMediaBrowser?.disconnect()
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
            .setMessage("Proxy Methods:\n$proxyMethodNames")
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
        if (a2dpSinkProxy != null) {
            bluetoothAdapter.closeProfileProxy(A2DP_SINK_PROFILE_ID, a2dpSinkProxy)
        }
        mMediaBrowser?.disconnect()
    }

    private fun getA2dpSinkProxy() {
        bluetoothAdapter.getProfileProxy(this, object : BluetoothProfile.ServiceListener {
            override fun onServiceConnected(profile: Int, proxy: BluetoothProfile?) {
                if (profile == A2DP_SINK_PROFILE_ID) {
                    Log.d(TAG, "A2DP Sink Profile Connected. Proxy class: ${proxy?.javaClass?.name}")
                    a2dpSinkProxy = proxy
                    
                    val methods = proxy?.javaClass?.methods?.map { it.name } ?: emptyList()
                    proxyMethodNames = methods.joinToString("\n")
                    Log.d(TAG, "Proxy methods: $proxyMethodNames")
                }
            }

            override fun onServiceDisconnected(profile: Int) {
                if (profile == A2DP_SINK_PROFILE_ID) {
                    Log.d(TAG, "A2DP Sink Profile Disconnected")
                    a2dpSinkProxy = null
                }
            }
        }, A2DP_SINK_PROFILE_ID)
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
             connectToDevice(device)
        } else {
            Log.d(TAG, "Creating bond with ${device.name}...")
            device.createBond()
            Toast.makeText(this, "Pairing with ${device.name}...", Toast.LENGTH_SHORT).show()
        }
    }

    private fun connectToDevice(device: BluetoothDevice) {
        appendStatus("Connecting to ${device.name}...")
        connectToA2dpSink(device)
    }

    private fun connectToA2dpSink(device: BluetoothDevice) {
        if (a2dpSinkProxy == null) {
            Log.e(TAG, "A2DP Sink Proxy is null")
            appendStatus("Sink Profile Not Supported")
            return
        }
        
        // 1. Try 'connect'
        try {
            val connectMethod = a2dpSinkProxy?.javaClass?.getMethod("connect", BluetoothDevice::class.java)
            connectMethod?.isAccessible = true
            val success = connectMethod?.invoke(a2dpSinkProxy, device) as? Boolean
            if (success == true) {
                appendStatus("Audio Connection Requested")
                return
            }
        } catch (e: Exception) {
             // Log.d(TAG, "connect() failed or missing", e)
        }

        // 2. Try 'setConnectionPolicy' (Newer Android equivalent of enabling profile)
        try {
            val setPolicyMethod = a2dpSinkProxy?.javaClass?.getMethod("setConnectionPolicy", BluetoothDevice::class.java, Int::class.javaPrimitiveType)
            setPolicyMethod?.isAccessible = true
            // 100 = CONNECTION_POLICY_ALLOWED
            val success = setPolicyMethod?.invoke(a2dpSinkProxy, device, 100) as? Boolean
            if (success == true) {
                 Log.d(TAG, "setConnectionPolicy(ALLOWED) successful")
                 appendStatus("Connection Policy: Allowed")
                 return
            } else {
                 Log.e(TAG, "setConnectionPolicy returned false")
            }
        } catch (e: Exception) {
             Log.d(TAG, "setConnectionPolicy failed", e)
        }

        appendStatus("Err: Connect/SetPolicy Failed")
    }
}
