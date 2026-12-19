#ifndef CONFIG_H
#define CONFIG_H

#include <Arduino.h>

// L298N Motor Driver Pins
//   ENA and ENB jumpers stay ON (motors always enabled by the L298N board itself).
//   Speed and direction are both made on the IN pins with PWM from TIM1:
//     forward  = PWM on IN1 (IN3), IN2 (IN4) low
//     backward = PWM on IN2 (IN4), IN1 (IN3) low
//   5V-EN jumper ON, L298N 5V screw terminal not connected (12 V battery setup).
#define PIN_MOTOR_L_IN1   PA8    // TIM1_CH1 -> L298N IN1
#define PIN_MOTOR_L_IN2   PA9    // TIM1_CH2 -> L298N IN2
#define PIN_MOTOR_R_IN3   PA10   // TIM1_CH3 -> L298N IN3
#define PIN_MOTOR_R_IN4   PA11   // TIM1_CH4 -> L298N IN4

// HC-05 Bluetooth UART2 Pins (Cross-wired: PA2 TX -> HC-05 RX, PA3 RX <- HC-05 TX)
#define PIN_BT_TX         PA2
#define PIN_BT_RX         PA3
#define BT_BAUD           9600    // Must match the HC-05. tests/test3_bluetooth shows it as "LOCKED BAUD <n>"

// Battery Voltage Divider (12.6V -> 30k -> PA4 -> 10k -> GND)
#define PIN_BAT_ADC       PA4
#define BAT_DIVIDER_RATIO 4.0f
#define NOMINAL_BAT_VOLTS 12.0f
#define LOW_BATTERY_VOLTS 10.2f
#define ENABLE_LOW_BATTERY_STOP 0   // 1 = motors stop below LOW_BATTERY_VOLTS (protects the cells). Turned off on request.
#define ENABLE_OBSTACLE_STOP    1   // 1 = forward driving stops when the ultrasonic sees something closer than SAFE_STOP_DIST_CM

// MPU6050 Gyro/IMU (Software I2C, 3.3V powered)
#define PIN_IMU_SCL       PB8
#define PIN_IMU_SDA       PB9

// Dual HC-SR04 Ultrasonic Sensors (Echo pins use 1k / 2k voltage divider to 3.3V)
#define PIN_US_L_TRIG     PB0
#define PIN_US_L_ECHO     PB12   // 5V tolerant: HC-SR04 ECHO can connect directly
#define PIN_US_R_TRIG     PB10
#define PIN_US_R_ECHO     PB11

// Blue Pill onboard LED (active LOW)
#define PIN_STATUS_LED    PC13

// Encoder-Free Control & Safety Constants
// Motor power source for the L298N "12V" terminal:
//   1 = from a buck converter (for example 7.5 V). The L298N drops about 2 V, so the
//       motors get about 5.5 V at full PWM: full PWM is allowed, no battery compensation.
//   0 = straight from the 12.6 V battery: PWM is capped so the TT motors see about 6-7 V.
#define MOTOR_SUPPLY_FROM_BUCK 0   // 0 = L298N 12V terminal straight from the 12.6 V battery (current setup)

#if MOTOR_SUPPLY_FROM_BUCK
  #define MIN_EFFECTIVE_PWM 130   // lower supply: needs more PWM to start the TT gearbox
  #define MAX_PWM           255
  #define BATTERY_COMPENSATION 0
#else
  #define MIN_EFFECTIVE_PWM 80    // overcomes L298N ~2 V drop & TT gearbox stiction
  #define MAX_PWM           170   // ~6-7 V average on TT motors. 255 = ~10 V -> overheats them
  #define BATTERY_COMPENSATION 1
#endif
#define SLEW_STEP_PWM     8       // Max PWM change per 10 ms tick (100 Hz)
#define GYRO_ASSIST       0       // 1 = gyro keeps straight driving straight. 0 = gyro only measures (data to the app)
#define GYRO_KP_STRAIGHT  1.8f    // Straight-line hold: PWM per deg/s of turning rate
#define GYRO_KH_STRAIGHT  2.5f    // Straight-line hold: PWM per degree of heading drift
#define GYRO_TRIM_MAX     45      // Max PWM correction from the gyro
#define STRAIGHT_BAND     20      // |left - right| command difference still treated as "straight"
#define GYRO_SIGN         1       // +1 if turning LEFT by hand shows a POSITIVE "Turn" value in the app.
                                  // If it shows negative, set -1 (MPU6050 mounted upside down).
#define SAFE_STOP_DIST_CM 10.0f   // Forward obstacle emergency stop threshold
#define COMM_TIMEOUT_MS   300     // Bluetooth link loss timeout

// ---- Obstacle avoid mode (switched on from the app) ----
#define AVOID_DIST_CM      30.0f  // obstacle closer than this -> back up and turn
#define AVOID_CLEAR_CM     45.0f  // keep turning until both sensors see at least this much space
#define AVOID_BACK_MS      600    // how long to reverse
#define AVOID_TURN_MIN_MS  350    // turn at least this long
#define AVOID_TURN_MAX_MS  2000   // no way out after this long -> back up again, try the other side
#define AVOID_DEFAULT_SPEED 140   // command speed (0..255) if the app sends none

#endif
