/*
  Mission Pilot - TEST 3: Bluetooth + motors (STM32 Blue Pill)

  Use this to check the HC-05 link and the motors ONLY.
  No sensors, no safety lock, no unlock needed. Wheels in the air!

  Wiring (same as the main firmware):
    HC-05 TXD -> PA3   HC-05 RXD -> PA2   HC-05 VCC -> 5V   GND -> GND
    L298N ENA + ENB jumpers ON.  IN1 -> PA8   IN2 -> PA9   IN3 -> PA10   IN4 -> PA11

  Commands accepted (9600 baud):
    1. Single letters from any Bluetooth terminal app:
         F = forward, B = back, L = left, R = right, S = stop
    2. The normal app packets:  $CMD,<seq>,<left>,<right>,<recover>*<cs>
       (checksum and sequence are ignored here)
  Motors stop 500 ms after the last command.

  Auto baud rate: the HC-05 may be set to 9600, 38400, 57600, 115200 or 19200.
  This firmware tries each one for 3 seconds until a valid command arrives,
  then locks to it and reports "LOCKED BAUD <n>" (shown in the app's Bluetooth log).

  Onboard LED (PC13):
    slow blink (1 Hz)        = running, NO bytes arriving at PA3
    medium blink (4 Hz)      = bytes arriving but not understood (wrong baud, still scanning)
    very fast flicker (10 Hz)= valid commands received, baud locked. Wheels should move.
    no blinking              = firmware not running (BOOT0 = 0? flashed?)
*/

#include <Arduino.h>

#define PIN_IN1    PA8    // TIM1_CH1
#define PIN_IN2    PA9    // TIM1_CH2
#define PIN_IN3    PA10   // TIM1_CH3
#define PIN_IN4    PA11   // TIM1_CH4
#define PIN_LED    PC13

// L298N powered from a ~7.5 V buck: 230 / 255.  Straight from the 12.6 V battery: 150 / 200.
#define TEST_PWM     150
#define MAX_TEST_PWM 200
#define TIMEOUT_MS   500

// STM32duino core 3.x renamed the UART class to Uart; 2.x calls it HardwareSerial.
#if defined(STM32_CORE_VERSION_MAJOR) && (STM32_CORE_VERSION_MAJOR >= 3)
  #define BT_UART_CLASS Uart
#else
  #define BT_UART_CLASS HardwareSerial
#endif
BT_UART_CLASS BT(PA3, PA2);   // RX, TX  (USART2)

char lineBuf[64];
uint8_t linePos = 0;
int cmdLeft = 0, cmdRight = 0;
unsigned long lastCmdMs = 0;
unsigned long lastTelMs = 0;
unsigned long lastBlinkMs = 0;
unsigned long lastByteMs = 0;
uint32_t okCount = 0, badCount = 0;
bool ledOn = false;

const uint32_t BAUDS[] = {9600, 38400, 115200, 57600, 19200};
const uint8_t NUM_BAUDS = sizeof(BAUDS) / sizeof(BAUDS[0]);
uint8_t baudIndex = 0;
bool baudLocked = false;
unsigned long baudStartMs = 0;
unsigned long lastValidMs = 0;

void startBaud(uint8_t i) {
  baudIndex = i;
  BT.end();
  BT.begin(BAUDS[i]);
  baudStartMs = millis();
  linePos = 0;
  BT.print("BT TEST trying baud ");
  BT.println((int)BAUDS[i]);
}

void markValid() {
  lastValidMs = millis();
  if (!baudLocked) {
    baudLocked = true;
    BT.print("LOCKED BAUD ");
    BT.println((int)BAUDS[baudIndex]);
  }
}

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

// ENA/ENB jumpers ON: PWM on one IN pin, the other IN pin 0
void writeMotor(int pwm, int chA, int chB) {
  pwm = constrain(pwm, -MAX_TEST_PWM, MAX_TEST_PWM);
  if (pwm > 0)      { motorPwmSet(chB, 0); motorPwmSet(chA, pwm); }
  else if (pwm < 0) { motorPwmSet(chA, 0); motorPwmSet(chB, -pwm); }
  else              { motorPwmSet(chA, 0); motorPwmSet(chB, 0); }
}

