/*
  Mission Pilot - ESP32-CAM (AI-Thinker) in ACCESS POINT mode

  The camera creates its own Wi-Fi. No phone hotspot or router needed.
    Wi-Fi name : MissionPilot-CAM
    Password   : missionpilot
    Camera IP  : 192.168.4.1 (always the same)

  Pages (open in any phone browser while connected to MissionPilot-CAM):
    http://192.168.4.1/              live view page with a light button
    http://192.168.4.1:81/stream     MJPEG video stream (used by the app)
    http://192.168.4.1/capture       one JPEG photo
    http://192.168.4.1/flash?on=1    flash LED on   (on=0 -> off)
    http://192.168.4.1/status        JSON status

  Arduino IDE: Board "AI Thinker ESP32-CAM", Upload speed 115200.
  Power: 5V and GND only, from Buck converter 2. No data wires to the STM32.
*/

#include "esp_camera.h"
#include "img_converters.h"
#include <WiFi.h>
#include "esp_http_server.h"
#include <Preferences.h>

// ===== Access point settings (password must be at least 8 characters) =====
const char* AP_SSID = "MissionPilot-CAM";
const char* AP_PASS = "missionpilot";
const int   AP_CHANNEL = 6;
const int   AP_MAX_CLIENTS = 2;

// ===== AI-Thinker ESP32-CAM pins =====
#define PWDN_GPIO_NUM     32
#define RESET_GPIO_NUM    -1
#define XCLK_GPIO_NUM      0
#define SIOD_GPIO_NUM     26
#define SIOC_GPIO_NUM     27
#define Y9_GPIO_NUM       35
#define Y8_GPIO_NUM       34
#define Y7_GPIO_NUM       39
#define Y6_GPIO_NUM       36
#define Y5_GPIO_NUM       21
#define Y4_GPIO_NUM       19
#define Y3_GPIO_NUM       18
#define Y2_GPIO_NUM        5
#define VSYNC_GPIO_NUM    25
#define HREF_GPIO_NUM     23
#define PCLK_GPIO_NUM     22
#define FLASH_LED_PIN      4

#define PART_BOUNDARY "123456789000000000000987654321"
static const char* STREAM_CONTENT_TYPE = "multipart/x-mixed-replace;boundary=" PART_BOUNDARY;
static const char* STREAM_BOUNDARY     = "\r\n--" PART_BOUNDARY "\r\n";
static const char* STREAM_PART         = "Content-Type: image/jpeg\r\nContent-Length: %u\r\n\r\n";

httpd_handle_t web_httpd = NULL;
httpd_handle_t stream_httpd = NULL;
bool flashOn = false;
bool cameraOk = false;
static int  camErr = 0;          // last esp_camera_init error (0 = OK)
static int  camSensorPid = 0;    // 0x26 = OV2640, 0x36 = OV3660, 0x56 = OV5640
static bool camUsesPsram = false;
static bool camSoftJpeg = false;   // true = sensor sends raw RGB565, ESP32 converts to JPEG
static unsigned long lastCamTryMs = 0;
volatile uint32_t framesSent = 0;

