#ifndef BATTERY_H
#define BATTERY_H

#include <Arduino.h>

void batteryInit();
void batteryUpdate();
float batteryGetVolts();
bool batteryIsLow();
int batteryGetRawAdc();   // 0..4095 on PA4

#endif
