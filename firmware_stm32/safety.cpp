#include "safety.h"
#include "config.h"

static RoverState currentState = STATE_COMM_LOSS;

void safetyInit() {
  currentState = STATE_COMM_LOSS;
}

RoverState safetyEvaluate(DriveCommand &cmd, float minDistCm, bool lowBattery, bool drivingForward) {
  unsigned long now = millis();
#if !ENABLE_LOW_BATTERY_STOP
  lowBattery = false;
#endif
#if !ENABLE_OBSTACLE_STOP
  minDistCm = 1000.0f;
#endif
  bool linkTimedOut = (cmd.receivedAtMs == 0) || ((now - cmd.receivedAtMs) > COMM_TIMEOUT_MS);

  if (linkTimedOut) {
    currentState = STATE_COMM_LOSS;
    return currentState;
  }

  if (lowBattery) {
    currentState = STATE_SAFE_STOP;
    return currentState;
  }

  if (drivingForward && minDistCm < SAFE_STOP_DIST_CM) {
    currentState = STATE_SAFE_STOP;
    return currentState;
  }

  // Explicit recovery flag ('R' key or mission recovery packet) required to exit fault states
  if (currentState != STATE_NORMAL) {
    if (cmd.recoverRequest && !lowBattery && (!drivingForward || minDistCm >= SAFE_STOP_DIST_CM)) {
      currentState = STATE_NORMAL;
      cmd.recoverRequest = false;
    }
  }

  return currentState;
}

RoverState safetyGetState() {
  return currentState;
}
