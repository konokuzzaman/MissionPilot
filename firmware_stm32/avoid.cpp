#include "avoid.h"
#include "config.h"
#include "ultrasonic.h"

static AvoidState state = AV_OFF;
static unsigned long stateStartMs = 0;
static bool lastTurnLeft = false;    // used to alternate when both sides look the same

static void enter(AvoidState s) {
  state = s;
  stateStartMs = millis();
}

void avoidReset() { state = AV_OFF; }
uint8_t avoidGetState() { return (uint8_t)state; }

void avoidStep(int speed, float usL, float usR, uint8_t stL, uint8_t stR, int &left, int &right) {
  if (speed <= 0) speed = AVOID_DEFAULT_SPEED;
  if (speed > 255) speed = 255;
  unsigned long now = millis();
  unsigned long inState = now - stateStartMs;

  // A sensor with its ECHO stuck HIGH gives no real distance: rely on the other one.
  bool okL = (stL != US_STUCK);
  bool okR = (stR != US_STUCK);
  if (!okL && !okR) { enter(AV_NO_SENSOR); left = right = 0; return; }
  if (!okL) usL = usR;
  if (!okR) usR = usL;
  float front = (usL < usR) ? usL : usR;

  if (state == AV_OFF || state == AV_NO_SENSOR) enter(AV_FORWARD);

  switch (state) {
    case AV_FORWARD:
      if (front < AVOID_DIST_CM) { enter(AV_BACKUP); left = right = 0; return; }
      left = right = speed;                    // straight: the gyro keeps it on course
      return;

    case AV_BACKUP:
      if (inState >= AVOID_BACK_MS) {
        bool goLeft;
        if (usL > usR + 5.0f)      goLeft = true;    // more space on the left
        else if (usR > usL + 5.0f) goLeft = false;   // more space on the right
        else                       goLeft = !lastTurnLeft;
        lastTurnLeft = goLeft;
        enter(goLeft ? AV_TURN_LEFT : AV_TURN_RIGHT);
        left = right = 0;
        return;
      }
      left = right = -speed;
      return;

    case AV_TURN_LEFT:
    case AV_TURN_RIGHT: {
      if (inState >= AVOID_TURN_MIN_MS && front >= AVOID_CLEAR_CM) { enter(AV_FORWARD); left = right = 0; return; }
      if (inState >= AVOID_TURN_MAX_MS) {
        lastTurnLeft = (state == AV_TURN_LEFT);    // remember this side, so next time tries the other
        enter(AV_BACKUP);
        left = right = 0;
        return;
      }
      int t = speed;                               // spin in place
      if (state == AV_TURN_LEFT) { left = -t; right = t; }
      else                       { left = t;  right = -t; }
      return;
    }

    default:
      left = right = 0;
      return;
  }
}
