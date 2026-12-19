/*
  Mission Pilot - TEST 5: MPU6050 gyro (STM32 Blue Pill)

  Wiring: MPU6050 VCC -> STM32 3.3V, GND -> GND, SCL -> PB8, SDA -> PB9
          HC-05 (optional, to see numbers): TXD -> PA3, RXD -> PA2

  Keep the rover still for the first 2 seconds (gyro calibration).

  Without a phone (PC13 LED):
    slow blink (1 Hz)   = MPU6050 found and working
    fast blink (8 Hz)   = MPU6050 NOT found -> check SCL/SDA (not swapped?), 3.3V, GND
    LED ON steady       = rover is turning (|gyro Z| > 20 deg/s), rotate it by hand to test
  With the app (Tools -> Test console):
    prints "MPU6050 OK  WHO_AM_I=0x68" then "GYRO Z  -1.2 deg/s" 4 times a second.
    Turn the rover left: positive value. Turn right: negative value.
*/

#include <Arduino.h>

#define PIN_SCL  PB8
#define PIN_SDA  PB9
#define PIN_LED  PC13
#define BT_BAUD  9600
#define MPU_ADDR 0x68

// STM32duino core 3.x renamed the UART class to Uart; 2.x calls it HardwareSerial.
#if defined(STM32_CORE_VERSION_MAJOR) && (STM32_CORE_VERSION_MAJOR >= 3)
  #define BT_UART_CLASS Uart
#else
  #define BT_UART_CLASS HardwareSerial
#endif
BT_UART_CLASS BT(PA3, PA2);

static inline void sclHigh() { pinMode(PIN_SCL, INPUT_PULLUP); delayMicroseconds(4); }
static inline void sclLow()  { pinMode(PIN_SCL, OUTPUT); digitalWrite(PIN_SCL, LOW); delayMicroseconds(4); }
static inline void sdaHigh() { pinMode(PIN_SDA, INPUT_PULLUP); delayMicroseconds(4); }
static inline void sdaLow()  { pinMode(PIN_SDA, OUTPUT); digitalWrite(PIN_SDA, LOW); delayMicroseconds(4); }
static void i2cStart() { sdaHigh(); sclHigh(); sdaLow(); sclLow(); }
static void i2cStop()  { sdaLow(); sclHigh(); sdaHigh(); }

static bool i2cWriteByte(uint8_t b) {
  for (uint8_t i = 0; i < 8; i++) {
    if (b & 0x80) sdaHigh(); else sdaLow();
    b <<= 1; sclHigh(); sclLow();
  }
  sdaHigh(); sclHigh();
  bool ack = (digitalRead(PIN_SDA) == LOW);
  sclLow();
  return ack;
}

static uint8_t i2cReadByte(bool ack) {
  uint8_t b = 0;
  sdaHigh();
  for (uint8_t i = 0; i < 8; i++) {
    b <<= 1; sclHigh();
    if (digitalRead(PIN_SDA) == HIGH) b |= 1;
    sclLow();
  }
  if (ack) sdaLow(); else sdaHigh();
  sclHigh(); sclLow(); sdaHigh();
  return b;
}

// Returns -1 if the device does not answer
int readReg(uint8_t reg) {
  i2cStart();
  if (!i2cWriteByte((MPU_ADDR << 1) | 0)) { i2cStop(); return -1; }
  i2cWriteByte(reg);
  i2cStart();
  i2cWriteByte((MPU_ADDR << 1) | 1);
  uint8_t v = i2cReadByte(false);
  i2cStop();
  return v;
}

bool writeReg(uint8_t reg, uint8_t val) {
  i2cStart();
  if (!i2cWriteByte((MPU_ADDR << 1) | 0)) { i2cStop(); return false; }
  i2cWriteByte(reg); i2cWriteByte(val);
  i2cStop();
  return true;
}

int16_t readGyroZRaw() {
  i2cStart();
  if (!i2cWriteByte((MPU_ADDR << 1) | 0)) { i2cStop(); return 0; }
  i2cWriteByte(0x47);
  i2cStart();
  i2cWriteByte((MPU_ADDR << 1) | 1);
  uint8_t hi = i2cReadByte(true);
  uint8_t lo = i2cReadByte(false);
  i2cStop();
  return (int16_t)((hi << 8) | lo);
}

void fmt1(char *buf, float v) {
  long t = (long)(v * 10.0f + (v >= 0 ? 0.5f : -0.5f));
  if (t < 0) { *buf++ = '-'; t = -t; }
  sprintf(buf, "%ld.%ld", t / 10, t % 10);
}

void sendTel(float gz) {
  char g[12], body[64];
  fmt1(g, gz);
  snprintf(body, sizeof(body), "TEL,0,0.0,0.0,0.00,%s,0,0", g);
  uint8_t cs = 0;
  for (char *p = body; *p; p++) cs ^= (uint8_t)*p;
  char line[80];
  snprintf(line, sizeof(line), "$%s*%02X", body, cs);
  BT.println(line);
}

bool found = false;
float bias = 0, gz = 0;
unsigned long lastRead = 0, lastPrint = 0, lastBlink = 0, lastRetry = 0;
bool ledOn = false;

bool initMpu() {
  sclHigh(); sdaHigh();
  int who = readReg(0x75);   // WHO_AM_I
  char line[64];
  if (who < 0) {
    BT.println("MPU6050 NOT FOUND - check SCL=PB8, SDA=PB9, VCC=3.3V, GND");
    return false;
  }
  snprintf(line, sizeof(line), "MPU6050 OK  WHO_AM_I=0x%02X", who);
  BT.println(line);
  writeReg(0x6B, 0x00);      // wake up
  delay(100);
  BT.println("Calibrating gyro, keep still...");
  long sum = 0;
  for (int i = 0; i < 200; i++) { sum += readGyroZRaw(); delay(5); }
  bias = (sum / 200.0f) / 131.0f;
  BT.println("Calibration done. Turn the rover by hand.");
  return true;
}

void setup() {
  pinMode(PIN_LED, OUTPUT); digitalWrite(PIN_LED, HIGH);
  BT.begin(BT_BAUD);
  delay(300);
  BT.println("TEST 5 IMU READY");
  found = initMpu();
}

void loop() {
  unsigned long now = millis();

  if (!found) {
    if (now - lastBlink >= 62) { lastBlink = now; ledOn = !ledOn; digitalWrite(PIN_LED, ledOn ? LOW : HIGH); }
    if (now - lastRetry >= 3000) { lastRetry = now; found = initMpu(); }
    return;
  }

  if (now - lastRead >= 10) {
    lastRead = now;
    float raw = readGyroZRaw() / 131.0f - bias;
    gz = 0.7f * gz + 0.3f * raw;
  }

  bool turning = fabs(gz) > 20.0f;
  if (turning) {
    digitalWrite(PIN_LED, LOW);
  } else if (now - lastBlink >= 500) {
    lastBlink = now; ledOn = !ledOn; digitalWrite(PIN_LED, ledOn ? LOW : HIGH);
  }

  if (now - lastPrint >= 250) {
    lastPrint = now;
    char g[12], line[48];
    fmt1(g, gz);
    snprintf(line, sizeof(line), "GYRO Z  %s deg/s", g);
    BT.println(line);
    sendTel(gz);
  }
}
