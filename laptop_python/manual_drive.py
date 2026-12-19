import time
import cv2
import numpy as np
import settings
from serial_link import RoverLink

STATE_NAMES = {0: "NORMAL", 1: "SAFE_STOP", 2: "COMM_LOSS"}
HOLD_S = 0.35   # keep the last key active this long (covers the macOS key-repeat delay)


def main():
    link = RoverLink(settings.SERIAL_PORT, settings.BAUD_RATE)
    cmd = (0, 0)
    last_key_time = 0.0

    try:
        while True:
            t = link.get_telemetry()
            canvas = np.zeros((260, 540, 3), dtype=np.uint8)
            st_name = STATE_NAMES.get(t["state"], "UNKNOWN")

            cv2.putText(canvas, f"State: {t['state']} ({st_name})", (20, 40),
                        cv2.FONT_HERSHEY_SIMPLEX, 0.8, (0, 255, 255), 2)
            cv2.putText(canvas, f"US_L: {t['us_l']:.1f} cm   US_R: {t['us_r']:.1f} cm", (20, 85),
                        cv2.FONT_HERSHEY_SIMPLEX, 0.7, (255, 255, 255), 2)
            cv2.putText(canvas, f"Battery: {t['v_bat']:.2f} V   GyroZ: {t['gyro_z']:.1f} dps", (20, 125),
                        cv2.FONT_HERSHEY_SIMPLEX, 0.7, (255, 255, 255), 2)
            cv2.putText(canvas, f"Telemetry packets: {t['tel_packets']}   Cmd: {cmd}", (20, 165),
                        cv2.FONT_HERSHEY_SIMPLEX, 0.55, (200, 200, 200), 1)
            cv2.putText(canvas, "Hold W/A/S/D to drive | R: Unlock | SPACE: Stop | Q: Quit", (20, 215),
                        cv2.FONT_HERSHEY_SIMPLEX, 0.48, (180, 255, 180), 1)

            cv2.imshow("Mission Pilot Manual Control", canvas)
            key = cv2.waitKey(50) & 0xFF   # ~20 Hz heartbeat keeps the 300 ms link timeout alive
            ch = chr(key).lower() if key != 255 else ""

            recover = False
            if ch == "w":
                cmd = (settings.CRUISE_PWM, settings.CRUISE_PWM)
                last_key_time = time.time()
            elif ch == "s":
                cmd = (-settings.CRUISE_PWM, -settings.CRUISE_PWM)
                last_key_time = time.time()
            elif ch == "a":
                cmd = (-settings.SEARCH_TURN_PWM, settings.SEARCH_TURN_PWM)
                last_key_time = time.time()
            elif ch == "d":
                cmd = (settings.SEARCH_TURN_PWM, -settings.SEARCH_TURN_PWM)
                last_key_time = time.time()
            elif ch == " ":
                cmd = (0, 0)
                last_key_time = 0.0
            elif ch == "r":
                recover = True
            elif ch == "q":
                break

            if time.time() - last_key_time > HOLD_S:
                cmd = (0, 0)   # key released

            link.send_command(cmd[0], cmd[1], recover=recover)
    finally:
        cv2.destroyAllWindows()
        link.close()


if __name__ == "__main__":
    main()
