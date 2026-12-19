# Mission Pilot hardware tests

Run them **in order**. Each test checks one part. Do not go to the next test until the current one passes.
Flash with the ST-Link (battery OFF while connecting the ST-Link), then unplug it, set BOOT0 = 0, battery ON.

| Test | Board | Checks | Pass when |
|---|---|---|---|
| `test1_blink` | STM32 | Flashing works, program runs | PC13 LED blinks 1 s on / 1 s off |
| `test2_motor` | STM32 | L298N + motors | 10 s after power on: forward 5 s, stop, backward 5 s |
| `test3_bluetooth` | STM32 | HC-05 link + motors | App Tools -> Test console shows `LOCKED BAUD 9600` and wheels move with F/B/L/R |
| `test4_ultrasonic` | STM32 | Both HC-SR04 + dividers | LED turns ON when a hand is closer than 25 cm; console shows both distances |
| `test5_imu` | STM32 | MPU6050 | Console shows `MPU6050 OK`; gyro Z changes sign when turning left / right |
| `test6_battery` | STM32 | Battery divider on PA4 | Console voltage matches a multimeter within 0.2 V |
| `test7_esp32cam` | ESP32-CAM | Camera + Wi-Fi hotspot | Phone browser at http://192.168.4.1 shows a new photo every second |

## LED codes (PC13, no phone needed)

| Test | LED |
|---|---|
| 1 | blink 1 Hz = OK, no blink = not running |
| 2 | blinking 10 s, ON while the motors run, then OFF |
| 3 | 1 Hz = nothing received, 4 Hz = data but wrong baud, very fast = commands OK |
| 4 | ON = obstacle closer than 25 cm |
| 5 | 1 Hz = MPU OK, 8 Hz = MPU not found, ON = turning |
| 6 | 1 Hz = battery OK, 5 Hz = battery low, OFF = no reading on PA4 |

## Seeing test output on the phone
Tests 3 to 6 send text over the HC-05 at 9600 baud.
Open the Mission Pilot app -> **Tools** -> **Test console** -> Connect.
Any "Serial Bluetooth Terminal" app also works.
If test 3 showed `LOCKED BAUD` with another number, change `BT_BAUD` at the top of tests 4-6 and in `firmware_stm32/config.h`.

## Ready-made hex (no Arduino IDE needed)
Every test is also in the top-level `hex/` folder, built for both chips (STM32F103C8 and C6).
Flash with STM32CubeProgrammer. See `hex/README.md`.
