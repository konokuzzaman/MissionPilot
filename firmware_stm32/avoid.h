#ifndef AVOID_H
#define AVOID_H

#include <Arduino.h>

// Obstacle avoid mode: drive forward, and when something is in front,
// back up, turn toward the side with more space, then carry on.
enum AvoidState : uint8_t {
  AV_OFF = 0,        // mode not active
  AV_FORWARD = 1,    // driving forward
  AV_BACKUP = 2,     // reversing away from an obstacle
  AV_TURN_LEFT = 3,  // turning left to find a way
  AV_TURN_RIGHT = 4, // turning right to find a way
  AV_NO_SENSOR = 5   // both ultrasonic sensors broken: stays still
};

void    avoidReset();
// speed: 0..255 command speed. Fills left/right commands (-255..255).
void    avoidStep(int speed, float usL, float usR, uint8_t stL, uint8_t stR, int &left, int &right);
uint8_t avoidGetState();

#endif
