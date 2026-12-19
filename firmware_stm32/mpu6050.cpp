#include "mpu6050.h"
#include "config.h"

// MPU6050 on software I2C: PB8 = SCL, PB9 = SDA.
// - Tries both addresses (0x68 with AD0 low, 0x69 with AD0 high).
// - Never blocks: calibration runs over the first 100 updates (2 s).
// - If the chip is missing or a wire comes loose, it retries every second,
//   so plugging the sensor in later also works.

#define CAL_SAMPLES       100
#define FAIL_LIMIT        10
#define RETRY_MS          1000

static uint8_t addr = 0x68;
// Pins can change: the search below also tries SCL/SDA swapped and the PB6/PB7 pins.
static uint32_t pinScl = PIN_IMU_SCL;
static uint32_t pinSda = PIN_IMU_SDA;
static uint8_t i2cDiag = 0;
static uint8_t whoAmI = 0;
static uint8_t status = IMU_NOT_FOUND;
static float   gyroZBias = 0.0f;
static float   gyroZRate = 0.0f;
static float   heading = 0.0f;
static int16_t lastRawZ = 0;
static long    calSum = 0;
static int     calCount = 0;
static uint8_t failCount = 0;
static unsigned long lastRetryMs = 0;
static unsigned long lastUpdateUs = 0;

static inline void sclHigh() { pinMode(pinScl, INPUT_PULLUP); delayMicroseconds(4); }
static inline void sclLow()  { pinMode(pinScl, OUTPUT); digitalWrite(pinScl, LOW); delayMicroseconds(4); }
static inline void sdaHigh() { pinMode(pinSda, INPUT_PULLUP); delayMicroseconds(4); }
static inline void sdaLow()  { pinMode(pinSda, OUTPUT); digitalWrite(pinSda, LOW); delayMicroseconds(4); }

static void i2cStart() { sdaHigh(); sclHigh(); sdaLow(); sclLow(); }
static void i2cStop()  { sdaLow(); sclHigh(); sdaHigh(); }

// Frees a bus that is stuck because a slave holds SDA low (9 clocks + stop).
static void i2cBusClear() {
  sdaHigh();
  for (int i = 0; i < 9; i++) { sclLow(); sclHigh(); }
  i2cStop();
}

static bool i2cWriteByte(uint8_t b) {
  for (uint8_t i = 0; i < 8; i++) {
    if (b & 0x80) sdaHigh(); else sdaLow();
    b <<= 1;
    sclHigh();
    sclLow();
  }
  sdaHigh();
  sclHigh();
  bool ack = (digitalRead(pinSda) == LOW);
  sclLow();
  return ack;
}

static uint8_t i2cReadByte(bool sendAck) {
  uint8_t b = 0;
  sdaHigh();
  for (uint8_t i = 0; i < 8; i++) {
    b <<= 1;
    sclHigh();
    if (digitalRead(pinSda) == HIGH) b |= 1;
    sclLow();
  }
  if (sendAck) sdaLow(); else sdaHigh();
  sclHigh();
  sclLow();
  sdaHigh();
  return b;
}

static bool writeReg(uint8_t a, uint8_t reg, uint8_t val) {
  i2cStart();
  bool ok = i2cWriteByte((a << 1) | 0) && i2cWriteByte(reg) && i2cWriteByte(val);
  i2cStop();
  return ok;
}

static bool readRegs(uint8_t a, uint8_t reg, uint8_t *buf, uint8_t n) {
  i2cStart();
  if (!i2cWriteByte((a << 1) | 0) || !i2cWriteByte(reg)) { i2cStop(); return false; }
  i2cStart();
  if (!i2cWriteByte((a << 1) | 1)) { i2cStop(); return false; }
  for (uint8_t i = 0; i < n; i++) buf[i] = i2cReadByte(i < n - 1);
  i2cStop();
  return true;
}

// Tries 0x68 and 0x69 on the current pins. true = found (and set up).
static bool probeAndSetup() {
  sclHigh();
  sdaHigh();
  i2cBusClear();
  const uint8_t addrs[2] = {0x68, 0x69};
  for (uint8_t k = 0; k < 2; k++) {
    uint8_t a = addrs[k];
    uint8_t w = 0;
    if (!readRegs(a, 0x75, &w, 1)) continue;      // WHO_AM_I
    addr = a;
    whoAmI = w;                                    // 0x68 = MPU6050; clones may give 0x70/0x72/0x98
    writeReg(a, 0x6B, 0x80);                       // reset
    delay(50);
    writeReg(a, 0x6B, 0x01);                       // wake, clock = gyro X PLL
    writeReg(a, 0x1A, 0x03);                       // low-pass filter ~44 Hz
    writeReg(a, 0x1B, 0x00);                       // gyro range +-250 deg/s (131 LSB per deg/s)
    calSum = 0;
    calCount = 0;
    failCount = 0;
    gyroZRate = 0.0f;
    status = IMU_CALIBRATING;
    return true;
  }
  return false;
}

