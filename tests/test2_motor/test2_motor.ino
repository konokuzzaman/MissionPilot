/*
  Mission Pilot - TEST 2: Motors (STM32 Blue Pill)

  No Bluetooth, no sensors. Only checks the L298N and the motors.
    0-10 s  : waits                         (PC13 LED blinks)
   10-15 s  : both motors FORWARD           (LED on)
   15-17 s  : stop
   17-22 s  : both motors BACKWARD          (LED on)
   after    : motors off                    (LED off)
  Press RESET to run it again.

  Wiring (L298N):
    ENA jumper ON, ENB jumper ON, 5V-EN jumper ON, 5V screw terminal not connected
    IN1 -> PA8   IN2 -> PA9   IN3 -> PA10   IN4 -> PA11
    12V -> battery + (after switch and fuse)   GND -> battery - AND STM32 GND (common ground)
    OUT1/OUT2 -> left motor, OUT3/OUT4 -> right motor
  Put the rover on a box so the wheels are in the air!
*/

#include <Arduino.h>

#define PIN_IN1  PA8    // TIM1_CH1
#define PIN_IN2  PA9    // TIM1_CH2
#define PIN_IN3  PA10   // TIM1_CH3
#define PIN_IN4  PA11   // TIM1_CH4
#define PIN_LED  PC13   // onboard LED, LOW = ON

#define TEST_PWM 150    // 0-255. 150 = about 6 V average from a 12.6 V L298N supply (safe for TT motors)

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

void motors(int pwm) {   // + forward, - backward, 0 off
  if (pwm > 0)      { motorPwmSet(2, 0); motorPwmSet(4, 0); motorPwmSet(1, pwm); motorPwmSet(3, pwm); }
  else if (pwm < 0) { motorPwmSet(1, 0); motorPwmSet(3, 0); motorPwmSet(2, -pwm); motorPwmSet(4, -pwm); }
  else              { motorPwmSet(1, 0); motorPwmSet(2, 0); motorPwmSet(3, 0); motorPwmSet(4, 0); }
}

void setup() {
  motorPwmInit();
  pinMode(PIN_LED, OUTPUT);
  motors(0);

  for (int i = 0; i < 20; i++) {            // 10 s wait, LED blinking
    digitalWrite(PIN_LED, (i % 2 == 0) ? LOW : HIGH);
    delay(500);
  }
  digitalWrite(PIN_LED, LOW);
  motors(TEST_PWM);  delay(5000);            // forward
  motors(0);         delay(2000);            // stop
  motors(-TEST_PWM); delay(5000);            // backward
  motors(0);
  digitalWrite(PIN_LED, HIGH);
}

void loop() {
  // Nothing. Press RESET to run the test again.
}
