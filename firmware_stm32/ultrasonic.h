#ifndef ULTRASONIC_H
#define ULTRASONIC_H

#include <Arduino.h>

// Ultrasonic status, sent to the app in telemetry
#define US_OK        0   // echo received, distance is real
#define US_NO_ECHO   1   // no echo: nothing within ~250 cm, or TRIG/ECHO/5V not connected
#define US_STUCK     2   // ECHO pin HIGH for over 1 s: wiring / divider problem

#define US_MAX_CM    250.0f

void    ultrasonicInit();
void    ultrasonicUpdate();      // call at ~20 Hz (alternates L and R sensors)
float   ultrasonicGetLeftCm();   // smoothed; 250 when nothing seen
float   ultrasonicGetRightCm();
float   ultrasonicGetMinCm();
uint8_t ultrasonicGetLeftStatus();
uint8_t ultrasonicGetRightStatus();
uint32_t ultrasonicGetLeftEchoUs();    // raw echo time, 0 = no echo
uint32_t ultrasonicGetRightEchoUs();
uint8_t ultrasonicGetLeftEchoLevel();   // ECHO pin right now: 1 = HIGH
uint8_t ultrasonicGetRightEchoLevel();

#endif