// Looks for the gyro on the planned pins, then swapped, then on PB6/PB7.
// If nothing answers, checks the line levels to tell "no power" from "wrong pins".
static bool detectAndSetup() {
  const uint32_t cand[4][2] = {
    {PIN_IMU_SCL, PIN_IMU_SDA},   // planned: SCL PB8, SDA PB9
    {PIN_IMU_SDA, PIN_IMU_SCL},   // swapped wires
    {PB6, PB7},                   // Blue Pill default I2C pins
    {PB7, PB6}
  };
  for (uint8_t i = 0; i < 4; i++) {
    pinScl = cand[i][0];
    pinSda = cand[i][1];
    if (probeAndSetup()) { i2cDiag = I2C_FOUND_PLANNED + i; return true; }
    // release these pins before trying the next pair
    pinMode(pinScl, INPUT);
    pinMode(pinSda, INPUT);
  }
  // Not found anywhere. Look at the idle levels on the planned pins (with pull-ups on).
  pinScl = PIN_IMU_SCL;
  pinSda = PIN_IMU_SDA;
  pinMode(pinScl, INPUT_PULLUP);
  pinMode(pinSda, INPUT_PULLUP);
  delayMicroseconds(50);
  bool sclH = digitalRead(pinScl) == HIGH;
  bool sdaH = digitalRead(pinSda) == HIGH;
  if (sclH && sdaH)       i2cDiag = I2C_NO_ANSWER;      // lines fine, nobody answers
  else if (!sclH && !sdaH) i2cDiag = I2C_BOTH_LOW;      // typical: module has no power
  else if (!sclH)          i2cDiag = I2C_SCL_LOW;
  else                     i2cDiag = I2C_SDA_LOW;
  status = (status == IMU_LOST) ? IMU_LOST : IMU_NOT_FOUND;
  return false;
}

bool mpuInit() {
  sclHigh();
  sdaHigh();
  lastRetryMs = millis();
  lastUpdateUs = micros();
  status = IMU_NOT_FOUND;
  if (!detectAndSetup()) return false;
  return true;
}

void mpuUpdate() {
  unsigned long nowMs = millis();
  unsigned long nowUs = micros();
  float dt = (nowUs - lastUpdateUs) * 1e-6f;
  lastUpdateUs = nowUs;
  if (dt > 0.1f) dt = 0.1f;

  if (status == IMU_NOT_FOUND || status == IMU_LOST) {
    gyroZRate = 0.0f;
    if (nowMs - lastRetryMs >= RETRY_MS) {
      lastRetryMs = nowMs;
      detectAndSetup();
    }
    return;
  }

  uint8_t b[2];
  if (!readRegs(addr, 0x47, b, 2)) {               // GYRO_ZOUT_H, GYRO_ZOUT_L
    if (++failCount >= FAIL_LIMIT) { status = IMU_LOST; gyroZRate = 0.0f; lastRetryMs = nowMs; }
    return;
  }
  failCount = 0;
  int16_t raw = (int16_t)((b[0] << 8) | b[1]);
  lastRawZ = raw;

  if (status == IMU_CALIBRATING) {
    calSum += raw;
    if (++calCount >= CAL_SAMPLES) {
      gyroZBias = (calSum / (float)CAL_SAMPLES) / 131.0f;
      heading = 0.0f;
      status = IMU_OK;
    }
    return;
  }

  float dps = (raw / 131.0f) - gyroZBias;
  gyroZRate = 0.7f * gyroZRate + 0.3f * dps;
  if (fabsf(gyroZRate) > 0.5f) heading += GYRO_SIGN * gyroZRate * dt;   // ignore tiny drift
  while (heading > 180.0f)  heading -= 360.0f;
  while (heading < -180.0f) heading += 360.0f;
}

float   mpuGetGyroZ()   { return gyroZRate; }
float   mpuGetHeading() { return heading; }
uint8_t mpuGetStatus()  { return status; }
uint8_t mpuGetWhoAmI()  { return whoAmI; }
uint8_t mpuGetAddress() { return addr; }
int     mpuGetRawZ()    { return lastRawZ; }
uint8_t mpuGetI2cDiag() { return i2cDiag; }
