# Mission Pilot Rover Configuration

SERIAL_PORT = "COM5"   # Windows: outgoing HC-05 COM port (Device Manager) | macOS: "/dev/cu.HC-05" | Linux: "/dev/rfcomm0"
BAUD_RATE = 9600

CAMERA_STREAM_URL = "http://192.168.4.1:81/stream"   # ESP32-CAM access point (Wi-Fi: MissionPilot-CAM)

# ArUco Waypoint Sequence (DICT_4X4_50)
WAYPOINT_IDS = [0, 1, 2]
TARGET_MARKER_AREA = 6500.0      # Pixel area threshold indicating checkpoint arrival

# Encoder-Free Drive & Visual Approach Speed Tapering Parameters
CRUISE_PWM = 145
APPROACH_MIN_PWM = 90
SEARCH_TURN_PWM = 105
STEER_KP = 0.35
