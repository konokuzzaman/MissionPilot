#ifndef SAFETY_H
#define SAFETY_H

#include <Arduino.h>
#include "protocol.h"

enum RoverState : uint8_t {
  STATE_NORMAL    = 0,
  STATE_SAFE_STOP = 1,
  STATE_COMM_LOSS = 2
};

void safetyInit();
RoverState safetyEvaluate(DriveCommand &cmd, float minDistCm, bool lowBattery, bool drivingForward);
RoverState safetyGetState();

#endif
