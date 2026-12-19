# Mission Pilot Rover

A small two-wheel rover controlled from an Android phone. An **STM32 Blue Pill** drives the motors and reads the sensors, an **HC-05** carries the Bluetooth commands, an **ESP32-CAM** streams live video over its own Wi-Fi, and the **Android app** offers remote control, camera driving, ArUco marker missions, obstacle avoidance and live sensor data.

<p align="center">
  <img src="docs/3d/rover_3d_spin.gif" alt="Mission Pilot rover 3D model turning" width="560">
</p>

## Contents
[Team](#team) · [3D model](#3d-model) · [Architecture](#architecture) · [Pin diagram](#pin-diagram) · [Repository layout](#repository-layout) · [Android app](#android-app) · [Bring-up](#step-by-step-bring-up) · [Protocol](#protocol-bluetooth-9600-baud) · [Safety](#safety)

## Team

| | GitHub |
|---|---|
| <img src="https://github.com/konokuzzaman.png" width="48" alt=""> | [Md. Konok-uz-zaman (@konokuzzaman)](https://github.com/konokuzzaman) |
| <img src="https://github.com/wahiPP.png" width="48" alt=""> | [Wahiduzzaman Mahin (@wahiPP)](https://github.com/wahiPP) |
| <img src="https://github.com/shishirbaidya.png" width="48" alt=""> | [Shishir Baidya (@shishirbaidya)](https://github.com/shishirbaidya) |
| <img src="https://github.com/hulkseeb.png" width="48" alt=""> | [Ahidul Hasan Dipu (@hulkseeb)](https://github.com/hulkseeb) |
| <img src="https://github.com/zesun04.png" width="48" alt=""> | [Zesun Thakur (@zesun04)](https://github.com/zesun04) |

## 3D model

| File | What it is |
|---|---|
| [`docs/3d/rover.stl`](docs/3d/rover.stl) | 3D model. GitHub shows it in a viewer you can rotate: click the file |
| [`docs/3d/rover.glb`](docs/3d/rover.glb) | Same model with colours, for Blender, Windows 3D Viewer or any glTF viewer |
| [`docs/3d/index.html`](docs/3d/index.html) | Interactive page: auto spin, drag to rotate, part labels, exploded view, top/side/front views. Open it in a browser (needs internet), or turn on GitHub Pages for the repo and open `/docs/3d/` |
| [`docs/3d/rover_3d.png`](docs/3d/rover_3d.png) | Still picture |

## Architecture

```mermaid
flowchart LR
  subgraph PHONE["Android phone (app)"]
    UI["Drive · Camera · Auto · Avoid · Sensors · Reports"]
    CV["OpenCV ArUco tracker"]
  end

  subgraph ROVER["Rover"]
    HC05["HC-05 Bluetooth"]
    STM["STM32F103 Blue Pill<br/>100 Hz control loop"]
    L298["L298N motor driver"]
    ML["Left TT motor"]
    MR["Right TT motor"]
    US["2× HC-SR04<br/>ultrasonic"]
    IMU["MPU6050 gyro"]
    BATT["3S battery 12.6 V"]
    B1["LM2596 #1 → 5 V"]
    B2["LM2596 #2 → 5 V"]
    CAM["ESP32-CAM<br/>Wi-Fi hotspot + video"]
  end

  UI -->|"Bluetooth: $CMD 20 Hz"| HC05
  HC05 -->|"$TEL / $TE2 / $RAW"| UI
  HC05 <-->|"UART 9600 (PA2/PA3)"| STM
  STM -->|"PWM PA8–PA11"| L298
  L298 --> ML
  L298 --> MR
  US -->|"TRIG PB0/PB10 · ECHO PB12/PB11"| STM
  IMU -->|"I2C PB8/PB9"| STM
  BATT -->|"divider → PA4"| STM
  BATT -->|"12 V"| L298
  BATT --> B1
  BATT --> B2
  B1 -->|"5 V"| STM
  B1 -->|"5 V"| HC05
  B1 -->|"5 V"| US
  B2 -->|"5 V"| CAM
  CAM -->|"Wi-Fi MissionPilot-CAM: MJPEG video"| CV
  CV --> UI
```

**How the parts share the work**

| Part | Job |
|---|---|
| Android app | User interface, joystick, camera view, ArUco mission logic, reports |
| STM32 | Motor PWM, ultrasonic and gyro reading, battery monitor, obstacle avoid mode, safety stops, watchdog |
| HC-05 | Bluetooth Classic serial link between phone and STM32 |
| ESP32-CAM | Its own Wi-Fi hotspot, live MJPEG video, flash light, Slow / Medium / Fast camera modes |
| L298N | Drives both motors from the 12 V battery (ENA/ENB jumpers on, speed by PWM on IN1–IN4) |

## Pin diagram

### STM32 Blue Pill

| STM32 pin | Connects to | Notes |
|---|---|---|
| PA8 | L298N IN1 | Left motor forward (PWM, TIM1 CH1) |
| PA9 | L298N IN2 | Left motor backward (PWM, TIM1 CH2) |
| PA10 | L298N IN3 | Right motor forward (PWM, TIM1 CH3) |
| PA11 | L298N IN4 | Right motor backward (PWM, TIM1 CH4) |
| PA2 | HC-05 RXD | STM32 sends (USART2 TX), 9600 baud |
| PA3 | HC-05 TXD | STM32 receives (USART2 RX) |
| PA4 | Battery divider middle | +12.6 V → 30 kΩ → PA4 → 10 kΩ → GND |
| PB0 | Left HC-SR04 TRIG | Direct wire |
| PB12 | Left HC-SR04 ECHO | Direct wire, PB12 is 5 V tolerant |
| PB10 | Right HC-SR04 TRIG | Direct wire |
| PB11 | Right HC-SR04 ECHO | Direct wire, PB11 is 5 V tolerant |
| PB8 | MPU6050 SCL | Software I2C |
| PB9 | MPU6050 SDA | Software I2C |
| PC13 | On-board LED | Slow blink = running, fast blink = commands arriving |
| 5V / GND | LM2596 #1 output | 5.00 V, common ground |

### Modules

| Module | Pin | Connects to |
|---|---|---|
| HC-05 | VCC / GND | 5 V (LM2596 #1) / GND |
| HC-SR04 ×2 | VCC / GND | 5 V (LM2596 #1) / GND |
| MPU6050 (GY-521) | VCC / GND | 5 V (LM2596 #1) or STM32 3.3 V / GND |
| ESP32-CAM | 5V / GND | LM2596 #2 output / GND. No data wires: video goes over its own Wi-Fi |
| L298N | 12V / GND | Battery + (after switch and fuse) / battery − |
| L298N | 5V terminal | Not connected (5V-EN jumper on) |
| L298N | ENA / ENB | Jumpers on, no wire |
| L298N | OUT1+OUT2 / OUT3+OUT4 | Left motor / right motor |

All grounds are joined: battery −, both bucks, L298N, STM32 and every module.

### ESP32-CAM flashing wiring (ESP32 dev kit as USB adapter)

| Dev kit | ESP32-CAM | Note |
|---|---|---|
| EN | dev kit GND | Keeps the dev kit's own ESP32 off |
| VIN (5 V) | 5V | One power source only while flashing |
| GND | GND | |
| TX0 | U0T | Straight, not crossed |
| RX0 | U0R | Straight, not crossed |
| - | IO0 → GND jumper | Upload mode. Remove it and press RST after flashing |

### Drawings

<p align="center"><img src="docs/images/signal_wiring.png" alt="Signal wiring diagram" width="900"></p>
<p align="center"><img src="docs/images/power_wiring.png" alt="Power and ground wiring diagram" width="900"></p>
<p align="center"><img src="docs/images/l298n_wiring.png" alt="L298N wiring close-up" width="900"></p>

## Repository layout

| Folder | What it is |
|---|---|
| `firmware_stm32/` | Main STM32 firmware: motors, ultrasonic, gyro, battery, obstacle avoid mode, safety, Bluetooth protocol. All settings in `config.h` |
| `esp32_cam/` | ESP32-CAM firmware: Wi-Fi hotspot `MissionPilot-CAM`, video at `http://192.168.4.1:81/stream`, page at `http://192.168.4.1` |
| `android_app/` | Android Studio project (Kotlin, Jetpack Compose, OpenCV) |
| `tests/` | 7 hardware tests: blink, motor, Bluetooth, ultrasonic, gyro, battery, ESP32-CAM |
| `hex/` | Ready-to-flash files: STM32 `.hex` (C6 and C8 chips) and the ESP32-CAM `.bin` |
| `docs/` | Wiring diagrams (`images/`) and the 3D model (`3d/`) |
| `laptop_python/` | Optional laptop scripts |

## Android app

| Tab | Needs | What it does |
|---|---|---|
| Drive | Bluetooth | Joystick, speed, balance trim, live sensor panel |
| Camera | Bluetooth + camera Wi-Fi | Live video with joystick, light, Slow / Medium / Fast camera modes |
| Auto | Bluetooth + camera Wi-Fi | Rover visits ArUco markers 0, 1, 2 by itself and saves a report |
| Avoid | Bluetooth | Rover drives by itself, backs up and turns away from obstacles |
| Sensors | Bluetooth | Every raw sensor value: echo times, pin levels, gyro raw, battery ADC, raw lines |
| Reports | - | Mission reports with charts, share as CSV |
| Tools | - | Connections, camera test, Bluetooth test console |

Build: open `android_app` in Android Studio (**File > Open**), wait for Gradle sync, press **Run**. Details in `android_app/README.md`.

## Step-by-step bring-up

1. Wire everything as in the [pin diagram](#pin-diagram).
2. Run the hardware tests in `tests/` in order (1 to 7).
3. Flash `hex/STM32F103C6/0_MAIN_firmware.hex` (or the C8 one) with STM32CubeProgrammer.
4. Flash `hex/ESP32CAM_MissionPilot_v5_0x0.bin` at address `0x0` with https://espressif.github.io/esptool-js/.
5. Phone: pair HC-05 (PIN 1234), join Wi-Fi `MissionPilot-CAM` (password `missionpilot`).
6. App: Drive tab first, then Sensors, Camera, Avoid and Auto.

## Protocol (Bluetooth, 9600 baud)
- Phone → STM32, 20 Hz: `$CMD,<seq>,<left -255..255>,<right>,<flags>*<XOR hex>` (flags: bit 0 unlock, bit 1 avoid mode)
- STM32 → phone, 8 Hz: `$TEL,<state>,<usL>,<usR>,<vBat>,<gyroZ>,<rxOk>,<rxBad>*<XOR hex>`
  then `$TE2,<imu>,<heading>,<usLst>,<usRst>,<avoid>*<XOR hex>`
- STM32 → phone, 2 Hz: `$RAW,<echoL us>,<echoR us>,<gyro raw Z>,<battery ADC>,<i2c diag>,<echoL pin>,<echoR pin>*<XOR hex>`
- XOR checksum of all characters between `$` and `*`.
- State: 0 NORMAL, 1 SAFE_STOP (obstacle closer than 10 cm), 2 COMM_LOSS (no command for 300 ms).

## Safety
- Motors stop if no command arrives for 300 ms (app closed, Bluetooth lost).
- Forward driving stops when an obstacle is closer than 10 cm (`SAFE_STOP_DIST_CM`). Reversing and turning still work.
- Low-battery stop is off (`ENABLE_LOW_BATTERY_STOP 0` in `config.h`). Charge the 3S pack before it drops below about 9 V.
- Hardware watchdog resets the STM32 if the firmware hangs.
- Always turn the battery off before connecting the ST-Link.
