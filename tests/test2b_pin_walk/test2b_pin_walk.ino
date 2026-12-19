/*
  Mission Pilot - TEST 2B: Pin walk (STM32 Blue Pill, Arduino IDE)

  Checks the 4 motor pins one at a time. No PWM. Repeats forever.
  Works with or without the L298N connected.

  Before each step the PC13 LED blinks N times = step number:
    1 blink : A8  ON 3 s  (L298N IN1 -> left motor forward)
    2 blinks: A9  ON 3 s  (L298N IN2 -> left motor backward)
    3 blinks: A10 ON 3 s  (L298N IN3 -> right motor forward)
    4 blinks: A11 ON 3 s  (L298N IN4 -> right motor backward)

  Without the L298N: put an LED + 1k resistor from the pin to GND.
  The LED must light only during its own step.
  With the L298N: ENA + ENB jumpers ON, STM32 GND connected to L298N GND.
*/

#include <Arduino.h>

const uint32_t PINS[4] = {PA8, PA9, PA10, PA11};
#define PIN_LED PC13   // onboard LED, LOW = ON

void allOff() {
  for (int i = 0; i < 4; i++) digitalWrite(PINS[i], LOW);
}

void setup() {
  for (int i = 0; i < 4; i++) {
    pinMode(PINS[i], OUTPUT);
    digitalWrite(PINS[i], LOW);
  }
  pinMode(PIN_LED, OUTPUT);
  digitalWrite(PIN_LED, HIGH);
  delay(2000);
}

void loop() {
  for (int step = 0; step < 4; step++) {
    allOff();
    for (int b = 0; b <= step; b++) {          // blink step number
      digitalWrite(PIN_LED, LOW);  delay(250);
      digitalWrite(PIN_LED, HIGH); delay(250);
    }
    delay(500);
    digitalWrite(PIN_LED, LOW);                // LED on while the pin is on
    digitalWrite(PINS[step], HIGH);
    delay(3000);
    allOff();
    digitalWrite(PIN_LED, HIGH);
    delay(1000);
  }
  delay(2000);
}
