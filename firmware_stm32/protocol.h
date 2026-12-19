#ifndef PROTOCOL_H
#define PROTOCOL_H

#include <Arduino.h>

struct DriveCommand {
  uint32_t seq;
  int leftPwm;
  int rightPwm;
  bool recoverRequest;
  bool avoidMode;          // flag bit 1 from the app: obstacle avoid mode on
  unsigned long receivedAtMs;
};

void protocolInit();
void protocolPoll(DriveCommand &latestCmd, uint32_t &validCount, uint32_t &rejectedCount);
void protocolSendBanner();
void protocolSendTelemetry(uint8_t state, float usL, float usR, float vBat, float gyroZ, uint32_t rxOk, uint32_t rxBad,
                           uint8_t imuStatus, float heading, uint8_t usLStatus, uint8_t usRStatus, uint8_t avoidState);
// Raw sensor values: echo times (us), gyro Z (raw LSB), battery ADC (0..4095),
// gyro I2C diagnosis code, ECHO pin levels right now (1 = HIGH)
void protocolSendRaw(uint32_t echoLus, uint32_t echoRus, int gyroRaw, int batAdc,
                     int i2cDiag, int echoLevelL, int echoLevelR);

#endif