static const char INDEX_HTML[] = R"rawliteral(
<!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Mission Pilot Camera</title>
<style>
body{margin:0;background:#0d1321;color:#e6edf3;font-family:sans-serif;text-align:center}
h1{font-size:20px;margin:14px 0 4px}p{color:#8b9bb4;font-size:13px;margin:4px}
img{width:100%;max-width:640px;border-radius:12px;margin-top:10px;background:#000}
button{margin:12px 6px;padding:12px 22px;border:0;border-radius:10px;font-size:15px;background:#1f6feb;color:#fff}
</style></head><body>
<h1>Mission Pilot Camera</h1><p>Live view from the rover</p>
<img src="" id="v">
<div><button onclick="fl(1)">Light ON</button><button onclick="fl(0)">Light OFF</button></div>
<div id="m"><button onclick="md(0)">Wide</button><button onclick="md(1)">Balanced</button><button onclick="md(2)">Fast</button></div>
<p id="s"></p>
<script>
document.getElementById('v').src='http://'+location.hostname+':81/stream';
function fl(o){fetch('/flash?on='+o);}
function md(m){fetch('/mode?m='+m);setTimeout(()=>{document.getElementById('v').src='http://'+location.hostname+':81/stream?'+Date.now();},2500);}
var was=null;
setInterval(()=>fetch('/status').then(r=>r.json()).then(j=>{
var c=j.camera?'Camera: OK (sensor '+j.sensor+(j.soft?', raw mode':'')+')':'Camera: NOT WORKING, error '+j.camErr+'. Check the ribbon cable latch and 5V power. Retrying every 5 s.';
document.getElementById('s').innerText=c+'\nMode: '+j.mode+'   PSRAM: '+(j.psram?'yes':'no')+'   Clients: '+j.clients+'   Speed: '+j.fps+' fps   Frames sent: '+j.frames+'   Light: '+(j.flash?'on':'off');
if(j.camera&&was===false){document.getElementById('v').src='http://'+location.hostname+':81/stream?'+Date.now();}
was=j.camera;}),2000);
</script></body></html>
)rawliteral";


// ---------- Raw (RGB565) sensors: shrink + JPEG on the ESP32 ----------
// Speed modes for raw sensors (GC2145). Chosen on the web page, saved across reboots.
//   0 WIDE     : 800x600 view -> 400x300 picture  (whole view, slowest)
//   1 BALANCED : 640x480 view -> 320x240 picture  (a little zoomed, faster)
//   2 FAST     : 800x600 view -> 200x150 picture  (whole view, small picture, fastest)
#define MODE_WIDE      0
#define MODE_BALANCED  1
#define MODE_FAST      2
static volatile int camMode = MODE_BALANCED;
static volatile int pendingMode = -1;
static Preferences prefs;
static int softQuality = 45;          // JPEG quality for raw sensors: lower = faster

static uint16_t *smallBuf = NULL;     // up to 400x300 RGB565 in PSRAM
static float fpsNow = 0.0f;
static unsigned long fpsT0 = 0;
static uint32_t fpsFrames = 0;

static void countFrame() {
  fpsFrames++;
  unsigned long now = millis();
  if (now - fpsT0 >= 2000) {
    fpsNow = fpsFrames * 1000.0f / (now - fpsT0);
    fpsFrames = 0;
    fpsT0 = now;
  }
}

static framesize_t modeFrameSize(int m) { return m == MODE_BALANCED ? FRAMESIZE_VGA : FRAMESIZE_SVGA; }
static int modeShrink(int m)            { return m == MODE_FAST ? 4 : 2; }
static const char *modeName(int m)      { return m == MODE_WIDE ? "wide" : (m == MODE_FAST ? "fast" : "balanced"); }

// Makes a JPEG from a raw frame, shrinking it by the mode's factor (every Nth pixel). Caller frees *out.
static bool softJpeg(camera_fb_t *fb, uint8_t **out, size_t *outLen) {
  int k = modeShrink(camMode);
  int w = fb->width / k, h = fb->height / k;
  if (!smallBuf) smallBuf = (uint16_t *)ps_malloc(400 * 300 * 2);
  if (!smallBuf || w > 400 || h > 300 || k < 2) return frame2jpg(fb, softQuality, out, outLen);
  const uint16_t *src = (const uint16_t *)fb->buf;
  for (int y = 0; y < h; y++) {
    const uint16_t *row = src + (size_t)(y * k) * fb->width;
    uint16_t *dst = smallBuf + (size_t)y * w;
    for (int x = 0; x < w; x++) dst[x] = row[x * k];
  }
  return fmt2jpg((uint8_t *)smallBuf, (size_t)w * h * 2, w, h, PIXFORMAT_RGB565, softQuality, out, outLen);
}

// ---------------- Port 80 handlers ----------------
static esp_err_t index_handler(httpd_req_t *req) {
  httpd_resp_set_type(req, "text/html");
  httpd_resp_set_hdr(req, "Cache-Control", "no-store");   // always load the newest page after a reflash
  return httpd_resp_send(req, INDEX_HTML, HTTPD_RESP_USE_STRLEN);
}

static esp_err_t status_handler(httpd_req_t *req) {
  char buf[256];
  snprintf(buf, sizeof(buf),
           "{\"camera\":%s,\"camErr\":\"0x%x\",\"sensor\":\"0x%02x\",\"soft\":%s,\"mode\":\"%s\",\"psram\":%s,\"flash\":%s,\"clients\":%d,\"frames\":%lu,\"fps\":%.1f,\"ip\":\"%s\"}",
           cameraOk ? "true" : "false", camErr, camSensorPid, camSoftJpeg ? "true" : "false", modeName(camMode), psramFound() ? "true" : "false",
           flashOn ? "true" : "false",
           WiFi.softAPgetStationNum(), (unsigned long)framesSent, fpsNow,
           WiFi.softAPIP().toString().c_str());
  httpd_resp_set_type(req, "application/json");
  httpd_resp_set_hdr(req, "Access-Control-Allow-Origin", "*");
  return httpd_resp_send(req, buf, HTTPD_RESP_USE_STRLEN);
}

static esp_err_t flash_handler(httpd_req_t *req) {
  char query[32];
  char val[4];
  if (httpd_req_get_url_query_str(req, query, sizeof(query)) == ESP_OK &&
      httpd_query_key_value(query, "on", val, sizeof(val)) == ESP_OK) {
    flashOn = (val[0] == '1');
    digitalWrite(FLASH_LED_PIN, flashOn ? HIGH : LOW);
  }
  httpd_resp_set_hdr(req, "Access-Control-Allow-Origin", "*");
  return httpd_resp_send(req, flashOn ? "on" : "off", HTTPD_RESP_USE_STRLEN);
}


static esp_err_t mode_handler(httpd_req_t *req) {
  char query[32];
  char val[8];
  if (httpd_req_get_url_query_str(req, query, sizeof(query)) == ESP_OK &&
      httpd_query_key_value(query, "m", val, sizeof(val)) == ESP_OK) {
    int m = atoi(val);
    if (m >= MODE_WIDE && m <= MODE_FAST) pendingMode = m;
  }
  httpd_resp_set_hdr(req, "Access-Control-Allow-Origin", "*");
  return httpd_resp_send(req, "ok", HTTPD_RESP_USE_STRLEN);
}

static esp_err_t capture_handler(httpd_req_t *req) {
  if (!cameraOk) { httpd_resp_send_500(req); return ESP_FAIL; }
  camera_fb_t *fb = esp_camera_fb_get();
  if (!fb) {
    httpd_resp_send_500(req);
    return ESP_FAIL;
  }
  httpd_resp_set_type(req, "image/jpeg");
  esp_err_t res;
  if (camSoftJpeg) {
    uint8_t *jpg = NULL; size_t jlen = 0;
    bool ok = softJpeg(fb, &jpg, &jlen);
    esp_camera_fb_return(fb);
    if (!ok) { httpd_resp_send_500(req); return ESP_FAIL; }
    res = httpd_resp_send(req, (const char *)jpg, jlen);
    free(jpg);
  } else {
    res = httpd_resp_send(req, (const char *)fb->buf, fb->len);
    esp_camera_fb_return(fb);
  }
  return res;
}

// ---------------- Port 81 stream ----------------
static esp_err_t stream_handler(httpd_req_t *req) {
  camera_fb_t *fb = NULL;
  esp_err_t res = ESP_OK;
  char part_buf[64];

  res = httpd_resp_set_type(req, STREAM_CONTENT_TYPE);
  if (res != ESP_OK) return res;
  httpd_resp_set_hdr(req, "Access-Control-Allow-Origin", "*");
  if (!cameraOk) return ESP_FAIL;

  while (true) {
    if (!cameraOk) { res = ESP_FAIL; break; }   // camera is restarting (mode change)
    fb = esp_camera_fb_get();
    if (!fb) {
      res = ESP_FAIL;
      break;
    }
    const uint8_t *jbuf = fb->buf;
    size_t jlen = fb->len;
    uint8_t *conv = NULL;
    if (camSoftJpeg) {
      if (!softJpeg(fb, &conv, &jlen)) { esp_camera_fb_return(fb); res = ESP_FAIL; break; }
      esp_camera_fb_return(fb);
      fb = NULL;
      jbuf = conv;
    }
    size_t hlen = snprintf(part_buf, sizeof(part_buf), STREAM_PART, jlen);
    res = httpd_resp_send_chunk(req, STREAM_BOUNDARY, strlen(STREAM_BOUNDARY));
    if (res == ESP_OK) res = httpd_resp_send_chunk(req, part_buf, hlen);
    if (res == ESP_OK) res = httpd_resp_send_chunk(req, (const char *)jbuf, jlen);
    if (fb) esp_camera_fb_return(fb);
    if (conv) free(conv);
    if (res != ESP_OK) break;
    framesSent++;
    countFrame();
  }
  return res;
}

void startServers() {
  httpd_config_t web = HTTPD_DEFAULT_CONFIG();
  web.server_port = 80;
  web.ctrl_port = 32768;
  httpd_uri_t index_uri   = { .uri = "/",        .method = HTTP_GET, .handler = index_handler,   .user_ctx = NULL };
  httpd_uri_t status_uri  = { .uri = "/status",  .method = HTTP_GET, .handler = status_handler,  .user_ctx = NULL };
  httpd_uri_t flash_uri   = { .uri = "/flash",   .method = HTTP_GET, .handler = flash_handler,   .user_ctx = NULL };
  httpd_uri_t capture_uri = { .uri = "/capture", .method = HTTP_GET, .handler = capture_handler, .user_ctx = NULL };
  httpd_uri_t mode_uri    = { .uri = "/mode",    .method = HTTP_GET, .handler = mode_handler,    .user_ctx = NULL };
  if (httpd_start(&web_httpd, &web) == ESP_OK) {
    httpd_register_uri_handler(web_httpd, &index_uri);
    httpd_register_uri_handler(web_httpd, &status_uri);
    httpd_register_uri_handler(web_httpd, &flash_uri);
    httpd_register_uri_handler(web_httpd, &capture_uri);
    httpd_register_uri_handler(web_httpd, &mode_uri);
  }

  httpd_config_t st = HTTPD_DEFAULT_CONFIG();
  st.server_port = 81;
  st.ctrl_port = 32769;   // must differ from the first server
  httpd_uri_t stream_uri = { .uri = "/stream", .method = HTTP_GET, .handler = stream_handler, .user_ctx = NULL };
  if (httpd_start(&stream_httpd, &st) == ESP_OK) {
    httpd_register_uri_handler(stream_httpd, &stream_uri);
  }
}


// Tries the safest settings that still work. Order:
//   1) PSRAM, 20 MHz clock, 2 frame buffers (best)
//   2) PSRAM, 10 MHz clock (some clone cameras need a slower clock)
//   3) no PSRAM, 10 MHz, 1 frame buffer (boards without PSRAM)
static bool tryCamera(bool usePsram, int xclkHz, bool rawMode = false, framesize_t fsz = FRAMESIZE_QVGA) {
  camera_config_t config = {};   // zero all fields (newer ESP32 cores add fields)
  config.ledc_channel = LEDC_CHANNEL_0;
  config.ledc_timer   = LEDC_TIMER_0;
  config.pin_d0       = Y2_GPIO_NUM;
  config.pin_d1       = Y3_GPIO_NUM;
  config.pin_d2       = Y4_GPIO_NUM;
  config.pin_d3       = Y5_GPIO_NUM;
  config.pin_d4       = Y6_GPIO_NUM;
  config.pin_d5       = Y7_GPIO_NUM;
  config.pin_d6       = Y8_GPIO_NUM;
  config.pin_d7       = Y9_GPIO_NUM;
  config.pin_xclk     = XCLK_GPIO_NUM;
  config.pin_pclk     = PCLK_GPIO_NUM;
  config.pin_vsync    = VSYNC_GPIO_NUM;
  config.pin_href     = HREF_GPIO_NUM;
  config.pin_sscb_sda = SIOD_GPIO_NUM;
  config.pin_sscb_scl = SIOC_GPIO_NUM;
  config.pin_pwdn     = PWDN_GPIO_NUM;
  config.pin_reset    = RESET_GPIO_NUM;
  config.xclk_freq_hz = xclkHz;
  config.pixel_format = rawMode ? PIXFORMAT_RGB565 : PIXFORMAT_JPEG;
  config.frame_size   = fsz;                 // QVGA 320x240 for JPEG sensors; SVGA for raw sensors (see initCamera)
  config.jpeg_quality = 14;
  config.fb_count     = usePsram ? 2 : 1;
  config.fb_location  = usePsram ? CAMERA_FB_IN_PSRAM : CAMERA_FB_IN_DRAM;
  config.grab_mode    = usePsram ? CAMERA_GRAB_LATEST : CAMERA_GRAB_WHEN_EMPTY;

  // Power-cycle the camera (PWDN high = off) so a half-started sensor resets cleanly
  pinMode(PWDN_GPIO_NUM, OUTPUT);
  digitalWrite(PWDN_GPIO_NUM, HIGH); delay(50);
  digitalWrite(PWDN_GPIO_NUM, LOW);  delay(50);

  esp_err_t err = esp_camera_init(&config);
  camErr = (int)err;
  if (err != ESP_OK) {
    Serial.printf("Camera init failed: 0x%x (psram=%d, xclk=%d MHz, raw=%d)\n", err, usePsram, xclkHz / 1000000, rawMode);
    esp_camera_deinit();
    return false;
  }
  // Grab one test frame to be sure the camera really sends images
  camera_fb_t *fb = esp_camera_fb_get();
  if (!fb) {
    Serial.println("Camera started but gave no frame");
    camErr = -1;
    esp_camera_deinit();
    return false;
  }
  esp_camera_fb_return(fb);
  sensor_t *s = esp_camera_sensor_get();
  camSensorPid = s ? s->id.PID : 0;
  camUsesPsram = usePsram;
  camSoftJpeg = rawMode;
  Serial.printf("Camera OK: sensor PID 0x%02x, psram=%d, xclk=%d MHz\n", camSensorPid, usePsram, xclkHz / 1000000);
  return true;
}

bool initCamera() {
  bool havePsram = psramFound();
  Serial.printf("PSRAM: %s\n", havePsram ? "found" : "NOT found");
  if (havePsram && tryCamera(true, 20000000)) return true;
  if (havePsram && tryCamera(true, 10000000)) return true;
  if (tryCamera(false, 10000000)) return true;
  // Sensors without a JPEG encoder (error 0x106 above): take raw RGB565 and convert on the ESP32
  // GC2145 and similar: at small sizes they CROP the middle of the view (looks zoomed in).
  // So take the full 800x600 view and shrink it to 400x300 on the ESP32 before JPEG.
  // Raw frames are big: a 10 MHz camera clock loses fewer frames than 20 MHz on the ESP32.
  if (havePsram && tryCamera(true, 10000000, true, modeFrameSize(camMode))) return true;
  if (havePsram && tryCamera(true, 20000000, true, modeFrameSize(camMode))) return true;
  if (havePsram && tryCamera(true, 10000000, true, FRAMESIZE_QVGA)) return true;
  return false;
}

void setup() {
  Serial.begin(115200);
  pinMode(FLASH_LED_PIN, OUTPUT);
  digitalWrite(FLASH_LED_PIN, LOW);

  prefs.begin("mpcam", false);
  camMode = prefs.getInt("mode", MODE_BALANCED);
  if (camMode < MODE_WIDE || camMode > MODE_FAST) camMode = MODE_BALANCED;

  cameraOk = initCamera();

  WiFi.mode(WIFI_AP);
  WiFi.softAP(AP_SSID, AP_PASS, AP_CHANNEL, 0, AP_MAX_CLIENTS);
  WiFi.setSleep(false);
  delay(200);

  Serial.println();
  Serial.println("===== Mission Pilot Camera =====");
  Serial.printf("Wi-Fi name : %s\n", AP_SSID);
  Serial.printf("Password   : %s\n", AP_PASS);
  Serial.print("Camera page: http://"); Serial.println(WiFi.softAPIP());
  Serial.print("Stream URL : http://"); Serial.print(WiFi.softAPIP()); Serial.println(":81/stream");
  Serial.println(cameraOk ? "Camera     : OK" : "Camera     : FAILED");

  startServers();

  // Short flash blink = ready
  digitalWrite(FLASH_LED_PIN, HIGH); delay(80); digitalWrite(FLASH_LED_PIN, LOW);
}

void loop() {
  // Speed mode changed on the web page
  if (pendingMode >= 0) {
    int m = pendingMode;
    pendingMode = -1;
    if (m != camMode) {
      camMode = m;
      prefs.putInt("mode", m);
      if (camSoftJpeg) {                 // only raw sensors need a restart (new capture size)
        cameraOk = false;                // stream loop sees this and stops
        delay(400);
        esp_camera_deinit();
        cameraOk = initCamera();
      }
    }
  }
  // Camera failed at boot (loose ribbon, weak power while Wi-Fi started): retry every 5 s
  if (!cameraOk && millis() - lastCamTryMs > 5000) {
    lastCamTryMs = millis();
    cameraOk = initCamera();
    if (cameraOk) { digitalWrite(FLASH_LED_PIN, HIGH); delay(80); digitalWrite(FLASH_LED_PIN, LOW); }
  }
  delay(200);
}
