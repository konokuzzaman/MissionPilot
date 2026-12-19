#ifndef MOTOR_H
#define MOTOR_H

#include <Arduino.h>

void motorInit();
void motorDriveAssisted(int targetLeft, int targetRight, float gyroZ);
void motorStopImmediate();

#endif
