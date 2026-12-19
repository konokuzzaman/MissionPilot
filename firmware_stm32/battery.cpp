#include "battery.h"
#include "config.h"

static float filteredVolts = 12.0f;
static int lastRaw = 0;

void batteryInit() {
  // Enable GPIOA and ADC1 clocks, set PA4 as analog input, calibrate ADC1
  RCC->APB2ENR |= RCC_APB2ENR_IOPAEN | RCC_APB2ENR_ADC1EN;
  GPIOA->CRL &= ~(0xFUL << (4 * 4)); // PA4 = Analog mode (0000)

  ADC1->CR2 = ADC_CR2_ADON;
  delay(1);
  ADC1->CR2 |= ADC_CR2_CAL;
  while (ADC1->CR2 & ADC_CR2_CAL);
}

void batteryUpdate() {
  ADC1->SQR3 = 4;               // Channel 4 = PA4
  ADC1->SMPR2 |= (0x7UL << 12); // Max sample time for accurate divider reading
  ADC1->CR2 |= ADC_CR2_ADON;    // Start conversion
  // Bounded wait: never hang here (a hang would trigger the watchdog reset loop)
  uint32_t guard = 0;
  while (!(ADC1->SR & ADC_SR_EOC)) {
    if (++guard > 20000UL) return;   // keep the last value
  }

  uint16_t raw = (uint16_t)ADC1->DR;
  lastRaw = raw;
  float vPin = (raw / 4095.0f) * 3.3f;
  float vPack = vPin * BAT_DIVIDER_RATIO;
  filteredVolts = 0.85f * filteredVolts + 0.15f * vPack;
}

float batteryGetVolts() { return filteredVolts; }
bool batteryIsLow()     { return filteredVolts < LOW_BATTERY_VOLTS; }
int batteryGetRawAdc() { return lastRaw; }
