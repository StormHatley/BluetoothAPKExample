package com.example.bluetoothaudiosink

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

class DeviceAdapter(
    private val onDeviceClick: (BluetoothDevice) -> Unit
) : RecyclerView.Adapter<DeviceAdapter.DeviceViewHolder>() {

    private val devices = ArrayList<BluetoothDevice>()
    private val connectedDevices = HashSet<String>() // Stores addresses of connected devices

    @SuppressLint("NotifyDataSetChanged")
    fun addDevice(device: BluetoothDevice) {
        if (!devices.contains(device)) {
            devices.add(device)
            notifyDataSetChanged()
        }
    }

    @SuppressLint("NotifyDataSetChanged")
    fun setConnected(address: String, isConnected: Boolean) {
        if (isConnected) {
            connectedDevices.add(address)
        } else {
            connectedDevices.remove(address)
        }
        notifyDataSetChanged()
    }

    @SuppressLint("NotifyDataSetChanged")
    fun clear() {
        devices.clear()
        connectedDevices.clear()
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): DeviceViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_device, parent, false)
        return DeviceViewHolder(view)
    }

    override fun onBindViewHolder(holder: DeviceViewHolder, position: Int) {
        holder.bind(devices[position])
    }

    override fun getItemCount(): Int = devices.size

    inner class DeviceViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val tvName: TextView = itemView.findViewById(R.id.tvDeviceName)
        private val tvAddress: TextView = itemView.findViewById(R.id.tvDeviceAddress)

        @SuppressLint("MissingPermission")
        fun bind(device: BluetoothDevice) {
            val isConnected = connectedDevices.contains(device.address)
            val isBonded = device.bondState == BluetoothDevice.BOND_BONDED
            
            val statusSuffix = when {
                isConnected -> " (Connected)"
                isBonded -> " (Paired)"
                else -> ""
            }
            
            tvName.text = "${device.name ?: "Unknown Device"}$statusSuffix"
            tvAddress.text = device.address

            if (isConnected) {
                tvName.setTextColor(Color.GREEN)
            } else if (isBonded) {
                tvName.setTextColor(Color.CYAN)
            } else {
                tvName.setTextColor(Color.WHITE) // Assuming dark theme or default
            }

            itemView.setOnClickListener { onDeviceClick(device) }
        }
    }
}
