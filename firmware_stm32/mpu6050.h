#ifndef MPU6050_H
#define MPU6050_H

#include <Arduino.h>

// Gyro status, sent to the app in telemetry
#define IMU_NOT_FOUND    0   // no answer on PB8/PB9 (check wiring / power)
#define IMU_CALIBRATING  1   // found, measuring the still offset (keep the rover still ~2 s)
#define IMU_OK           2   // working
#define IMU_LOST         3   // was working, stopped answering (loose wire)

bool    mpuInit();           // non-blocking: only checks that the chip answers
void    mpuUpdate();         // call at 50 Hz
float   mpuGetGyroZ();       // deg/s, + = turning left (with GYRO_SIGN 1)
float   mpuGetHeading();     // deg, -180..180, 0 = direction at power-on
uint8_t mpuGetStatus();
uint8_t mpuGetWhoAmI();
uint8_t mpuGetAddress();
int     mpuGetRawZ();
// Where the gyro was found, or why not (sent to the app)
#define I2C_UNKNOWN        0
#define I2C_FOUND_PLANNED  1   // SCL PB8, SDA PB9 (as planned)
#define I2C_FOUND_SWAPPED  2   // SCL/SDA wires are swapped (works anyway)
#define I2C_FOUND_PB6_PB7  3   // on PB6 (SCL) / PB7 (SDA)
#define I2C_FOUND_PB7_PB6  4   // on PB7 (SCL) / PB6 (SDA)
#define I2C_NO_ANSWER     10   // lines look fine but nothing answers: wrong pins / bad module
#define I2C_BOTH_LOW      11   // both lines LOW: module has no power (VCC/GND) or lines shorted
#define I2C_SCL_LOW       12   // SCL line LOW: short to GND / wiring
#define I2C_SDA_LOW       13   // SDA line LOW: short to GND / wiring
uint8_t mpuGetI2cDiag();        // last raw gyro Z reading (131 LSB = 1 deg/s)

#endif
