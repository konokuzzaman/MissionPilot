/*
  Mission Pilot - TEST 2C: Speed ramp (STM32 Blue Pill)

  Checks that speed control works (PWM on the L298N IN pins, ENA/ENB jumpers ON).
  Both motors forward, 5 speed levels, 3 s each. Before each level the PC13 LED
  blinks N times = level number. Then 4 s stop, and it repeats.
    Level 1 = 20%   Level 2 = 35%   Level 3 = 50%   Level 4 = 65%   Level 5 = 80%
  The wheels must get clearly faster from level 1 to level 5.
  (At 20% the motors may only hum or turn slowly: that is normal for TT motors.)

  Wiring: IN1 PA8, IN2 PA9, IN3 PA10, IN4 PA11, ENA + ENB jumpers ON, common GND.
  Wheels in the air!
*/

#include <Arduino.h>

#define PIN_IN1  PA8
#define PIN_IN2  PA9
#define PIN_IN3  PA10
#define PIN_IN4  PA11
#define PIN_LED  PC13

const int LEVELS[5] = {51, 89, 128, 166, 204};   // 20, 35, 50, 65, 80 % of 255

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

void forward(int pwm) {
  motorPwmSet(2, 0); motorPwmSet(4, 0);
  motorPwmSet(1, pwm); motorPwmSet(3, pwm);
}

void blinkTimes(int n) {
  for (int i = 0; i < n; i++) {
    digitalWrite(PIN_LED, LOW);  delay(200);
    digitalWrite(PIN_LED, HIGH); delay(200);
  }
}

void setup() {
  motorPwmInit();
  pinMode(PIN_LED, OUTPUT); digitalWrite(PIN_LED, HIGH);
  forward(0);
  delay(3000);
}

void loop() {
  for (int i = 0; i < 5; i++) {
    forward(0);
    blinkTimes(i + 1);
    digitalWrite(PIN_LED, LOW);
    forward(LEVELS[i]);
    delay(3000);
  }
  forward(0);
  digitalWrite(PIN_LED, HIGH);
  delay(4000);
}
