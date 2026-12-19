#include "protocol.h"
#include "config.h"

// Dedicated USART2 instance on PA3 (RX) / PA2 (TX) for the HC-05.
// Works no matter what the "U(S)ART support" / "USB support" menu options are.
// STM32duino core 3.x renamed the UART class to Uart; 2.x calls it HardwareSerial.
#if defined(STM32_CORE_VERSION_MAJOR) && (STM32_CORE_VERSION_MAJOR >= 3)
  #define BT_UART_CLASS Uart
#else
  #define BT_UART_CLASS HardwareSerial
#endif
static BT_UART_CLASS SerialBT(PIN_BT_RX, PIN_BT_TX);

static char rxBuf[80];
static uint8_t rxPos = 0;
static uint32_t lastValidSeq = 0;

static uint8_t computeXorChecksum(const char *s, size_t len) {
  uint8_t cs = 0;
  for (size_t i = 0; i < len; i++) cs ^= (uint8_t)s[i];
  return cs;
}

void protocolInit() {
  SerialBT.begin(BT_BAUD);   // HC-05 baud rate, set in config.h
}

void protocolSendBanner() {
  // Plain text line at boot. The app shows it in its Bluetooth log; parsers ignore it.
  SerialBT.println("MISSIONPILOT STM32 READY v2");
}

static bool parseLine(const char *line, DriveCommand &cmd) {
  if (strncmp(line, "$CMD,", 5) != 0) return false;
  const char *star = strchr(line, '*');
  if (!star || strlen(star) < 3) return false;

  uint8_t expectedCs = computeXorChecksum(line + 1, (size_t)(star - (line + 1)));
  uint8_t providedCs = (uint8_t)strtol(star + 1, nullptr, 16);
  if (expectedCs != providedCs) return false;

  const char *p = line + 5;
  char *endptr = nullptr;

  uint32_t seq = strtoul(p, &endptr, 10);
  if (endptr == p || *endptr != ',') return false;
  p = endptr + 1;

  long l = strtol(p, &endptr, 10);
  if (endptr == p || *endptr != ',') return false;
  p = endptr + 1;

  long r = strtol(p, &endptr, 10);
  if (endptr == p || *endptr != ',') return false;
  p = endptr + 1;

  long rec = strtol(p, &endptr, 10);
  if (endptr == p || *endptr != '*') return false;

  if (seq <= lastValidSeq && seq != 1) return false;
  if (abs(l) > 255 || abs(r) > 255) return false;

  lastValidSeq = seq;
  cmd.seq = seq;
  cmd.leftPwm = (int)l;
  cmd.rightPwm = (int)r;
  cmd.recoverRequest = (rec & 1) != 0;   // bit 0: unlock
  cmd.avoidMode      = (rec & 2) != 0;   // bit 1: obstacle avoid mode
  cmd.receivedAtMs = millis();
  return true;
}

void protocolPoll(DriveCommand &latestCmd, uint32_t &validCount, uint32_t &rejectedCount) {
  while (SerialBT.available()) {
    char c = (char)SerialBT.read();
    if (c == '\n' || c == '\r') {
      if (rxPos > 0) {
        rxBuf[rxPos] = '\0';
        if (parseLine(rxBuf, latestCmd)) validCount++;
        else rejectedCount++;
        rxPos = 0;
      }
    } else if (rxPos < sizeof(rxBuf) - 1) {
      rxBuf[rxPos++] = c;
    } else {
      rxPos = 0;
      rejectedCount++;
    }
  }
}

static void sendInt(long val, uint8_t &cs) {
  char buf[16];
  ltoa(val, buf, 10);
  for (char *p = buf; *p; p++) {
    cs ^= (uint8_t)(*p);
    SerialBT.print(*p);
  }
}

static void sendChar(char c, uint8_t &cs) {
  cs ^= (uint8_t)c;
  SerialBT.print(c);
}

void protocolSendTelemetry(uint8_t state, float usL, float usR, float vBat, float gyroZ, uint32_t rxOk, uint32_t rxBad,
                           uint8_t imuStatus, float heading, uint8_t usLStatus, uint8_t usRStatus, uint8_t avoidState) {
  int uL10 = (int)(usL * 10.0f);
  int uR10 = (int)(usR * 10.0f);
  int v100 = (int)(vBat * 100.0f);
  int g10  = (int)(gyroZ * 10.0f);
  int gAbs = abs(g10);
  int vDec = abs(v100 % 100);

  uint8_t cs = 0;
  SerialBT.print('$');

  const char *hdr = "TEL,";
  for (const char *p = hdr; *p; p++) sendChar(*p, cs);

  sendInt(state, cs);          sendChar(',', cs);
  sendInt(uL10 / 10, cs);      sendChar('.', cs); sendInt(abs(uL10 % 10), cs); sendChar(',', cs);
  sendInt(uR10 / 10, cs);      sendChar('.', cs); sendInt(abs(uR10 % 10), cs); sendChar(',', cs);
  sendInt(v100 / 100, cs);     sendChar('.', cs);
  if (vDec < 10) sendChar('0', cs);
  sendInt(vDec, cs);           sendChar(',', cs);

  if (g10 < 0) sendChar('-', cs);
  sendInt(gAbs / 10, cs);      sendChar('.', cs); sendInt(gAbs % 10, cs);     sendChar(',', cs);
  sendInt((long)rxOk, cs);     sendChar(',', cs);
  sendInt((long)rxBad, cs);

  SerialBT.print('*');
  if (cs < 16) SerialBT.print('0');
  SerialBT.println(cs, HEX);

  // Second line with the extra sensor details. Older apps ignore it, so every app version works:
  //   $TE2,<imuStatus>,<heading deg>,<usL status>,<usR status>,<avoid state>*CS
  cs = 0;
  SerialBT.print('$');
  const char *hdr2 = "TE2,";
  for (const char *p = hdr2; *p; p++) sendChar(*p, cs);
  sendInt(imuStatus, cs);      sendChar(',', cs);
  sendInt((long)lroundf(heading), cs); sendChar(',', cs);
  sendInt(usLStatus, cs);      sendChar(',', cs);
  sendInt(usRStatus, cs);      sendChar(',', cs);
  sendInt(avoidState, cs);
  SerialBT.print('*');
  if (cs < 16) SerialBT.print('0');
  SerialBT.println(cs, HEX);
}

void protocolSendRaw(uint32_t echoLus, uint32_t echoRus, int gyroRaw, int batAdc,
                     int i2cDiag, int echoLevelL, int echoLevelR) {
  uint8_t cs = 0;
  SerialBT.print('$');
  const char *hdr = "RAW,";
  for (const char *p = hdr; *p; p++) sendChar(*p, cs);
  sendInt((long)echoLus, cs);  sendChar(',', cs);
  sendInt((long)echoRus, cs);  sendChar(',', cs);
  sendInt(gyroRaw, cs);        sendChar(',', cs);
  sendInt(batAdc, cs);         sendChar(',', cs);
  sendInt(i2cDiag, cs);        sendChar(',', cs);
  sendInt(echoLevelL, cs);     sendChar(',', cs);
  sendInt(echoLevelR, cs);
  SerialBT.print('*');
  if (cs < 16) SerialBT.print('0');
  SerialBT.println(cs, HEX);
}
