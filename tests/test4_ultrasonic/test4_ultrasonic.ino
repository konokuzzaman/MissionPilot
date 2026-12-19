/*
  Mission Pilot - TEST 4: Ultrasonic sensors (STM32 Blue Pill)

  Wiring:
    Left  HC-SR04: TRIG -> PB0,  ECHO -> PB12 (direct, PB12 is 5 V tolerant)
    Right HC-SR04: TRIG -> PB10, ECHO -> PB11 (direct, PB11 is 5 V tolerant)
    Both VCC -> 5V (Buck 1), GND -> GND
    HC-05 (optional, to see numbers): TXD -> PA3, RXD -> PA2

  Without a phone:
    PC13 LED ON  = something closer than 25 cm in front of either sensor
    PC13 LED OFF = path clear
  With the app (Tools -> Test console) or any Bluetooth terminal app:
    prints "LEFT 23.4 cm   RIGHT 120.0 cm" 4 times a second.
    A reading of "--" means no echo (nothing within 2.5 m, or a wiring problem).
*/

#include <Arduino.h>

#define PIN_L_TRIG PB0
#define PIN_L_ECHO PB12
#define PIN_R_TRIG PB10
#define PIN_R_ECHO PB11
#define PIN_LED    PC13
#define BT_BAUD    9600      // change if test 3 showed "LOCKED BAUD" with another number
#define NEAR_CM    25.0f

// STM32duino core 3.x renamed the UART class to Uart; 2.x calls it HardwareSerial.
#if defined(STM32_CORE_VERSION_MAJOR) && (STM32_CORE_VERSION_MAJOR >= 3)
  #define BT_UART_CLASS Uart
#else
  #define BT_UART_CLASS HardwareSerial
#endif
BT_UART_CLASS BT(PA3, PA2);

float distL = 250.0f, distR = 250.0f;
unsigned long lastPing = 0, lastPrint = 0;
bool pingLeft = true;

float ping(uint32_t trig, uint32_t echo) {
  digitalWrite(trig, LOW);  delayMicroseconds(2);
  digitalWrite(trig, HIGH); delayMicroseconds(10);
  digitalWrite(trig, LOW);
  unsigned long us = pulseIn(echo, HIGH, 15000UL);   // 15 ms = about 2.5 m
  if (us == 0) return 250.0f;
  return us * 0.0343f / 2.0f;
}

// Writes value with 1 decimal into buf (no printf float on STM32)
void fmt1(char *buf, float v) {
  long t = (long)(v * 10.0f + (v >= 0 ? 0.5f : -0.5f));
  if (t < 0) { *buf++ = '-'; t = -t; }
  sprintf(buf, "%ld.%ld", t / 10, t % 10);
}

void sendTel(float l, float r) {
  char a[12], b[12], body[64];
  fmt1(a, l); fmt1(b, r);
  snprintf(body, sizeof(body), "TEL,0,%s,%s,0.00,0.0,0,0", a, b);
  uint8_t cs = 0;
  for (char *p = body; *p; p++) cs ^= (uint8_t)*p;
  char line[80];
  snprintf(line, sizeof(line), "$%s*%02X", body, cs);
  BT.println(line);
}

void setup() {
  pinMode(PIN_L_TRIG, OUTPUT); pinMode(PIN_R_TRIG, OUTPUT);
  pinMode(PIN_L_ECHO, INPUT);  pinMode(PIN_R_ECHO, INPUT);
  digitalWrite(PIN_L_TRIG, LOW); digitalWrite(PIN_R_TRIG, LOW);
  pinMode(PIN_LED, OUTPUT); digitalWrite(PIN_LED, HIGH);
  BT.begin(BT_BAUD);
  delay(200);
  BT.println("TEST 4 ULTRASONIC READY");
}

void loop() {
  unsigned long now = millis();

  // Ping one sensor every 40 ms, alternating, so they do not hear each other
  if (now - lastPing >= 40) {
    lastPing = now;
    if (pingLeft) distL = ping(PIN_L_TRIG, PIN_L_ECHO);
    else          distR = ping(PIN_R_TRIG, PIN_R_ECHO);
    pingLeft = !pingLeft;
  }

  bool near = (distL < NEAR_CM) || (distR < NEAR_CM);
  digitalWrite(PIN_LED, near ? LOW : HIGH);

  if (now - lastPrint >= 250) {
    lastPrint = now;
    char a[12], b[12], line[64];
    if (distL >= 249.0f) strcpy(a, "--"); else fmt1(a, distL);
    if (distR >= 249.0f) strcpy(b, "--"); else fmt1(b, distR);
    snprintf(line, sizeof(line), "LEFT %s cm   RIGHT %s cm%s", a, b, near ? "   NEAR!" : "");
    BT.println(line);
    sendTel(distL, distR);
  }
}
