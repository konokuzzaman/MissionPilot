/*
  Mission Pilot - TEST 7: ESP32-CAM camera + Wi-Fi access point

  Checks the camera module and the Wi-Fi hotspot, nothing else.
  Arduino IDE: Board "AI Thinker ESP32-CAM". Open Serial Monitor at 115200.

  Expected:
    1. Serial Monitor prints "Camera: OK" and the Wi-Fi name.
    2. The white flash LED blinks 2 times = camera OK.
       (blinks 10 times fast = camera FAILED: reseat the ribbon cable, use a good 5V supply)
    3. Phone: Wi-Fi -> connect to "MissionPilot-CAM" (password: missionpilot).
       If the phone says "No internet", choose "Stay connected".
    4. Phone browser: open http://192.168.4.1  -> a new photo every second.

  When this works, flash the real camera code (esp32_cam/esp32_cam.ino).
*/

#include "esp_camera.h"
#include <WiFi.h>
#include <WebServer.h>

const char* AP_SSID = "MissionPilot-CAM";
const char* AP_PASS = "missionpilot";

#define PWDN_GPIO_NUM 32
#define RESET_GPIO_NUM -1
#define XCLK_GPIO_NUM 0
#define SIOD_GPIO_NUM 26
#define SIOC_GPIO_NUM 27
#define Y9_GPIO_NUM 35
#define Y8_GPIO_NUM 34
#define Y7_GPIO_NUM 39
#define Y6_GPIO_NUM 36
#define Y5_GPIO_NUM 21
#define Y4_GPIO_NUM 19
#define Y3_GPIO_NUM 18
#define Y2_GPIO_NUM 5
#define VSYNC_GPIO_NUM 25
#define HREF_GPIO_NUM 23
#define PCLK_GPIO_NUM 22
#define FLASH_LED 4

WebServer server(80);
bool cameraOk = false;
uint32_t photos = 0;

void blinkFlash(int n, int ms) {
  for (int i = 0; i < n; i++) {
    digitalWrite(FLASH_LED, HIGH); delay(ms);
    digitalWrite(FLASH_LED, LOW);  delay(ms);
  }
}

void handleRoot() {
  String html =
    "<!doctype html><html><head><meta name='viewport' content='width=device-width,initial-scale=1'>"
    "<style>body{background:#0d1321;color:#e6edf3;font-family:sans-serif;text-align:center}"
    "img{width:100%;max-width:640px;border-radius:10px}</style></head><body>"
    "<h2>TEST 7: ESP32-CAM</h2><p>Camera: ";
  html += cameraOk ? "OK" : "FAILED";
  html += "</p><img id='p' src='/photo'><p id='n'></p>"
          "<script>let i=0;setInterval(()=>{document.getElementById('p').src='/photo?'+(i++);"
          "document.getElementById('n').innerText='Photos: '+i;},1000);</script></body></html>";
  server.send(200, "text/html", html);
}

void handlePhoto() {
  if (!cameraOk) { server.send(500, "text/plain", "camera failed"); return; }
  camera_fb_t *fb = esp_camera_fb_get();
  if (!fb) { server.send(500, "text/plain", "no frame"); return; }
  server.setContentLength(fb->len);
  server.send(200, "image/jpeg", "");
  server.client().write((const char *)fb->buf, fb->len);
  esp_camera_fb_return(fb);
  photos++;
}

void setup() {
  Serial.begin(115200);
  pinMode(FLASH_LED, OUTPUT);
  digitalWrite(FLASH_LED, LOW);
  delay(500);
  Serial.println("\n===== TEST 7: ESP32-CAM =====");

  camera_config_t c = {};
  c.ledc_channel = LEDC_CHANNEL_0; c.ledc_timer = LEDC_TIMER_0;
  c.pin_d0 = Y2_GPIO_NUM; c.pin_d1 = Y3_GPIO_NUM; c.pin_d2 = Y4_GPIO_NUM; c.pin_d3 = Y5_GPIO_NUM;
  c.pin_d4 = Y6_GPIO_NUM; c.pin_d5 = Y7_GPIO_NUM; c.pin_d6 = Y8_GPIO_NUM; c.pin_d7 = Y9_GPIO_NUM;
  c.pin_xclk = XCLK_GPIO_NUM; c.pin_pclk = PCLK_GPIO_NUM; c.pin_vsync = VSYNC_GPIO_NUM;
  c.pin_href = HREF_GPIO_NUM; c.pin_sscb_sda = SIOD_GPIO_NUM; c.pin_sscb_scl = SIOC_GPIO_NUM;
  c.pin_pwdn = PWDN_GPIO_NUM; c.pin_reset = RESET_GPIO_NUM;
  c.xclk_freq_hz = 20000000; c.pixel_format = PIXFORMAT_JPEG;
  c.frame_size = FRAMESIZE_QVGA; c.jpeg_quality = 12; c.fb_count = 1;
  c.fb_location = CAMERA_FB_IN_PSRAM; c.grab_mode = CAMERA_GRAB_LATEST;

  esp_err_t err = esp_camera_init(&c);
  cameraOk = (err == ESP_OK);
  if (cameraOk) {
    Serial.println("Camera: OK");
    blinkFlash(2, 150);
  } else {
    Serial.printf("Camera: FAILED (error 0x%x). Reseat the ribbon cable, check 5V power.\n", err);
    blinkFlash(10, 60);
  }
  Serial.printf("PSRAM: %s\n", psramFound() ? "found" : "NOT found (choose board AI Thinker ESP32-CAM)");

  WiFi.mode(WIFI_AP);
  WiFi.softAP(AP_SSID, AP_PASS);
  Serial.printf("Wi-Fi name: %s   password: %s\n", AP_SSID, AP_PASS);
  Serial.print("Open in phone browser: http://"); Serial.println(WiFi.softAPIP());

  server.on("/", handleRoot);
  server.on("/photo", handlePhoto);
  server.begin();
}

unsigned long lastLog = 0;
void loop() {
  server.handleClient();
  if (millis() - lastLog > 5000) {
    lastLog = millis();
    Serial.printf("Phones connected: %d   photos sent: %lu\n", WiFi.softAPgetStationNum(), (unsigned long)photos);
  }
}
