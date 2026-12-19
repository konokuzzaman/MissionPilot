/*
  Mission Pilot - TEST 1: Blink (STM32 Blue Pill)

  Checks that you can flash the STM32 and that the program runs.
  Nothing else needs to be connected.

  Expected: the small LED next to the reset button (PC13) blinks
            1 second ON, 1 second OFF.
  If it does not blink: BOOT0 jumper must be on 0, press RESET, flash again.
*/

#include <Arduino.h>

#define PIN_LED PC13   // onboard LED, LOW = ON

void setup() {
  pinMode(PIN_LED, OUTPUT);
}

void loop() {
  digitalWrite(PIN_LED, LOW);    // ON
  delay(1000);
  digitalWrite(PIN_LED, HIGH);   // OFF
  delay(1000);
}
