# Ready-to-flash hex files (STM32 Blue Pill)

Built from the source in this repository with the STM32duino core 3.1.0.
Wiring: the current pin table (L298N ENA/ENB jumpers ON, IN1-IN4 on PA8-PA11).

## Which folder?
Read the text on the big chip of the Blue Pill:
- `STM32F103C8T6` (most Blue Pills) -> folder `STM32F103C8`
- `STM32F103C6T6` -> folder `STM32F103C6`

## Files
| File | What it is |
|---|---|
| `0_MAIN_firmware.hex` | The rover firmware with every app mode: Drive, Camera, Auto (ArUco), Avoid, Sensors. 10 cm obstacle stop, Bluetooth timeout, no low-battery stop, gyro = data only |
| `test1_blink.hex` | PC13 LED blinks 1 s on / 1 s off |
| `test2_motor.hex` | 10 s wait, forward 5 s, stop, backward 5 s |
| `test2c_speed_ramp.hex` | Speed check: 5 levels 20% to 80%, LED blinks the level |
| `test2b_pin_walk.hex` | A8, A9, A10, A11 switched on one at a time, repeats |
| `test_pin_selftest.hex` | Wire from A8..A11 to B12, LED blinks the pin number |
| `test3_bluetooth.hex` | HC-05 link + motors, auto baud |
| `test4_ultrasonic.hex` | Both distance sensors (ECHO on PB12 left / PB11 right, direct wires). Hand < 25 cm = LED on |
| `test5_imu.hex` | MPU6050 gyro |
| `test6_battery.hex` | Battery voltage on PA4 |

## ESP32-CAM
`ESP32CAM_MissionPilot_v5_0x0.bin` (in this folder): camera firmware, Wi-Fi hotspot MissionPilot-CAM / missionpilot,
page 192.168.4.1, Slow / Medium / Fast modes. Works with OV2640 and GC2145 cameras.
Flash at address **0x0** with https://espressif.github.io/esptool-js/ (115200 baud). Wiring: see "ESP32-CAM flashing wiring" in the main README.

## Flash with STM32CubeProgrammer
1. Battery OFF. ST-Link to Blue Pill: 3.3V, GND, SWDIO, SWCLK.
2. STM32CubeProgrammer > ST-LINK > Connect.
3. Erasing & Programming > Browse the .hex > Verify programming > Start Programming.
4. Disconnect, unplug the ST-Link, BOOT0 = 0, battery ON.

If the HC-05 is not 9600 baud (test3 shows "LOCKED BAUD n"), change BT_BAUD in
`firmware_stm32/config.h` and rebuild the main firmware.
