/*
  Mission Pilot - TEST 6: Battery voltage reading (STM32 Blue Pill)

  Wiring: Battery + (after switch and fuse) -> 30k -> PA4 -> 10k -> GND
          HC-05 (optional, to see numbers): TXD -> PA3, RXD -> PA2

  Measure the battery with a multimeter and compare with the value shown.
  They should agree within about 0.2 V. If not, change DIVIDER_RATIO:
      DIVIDER_RATIO = (multimeter volts) / (PA4 volts shown)

  Without a phone (PC13 LED):
    slow blink (1 Hz)  = battery OK (10.5 V or more)
    fast blink (5 Hz)  = battery LOW, charge it
    LED off            = reading near 0 V -> divider not connected to PA4
  With the app (Tools -> Test console):
    prints "BATTERY 11.85 V   (PA4 2.96 V)  OK" twice a second.
*/

#include <Arduino.h>

#define PIN_BAT       PA4
#define PIN_LED       PC13
#define BT_BAUD       9600
#define DIVIDER_RATIO 4.0f     // (30k + 10k) / 10k
#define LOW_V         10.5f

// STM32duino core 3.x renamed the UART class to Uart; 2.x calls it HardwareSerial.
#if defined(STM32_CORE_VERSION_MAJOR) && (STM32_CORE_VERSION_MAJOR >= 3)
  #define BT_UART_CLASS Uart
#else
  #define BT_UART_CLASS HardwareSerial
#endif
BT_UART_CLASS BT(PA3, PA2);

float vPack = 0;
unsigned long lastRead = 0, lastPrint = 0, lastBlink = 0;
bool ledOn = false;

void fmt2(char *buf, float v) {
  long t = (long)(v * 100.0f + 0.5f);
  if (t < 0) t = 0;
  sprintf(buf, "%ld.%02ld", t / 100, t % 100);
}

void sendTel(float v) {
  char s[12], body[64];
  fmt2(s, v);
  snprintf(body, sizeof(body), "TEL,0,0.0,0.0,%s,0.0,0,0", s);
  uint8_t cs = 0;
  for (char *p = body; *p; p++) cs ^= (uint8_t)*p;
  char line[80];
  snprintf(line, sizeof(line), "$%s*%02X", body, cs);
  BT.println(line);
}

void setup() {
  pinMode(PIN_LED, OUTPUT); digitalWrite(PIN_LED, HIGH);
  pinMode(PIN_BAT, INPUT_ANALOG);
  analogReadResolution(12);
  BT.begin(BT_BAUD);
  delay(200);
  BT.println("TEST 6 BATTERY READY");
}

void loop() {
  unsigned long now = millis();

  if (now - lastRead >= 50) {
    lastRead = now;
    long sum = 0;
    for (int i = 0; i < 8; i++) sum += analogRead(PIN_BAT);
    float vPin = (sum / 8.0f) / 4095.0f * 3.3f;
    float v = vPin * DIVIDER_RATIO;
    vPack = (vPack == 0) ? v : 0.8f * vPack + 0.2f * v;
  }

  if (vPack < 1.0f) {
    digitalWrite(PIN_LED, HIGH);                 // off: nothing on PA4
  } else {
    unsigned long period = (vPack < LOW_V) ? 100 : 500;
    if (now - lastBlink >= period) { lastBlink = now; ledOn = !ledOn; digitalWrite(PIN_LED, ledOn ? LOW : HIGH); }
  }

  if (now - lastPrint >= 500) {
    lastPrint = now;
    char a[12], b[12], line[64];
    fmt2(a, vPack); fmt2(b, vPack / DIVIDER_RATIO);
    const char *st = (vPack < 1.0f) ? "NO READING" : (vPack < LOW_V ? "LOW - CHARGE" : "OK");
    snprintf(line, sizeof(line), "BATTERY %s V   (PA4 %s V)  %s", a, b, st);
    BT.println(line);
    sendTel(vPack);
  }
}
