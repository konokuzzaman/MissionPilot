#include "ultrasonic.h"
#include "config.h"

// Two HC-SR04, read one after the other (left, right, left, ...) so their pings don't mix.
// Each sensor gets a status so the app can tell "nothing in front" from "sensor not working".

struct UsSensor {
  uint8_t trig, echo;
  float   cm;          // smoothed distance
  uint8_t status;
  uint8_t missCount;   // pings in a row with no echo
  uint32_t lastUs;     // last echo time in microseconds (0 = no echo)
  unsigned long highSinceMs;  // when ECHO was first seen HIGH before a ping (0 = not high)
};

static UsSensor sL = {PIN_US_L_TRIG, PIN_US_L_ECHO, US_MAX_CM, US_NO_ECHO, 0, 0, 0};
static UsSensor sR = {PIN_US_R_TRIG, PIN_US_R_ECHO, US_MAX_CM, US_NO_ECHO, 0, 0, 0};
static bool pollLeftNext = true;

void ultrasonicInit() {
  // Pull-down: a loose or wrong ECHO wire reads LOW (no echo) instead of a random HIGH
  pinMode(sL.trig, OUTPUT); pinMode(sL.echo, INPUT_PULLDOWN);
  pinMode(sR.trig, OUTPUT); pinMode(sR.echo, INPUT_PULLDOWN);
  digitalWrite(sL.trig, LOW);
  digitalWrite(sR.trig, LOW);
}

static void ping(UsSensor &s) {
  // ECHO still HIGH before we trigger: many HC-SR04 clones keep ECHO high for up to ~200 ms
  // after a ping that found nothing. That is normal: skip this ping and wait.
  // Only if it stays HIGH for over 1 second is the wiring really wrong (stuck).
  if (digitalRead(s.echo) == HIGH) {
    unsigned long now = millis();
    if (s.highSinceMs == 0) s.highSinceMs = now;
    if (now - s.highSinceMs > 1000) { s.status = US_STUCK; s.cm = US_MAX_CM; }
    s.lastUs = 0;
    // Some clones keep ECHO HIGH until they get a new trigger: send one anyway (no measuring)
    digitalWrite(s.trig, HIGH);
    delayMicroseconds(10);
    digitalWrite(s.trig, LOW);
    return;
  }
  s.highSinceMs = 0;
  if (s.status == US_STUCK) s.status = US_NO_ECHO;   // recovered

  digitalWrite(s.trig, LOW);
  delayMicroseconds(2);
  digitalWrite(s.trig, HIGH);
  delayMicroseconds(10);
  digitalWrite(s.trig, LOW);

  // 15 ms timeout (~250 cm) keeps the 100 Hz loop running
  unsigned long us = pulseIn(s.echo, HIGH, 15000UL);
  s.lastUs = us;
  if (us == 0) {
    // One miss can be a soft or angled object. After 3 misses in a row: report "far".
    if (s.missCount < 255) s.missCount++;
    if (s.missCount >= 3) { s.status = US_NO_ECHO; s.cm = US_MAX_CM; }
    return;
  }

  float cm = us * 0.0343f * 0.5f;
  if (cm < 2.0f) cm = 2.0f;
  if (cm > US_MAX_CM) cm = US_MAX_CM;
  // jump straight to the new value when the sensor just started seeing something
  if (s.status != US_OK) s.cm = cm;
  else s.cm = 0.6f * s.cm + 0.4f * cm;
  s.status = US_OK;
  s.missCount = 0;
}

void ultrasonicUpdate() {
  if (pollLeftNext) ping(sL); else ping(sR);
  pollLeftNext = !pollLeftNext;
}

float   ultrasonicGetLeftCm()      { return sL.cm; }
float   ultrasonicGetRightCm()     { return sR.cm; }
float   ultrasonicGetMinCm()       { return (sL.cm < sR.cm) ? sL.cm : sR.cm; }
uint8_t ultrasonicGetLeftStatus()  { return sL.status; }
uint8_t ultrasonicGetRightStatus() { return sR.status; }
uint32_t ultrasonicGetLeftEchoUs()  { return sL.lastUs; }
uint32_t ultrasonicGetRightEchoUs() { return sR.lastUs; }
uint8_t ultrasonicGetLeftEchoLevel()  { return digitalRead(sL.echo) == HIGH; }
uint8_t ultrasonicGetRightEchoLevel() { return digitalRead(sR.echo) == HIGH; }
