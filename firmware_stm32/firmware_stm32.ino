#include "config.h"
#include "motor.h"
#include "ultrasonic.h"
#include "battery.h"
#include "mpu6050.h"
#include "protocol.h"
#include "safety.h"
#include "avoid.h"

DriveCommand latestCmd = {0, 0, 0, false, false, 0};
uint32_t validPackets = 0;
uint32_t rejectedPackets = 0;

unsigned long tControlMs = 0;
unsigned long tGyroMs    = 0;
unsigned long tUltraMs   = 0;
unsigned long tTelemMs   = 0;
unsigned long tLedMs     = 0;
bool ledOn = false;

void setup() {
  motorInit();        // Motors guaranteed OFF first
  ultrasonicInit();
  batteryInit();
  mpuInit();          // non-blocking; keeps retrying in mpuUpdate() if not found
  protocolInit();     // USART2 on PA2/PA3 at 9600 baud for HC-05
  safetyInit();
  pinMode(PIN_STATUS_LED, OUTPUT);
  digitalWrite(PIN_STATUS_LED, HIGH);   // LED off
  protocolSendBanner();

  // Hardware Watchdog (~250 ms timeout on 40 kHz LSI clock: prescaler /64, reload 156)
  IWDG->KR = 0x5555;
  IWDG->PR = 4;
  IWDG->RLR = 156;
  IWDG->KR = 0xCCCC;
}

void loop() {
  IWDG->KR = 0xAAAA;  // Reload hardware watchdog
  unsigned long now = millis();

  protocolPoll(latestCmd, validPackets, rejectedPackets);

  // 50 Hz Gyro & Battery Update (every 20 ms)
  if (now - tGyroMs >= 20) {
    tGyroMs = now;
    mpuUpdate();
    batteryUpdate();
  }

  // 20 Hz Ultrasonic Update (every 50 ms, alternating L/R)
  if (now - tUltraMs >= 50) {
    tUltraMs = now;
    ultrasonicUpdate();
  }

  // 100 Hz Safety & Motor Execution Loop (every 10 ms)
  if (now - tControlMs >= 10) {
    tControlMs = now;
    bool linkUp = (latestCmd.receivedAtMs != 0) && (now - latestCmd.receivedAtMs < COMM_TIMEOUT_MS);
    int L = latestCmd.leftPwm;
    int R = latestCmd.rightPwm;
    if (linkUp && latestCmd.avoidMode) {
      // Obstacle avoid mode: the app only sends the speed, the STM32 decides where to go
      int speed = max(abs(L), abs(R));
      avoidStep(speed, ultrasonicGetLeftCm(), ultrasonicGetRightCm(),
                ultrasonicGetLeftStatus(), ultrasonicGetRightStatus(), L, R);
    } else {
      avoidReset();
    }

    // Net forward motion only. Spinning in place and reversing are allowed near walls.
    bool drivingForward = (L + R) > 0;
    RoverState st = safetyEvaluate(latestCmd, ultrasonicGetMinCm(), batteryIsLow(), drivingForward);

    if (st == STATE_NORMAL) {
      motorDriveAssisted(L, R, mpuGetGyroZ());
    } else {
      motorStopImmediate();
    }
  }

  // Status LED on PC13:
  //   slow blink (1 Hz)  = firmware running, no valid commands
  //   fast blink (5 Hz)  = receiving valid commands from the app
  //   no blinking        = firmware not running (check BOOT0 = 0, flash again)
  bool linkOk = (latestCmd.receivedAtMs != 0) && (now - latestCmd.receivedAtMs < COMM_TIMEOUT_MS);
  unsigned long ledPeriod = linkOk ? 100 : 500;
  if (now - tLedMs >= ledPeriod) {
    tLedMs = now;
    ledOn = !ledOn;
    digitalWrite(PIN_STATUS_LED, ledOn ? LOW : HIGH);
  }

  // 8 Hz Telemetry Loop (every 125 ms; keeps the 9600-baud HC-05 link under ~75% load)
  if (now - tTelemMs >= 125) {
    tTelemMs = now;
    protocolSendTelemetry(
      (uint8_t)safetyGetState(),
      ultrasonicGetLeftCm(),
      ultrasonicGetRightCm(),
      batteryGetVolts(),
      mpuGetGyroZ(),
      validPackets,
      rejectedPackets,
      mpuGetStatus(),
      mpuGetHeading(),
      ultrasonicGetLeftStatus(),
      ultrasonicGetRightStatus(),
      avoidGetState()
    );
    // Raw sensor values twice a second (every 4th telemetry)
    static uint8_t rawDiv = 0;
    if (++rawDiv >= 4) {
      rawDiv = 0;
      protocolSendRaw(ultrasonicGetLeftEchoUs(), ultrasonicGetRightEchoUs(), mpuGetRawZ(), batteryGetRawAdc(),
                      mpuGetI2cDiag(), ultrasonicGetLeftEchoLevel(), ultrasonicGetRightEchoLevel());
    }
  }
}
