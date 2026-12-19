#include "motor.h"
#include "config.h"
#include "battery.h"

// ---- Motor PWM: TIM1 CH1-CH4 on PA8, PA9, PA10, PA11, set up directly in the registers ----
// (Same setup as the bare-metal motor test that works on this board; no analogWrite.)
// Duty 0..255. 1 kHz PWM.
static void motorPwmInit() {
  RCC->APB2ENR |= RCC_APB2ENR_IOPAEN | RCC_APB2ENR_AFIOEN | RCC_APB2ENR_TIM1EN;
  TIM1->CR1 = 0;
  TIM1->PSC = (SystemCoreClock / 1000000UL) - 1;   // 1 MHz timer clock
  TIM1->ARR = 999;                                  // 1 kHz PWM
  TIM1->CCR1 = 0; TIM1->CCR2 = 0; TIM1->CCR3 = 0; TIM1->CCR4 = 0;
  TIM1->CCMR1 = (6U << 4) | (1U << 3) | (6U << 12) | (1U << 11);   // CH1, CH2: PWM mode 1 + preload
  TIM1->CCMR2 = (6U << 4) | (1U << 3) | (6U << 12) | (1U << 11);   // CH3, CH4: PWM mode 1 + preload
  TIM1->CCER  = (1U << 0) | (1U << 4) | (1U << 8) | (1U << 12);    // enable CH1..CH4 outputs
  TIM1->BDTR  = (1U << 15);                                        // MOE: main output enable
  TIM1->EGR   = 1;
  TIM1->CR1   = (1U << 7) | 1U;                                    // ARPE + counter on
  GPIOA->CRH  = (GPIOA->CRH & ~0xFFFFUL) | 0xBBBBUL;               // PA8-PA11: alternate function push-pull, 50 MHz
}

// ch: 1..4 = IN1..IN4, duty 0..255
static void motorPwmSet(int ch, int duty) {
  if (duty < 0) duty = 0;
  if (duty > 255) duty = 255;
  uint32_t ccr = (uint32_t)duty * 1000UL / 255UL;
  switch (ch) {
    case 1: TIM1->CCR1 = ccr; break;
    case 2: TIM1->CCR2 = ccr; break;
    case 3: TIM1->CCR3 = ccr; break;
    case 4: TIM1->CCR4 = ccr; break;
  }
}


static int curLeftPwm = 0;
static int curRightPwm = 0;

void motorInit() {
  motorPwmInit();
  motorStopImmediate();
}

static int applyDeadbandAndBatComp(int cmd) {
  if (cmd == 0) return 0;
  int sign = (cmd > 0) ? 1 : -1;
  int mag = abs(cmd);

  // Map 1..255 into MIN_EFFECTIVE_PWM..255
  int scaled = MIN_EFFECTIVE_PWM + ((mag * (MAX_PWM - MIN_EFFECTIVE_PWM)) / 255);

#if BATTERY_COMPENSATION
  // Battery voltage compensation so speed stays consistent as 3S Li-ion discharges
  float vBat = batteryGetVolts();
  if (vBat > 9.0f && vBat < 13.0f) {
    scaled = (int)(scaled * (NOMINAL_BAT_VOLTS / vBat));
  }
#endif

  if (scaled > MAX_PWM) scaled = MAX_PWM;
  return sign * scaled;
}

static int slewToward(int current, int target) {
  if (target > current + SLEW_STEP_PWM) return current + SLEW_STEP_PWM;
  if (target < current - SLEW_STEP_PWM) return current - SLEW_STEP_PWM;
  return target;
}

// One L298N channel with ENA/ENB jumpers ON: PWM on one IN pin, the other IN pin 0.
// chA = forward IN, chB = backward IN. Both 0 = motor off.
static void writeChannel(int chA, int chB, int pwm) {
  if (pwm > 0)      { motorPwmSet(chB, 0); motorPwmSet(chA, pwm); }
  else if (pwm < 0) { motorPwmSet(chA, 0); motorPwmSet(chB, -pwm); }
  else              { motorPwmSet(chA, 0); motorPwmSet(chB, 0); }
}

static void writeLeftMotor(int pwm)  { writeChannel(1, 2, pwm); }   // IN1 = PA8, IN2 = PA9
static void writeRightMotor(int pwm) { writeChannel(3, 4, pwm); }   // IN3 = PA10, IN4 = PA11

void motorDriveAssisted(int targetLeft, int targetRight, float gyroZ) {
  int compL = applyDeadbandAndBatComp(targetLeft);
  int compR = applyDeadbandAndBatComp(targetRight);

  // Heading hold: when the app asks to go (nearly) straight, the gyro keeps the rover on the
  // heading it had when straight driving started. Uses turning rate (P) + accumulated drift (I).
  static float headingDeg = 0.0f;
  static unsigned long lastMs = 0;
  unsigned long nowMs = millis();
  float dt = (lastMs == 0) ? 0.01f : (nowMs - lastMs) / 1000.0f;
  if (dt > 0.05f) dt = 0.05f;
  lastMs = nowMs;

  bool straight = GYRO_ASSIST && (targetLeft != 0) && (targetRight != 0) &&
                  ((targetLeft > 0) == (targetRight > 0)) &&
                  (abs(targetLeft - targetRight) <= STRAIGHT_BAND);
  // Self-check: if the correction makes the drift WORSE (heading keeps growing while the
  // correction is at full strength), the gyro sign is wrong for how the MPU6050 is mounted.
  // Flip it once. If it still runs away after flipping, switch the gyro help off.
  static int   learnedSign = GYRO_SIGN;
  static uint8_t flips = 0;              // 0 = sign as configured, 1 = flipped, 2 = gyro help off
  static unsigned long runawayMs = 0;

  if (straight && flips < 2) {
    float gz = learnedSign * gyroZ;         // + = turning left
    headingDeg += gz * dt;                  // + = drifted left
    int trim = (int)(GYRO_KP_STRAIGHT * gz + GYRO_KH_STRAIGHT * headingDeg);
    trim = constrain(trim, -GYRO_TRIM_MAX, GYRO_TRIM_MAX);

    bool saturated = abs(trim) >= GYRO_TRIM_MAX;
    if (saturated && fabsf(headingDeg) > 20.0f) {
      if (runawayMs == 0) runawayMs = nowMs;
      if (nowMs - runawayMs > 300) {        // full correction for 0.3 s and still drifting away
        learnedSign = -learnedSign;
        flips++;
        headingDeg = 0.0f;
        runawayMs = 0;
        trim = 0;
      }
    } else {
      runawayMs = 0;
    }

    // Drifting left -> speed up the left wheel, slow the right (works forward and backward)
    compL = constrain(compL + trim, -MAX_PWM, MAX_PWM);
    compR = constrain(compR - trim, -MAX_PWM, MAX_PWM);
  } else {
    headingDeg = 0.0f;                      // new heading next time we go straight
    runawayMs = 0;
  }

  curLeftPwm = slewToward(curLeftPwm, compL);
  curRightPwm = slewToward(curRightPwm, compR);

  writeLeftMotor(curLeftPwm);
  writeRightMotor(curRightPwm);
}

void motorStopImmediate() {
  curLeftPwm = 0;
  curRightPwm = 0;
  writeLeftMotor(0);
  writeRightMotor(0);
}
