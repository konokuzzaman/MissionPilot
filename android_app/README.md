# Mission Pilot - Android App v2 (Kotlin + Jetpack Compose)

Controls the Mission Pilot rover from an Android phone. No laptop needed.

- **Bluetooth Classic (HC-05)**: drive commands 20 times a second, telemetry back 10 times a second
- **Wi-Fi from the ESP32-CAM** (`MissionPilot-CAM`, camera at `192.168.4.1`): live video
- **OpenCV ArUco**: the autonomous marker mission runs on the phone

## Tabs

| Tab | Needs | What it does |
|---|---|---|
| Drive | Bluetooth | Joystick, speed slider, STOP, gauges for battery, both distances and turning rate |
| Camera | Bluetooth + camera Wi-Fi | Live video with distances on screen, joystick, light on/off, full screen |
| Auto | Bluetooth + camera Wi-Fi | Visits markers 0, 1, 2 in order; live progress; settings and one-tap stop-size calibration |
| Reports | - | Every mission is saved with charts: obstacle distance, motor commands, gyro, battery, time per phase, waypoint times, events. Share as CSV. |
| Avoid | Bluetooth | Rover drives by itself with the ultrasonic sensors: backs up and turns away from obstacles |
| Sensors | Bluetooth | Every raw sensor value: ultrasonic echo times and pin levels, gyro raw and search result, battery ADC, raw lines |
| Tools | - | Bluetooth and camera setup, Auto unlock switch (on by default), camera test, test console for the hardware tests |

The top bar always shows Bluetooth, camera, battery and rover state. Tap the Bluetooth chip to connect.

## Open and build in Android Studio
1. Install **Android Studio** (Koala or newer).
2. **File > Open** and choose this `android_app` folder (the one with `settings.gradle.kts`).
3. Wait for **Gradle sync** to finish (the first time downloads Gradle 8.7 and the libraries).
4. Phone: turn on **Developer options > USB debugging**, plug it in, press the green **Run** button.
5. For an APK file: **Build > Build App Bundle(s) / APK(s) > Build APK(s)**.
   The file is `app/build/outputs/apk/debug/app-debug.apk`.

Command line (optional): `gradlew assembleDebug` (Windows) or `./gradlew assembleDebug` (Mac/Linux).

## Project layout
```
android_app/
  settings.gradle.kts, build.gradle.kts, gradle.properties
  gradlew, gradlew.bat, gradle/wrapper/        Gradle wrapper 8.7
  app/
    build.gradle.kts                           SDK 34, min SDK 24, Compose, OpenCV 4.10
    proguard-rules.pro
    src/main/AndroidManifest.xml
    src/main/java/com/missionpilot/app/*.kt    all app code
    src/main/res/                              theme, colours, launcher icon, file sharing paths
```

## Use
1. Phone Settings -> Bluetooth -> pair **HC-05** (PIN 1234). Only once.
2. Rover battery ON. Phone Wi-Fi -> join **MissionPilot-CAM**, password **missionpilot**.
   If Android says "No internet", choose **Stay connected**. Mobile data can stay on: the app sends camera traffic over Wi-Fi itself.
3. Open the app -> tap the red **BT** chip -> choose HC-05.
4. **Drive** tab: drag the joystick. **Camera** tab: video + joystick. **Auto** tab: Start mission.
5. **Reports** tab: open a mission to see its charts. **Share CSV** sends the data to WhatsApp, Drive, email, etc.

## Files
| File | What it does |
|---|---|
| `Protocol.kt` | `$CMD` / `$TEL` packets and XOR checksum |
| `BluetoothLink.kt` | HC-05 connection, 20 Hz heartbeat, telemetry, raw log, raw send for tests |
| `MjpegStream.kt` | ESP32-CAM video and commands, forced over Wi-Fi |
| `ArucoTracker.kt` | OpenCV ArUco detection (DICT_4X4_50) |
| `RoverViewModel.kt` | App state, joystick mixing, autonomous mission, report recording |
| `Report.kt` | Mission report data, JSON storage, CSV export |
| `Ui.kt` | Theme, gauges, joystick, video view, buttons |
| `Charts.kt` | Line charts, phase strip and bars, waypoint timeline |
| `Screens.kt` | Drive, Camera, Auto, Reports, Tools screens |
| `MainActivity.kt` | Top status bar, bottom navigation, Bluetooth connect dialog |
