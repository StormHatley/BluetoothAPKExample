# Bluetooth Audio Sink App

This is a simple Android application designed to scan for Bluetooth devices, list them, and allow the user to connect (pair/bond) with them.

## Target Audience
- Android 14 (API 34)
- Users wanting to connect their device to other Bluetooth sources.

## Features
- **Scan**: Scans for nearby Bluetooth devices.
- **Connect**: Initiates pairing (Bonding) with selected devices.
- **Permissions**: Handles modern Android 12+ Bluetooth permissions (`BLUETOOTH_SCAN`, `BLUETOOTH_CONNECT`).

## Important Note on "Playing Music" (A2DP Sink)
The user request mentioned "play music through the speakers of the device from the connected device". This requires the Android device to act as an **A2DP Sink** (Audio Sink).

**Standard Android Limitation:**
Standard Android consumer versions (Pixel, Samsung, etc.) typically function as an **A2DP Source** (sending audio to headphones/speakers). They do not officially support acting as an A2DP Sink (receiving audio like a speaker) via third-party apps without root access or specific system modifications.

**What this app does:**
This app establishes the **Bluetooth Connection/Bond**.
- If your specific device/ROM supports A2DP Sink mode at the system level, pairing via this app should allow the other device to see it as a speaker and stream audio.
- If your device does not support A2DP Sink, you will be able to pair, but the other device might not offer "Media Audio" routing to this device.

## Build Instructions
1. Open this project in Android Studio.
2. Sync Project with Gradle Files.
3. Build & Run on an Android Device (Emulator may not support Bluetooth).
