# Android Debugging Instructions (ADB)

Welcome to the command line of Android. ABD (Android Debug Bridge) is a versatile command-line tool that lets you communicate with a device.

## Prerequisites
1. Enable **Developer Options** on your Android device (Tap 'Build Number' 7 times in Settings > About Phone).
2. Enable **USB Debugging** in Developer Options.
3. Connect your device to your computer via USB (or set up Wireless Debugging).

## Core Commands

### 1. Device Connection
List all connected devices. If your device shows as `unauthorized`, accept the prompt on your phone's screen.
```bash
adb devices
```
Connect to a device over Wi-Fi (requires initial USB setup or Android 11+ Wireless Debugging):
```bash
adb connect <device-ip-address>:<port>
```

### 2. App Installation & Management
Install an APK file to the device:
```bash
adb install path/to/your/app.apk
```
Re-install/Update an app keeping its data:
```bash
adb install -r path/to/your/app.apk
```
Uninstall an app (you need the package name, e.g., `com.example.app`):
```bash
adb uninstall <package-name>
```

### 3. Debugging & Logs
View the live logcat (system logs, crashes, print statements):
```bash
adb logcat
```
Filter logs by a specific tag:
```bash
adb logcat -s "YourTag"
```
Clear the logcat buffer:
```bash
adb logcat -c
```

### 4. File Transfer
Push a file from your computer to the device:
```bash
adb push path/on/computer /sdcard/path/on/device
```
Pull a file from the device to your computer:
```bash
adb pull /sdcard/path/on/device path/on/computer
```

### 5. Shell Access
Open an interactive shell on the device to run Linux commands:
```bash
adb shell
```

## Pro-tips
* Restart adb server if things get glitchy: `adb kill-server` then `adb start-server`
* Take a screenshot: `adb shell screencap -p /sdcard/screen.png`