void drive(int l, int r) {
  writeMotor(l, 1, 2);   // IN1 PA8, IN2 PA9
  writeMotor(r, 3, 4);   // IN3 PA10, IN4 PA11
}

void setCmd(int l, int r) {
  cmdLeft = l;
  cmdRight = r;
  lastCmdMs = millis();
  okCount++;
  markValid();
}

// Parses "$CMD,seq,left,right,rec*cs" without checking the checksum
bool parseCmdLine(const char *s) {
  if (strncmp(s, "$CMD,", 5) != 0) return false;
  const char *p = strchr(s + 5, ',');           // skip seq
  if (!p) return false;
  char *end;
  long l = strtol(p + 1, &end, 10);
  if (*end != ',') return false;
  long r = strtol(end + 1, &end, 10);
  setCmd((int)l, (int)r);
  return true;
}

void handleLetter(char c) {
  switch (c) {
    case 'F': case 'f': setCmd( TEST_PWM,  TEST_PWM); BT.println("OK FORWARD"); break;
    case 'B': case 'b': setCmd(-TEST_PWM, -TEST_PWM); BT.println("OK BACK");    break;
    case 'L': case 'l': setCmd(-TEST_PWM,  TEST_PWM); BT.println("OK LEFT");    break;
    case 'R': case 'r': setCmd( TEST_PWM, -TEST_PWM); BT.println("OK RIGHT");   break;
    case 'S': case 's': setCmd(0, 0);                 BT.println("OK STOP");    break;
    default: break;
  }
}

void sendTelemetry() {
  // Valid $TEL line so the app shows data. State 0 = NORMAL, sensors read 0.
  char body[64];
  snprintf(body, sizeof(body), "TEL,0,0.0,0.0,0.00,0.0,%lu,%lu",
           (unsigned long)okCount, (unsigned long)badCount);
  uint8_t cs = 0;
  for (char *p = body; *p; p++) cs ^= (uint8_t)*p;
  BT.print('$');
  BT.print(body);
  BT.print('*');
  if (cs < 16) BT.print('0');
  BT.println(cs, HEX);
}

void setup() {
  motorPwmInit();
  pinMode(PIN_LED, OUTPUT);
  drive(0, 0);
  BT.begin(BAUDS[0]);
  delay(200);
  BT.println("BT TEST READY - send F B L R S");
  baudStartMs = millis();
}

void loop() {
  unsigned long now = millis();

  while (BT.available()) {
    char c = (char)BT.read();
    lastByteMs = now;
    if (c == '\n' || c == '\r') {
      if (linePos > 0) {
        lineBuf[linePos] = '\0';
        if (lineBuf[0] == '$') {
          if (!parseCmdLine(lineBuf)) badCount++;
        } else if (linePos == 1) {
          handleLetter(lineBuf[0]);
        } else {
          badCount++;
        }
        linePos = 0;
      }
    } else if (linePos == 0 && c != '$') {
      handleLetter(c);   // single letter without Enter
    } else if (linePos < sizeof(lineBuf) - 1) {
      lineBuf[linePos++] = c;
    } else {
      linePos = 0;
      badCount++;
    }
  }

  // Not locked yet and nothing valid for 3 s -> try the next baud rate
  if (!baudLocked && now - baudStartMs > 3000) {
    startBaud((baudIndex + 1) % NUM_BAUDS);
  }

  // Stop if commands stop arriving
  if (now - lastCmdMs > TIMEOUT_MS) {
    cmdLeft = 0;
    cmdRight = 0;
  }
  drive(cmdLeft, cmdRight);

  // LED: 10 Hz = valid commands, 4 Hz = bytes but garbage, 1 Hz = nothing arriving
  unsigned long period;
  if (now - lastValidMs < 300 && lastValidMs != 0) period = 50;
  else if (now - lastByteMs < 300 && lastByteMs != 0) period = 125;
  else period = 500;
  if (now - lastBlinkMs >= period) {
    lastBlinkMs = now;
    ledOn = !ledOn;
    digitalWrite(PIN_LED, ledOn ? LOW : HIGH);
  }

  if (now - lastTelMs >= 200) {
    lastTelMs = now;
    sendTelemetry();
  }
}
