import csv
import time
import cv2
import numpy as np
import settings
from serial_link import RoverLink
from camera_receiver import CameraStream
from aruco_detector import ArucoTracker

LOOP_DT = 0.05          # 20 Hz command rate (firmware times out after 300 ms)
BACKOFF_PWM = 100       # reverse speed after a SAFE_STOP
BACKOFF_TIME = 0.6      # seconds of reversing
CENTERED_ERR = 0.35     # |error_x| below this = marker is in front of us


def compute_tapered_pwm(area: float) -> int:
    # Slow down smoothly as the marker grows larger (gets closer)
    ratio = min(1.0, area / settings.TARGET_MARKER_AREA)
    pwm = settings.CRUISE_PWM - ratio * (settings.CRUISE_PWM - settings.APPROACH_MIN_PWM)
    return int(max(settings.APPROACH_MIN_PWM, min(settings.CRUISE_PWM, pwm)))


def back_off(link):
    # Reversing is not "forward", so the firmware accepts the recover flag here
    end = time.time() + BACKOFF_TIME
    while time.time() < end:
        link.send_command(-BACKOFF_PWM, -BACKOFF_PWM, recover=True)
        time.sleep(LOOP_DT)
    link.send_command(0, 0, recover=False)
    time.sleep(0.3)


def main():
    link = RoverLink(settings.SERIAL_PORT, settings.BAUD_RATE)
    cam = CameraStream(settings.CAMERA_STREAM_URL)
    tracker = ArucoTracker()

    wp_index = 0
    log_file = open("mission_telemetry_log.csv", "w", newline="")
    writer = csv.writer(log_file)
    writer.writerow(["timestamp", "wp_idx", "state", "us_l", "us_r", "v_bat", "gyro_z",
                     "left_pwm", "right_pwm", "marker_area"])

    try:
        # Unlock: COMM_LOSS -> NORMAL
        for _ in range(5):
            link.send_command(0, 0, recover=True)
            time.sleep(LOOP_DT)

        while wp_index < len(settings.WAYPOINT_IDS):
            t0 = time.time()
            target_id = settings.WAYPOINT_IDS[wp_index]
            tel = link.get_telemetry()
            frame = cam.read()

            left_pwm, right_pwm, area = 0, 0, 0.0
            recover = tel["state"] != 0
            det = None

            if frame is None:
                # No fresh video -> do not drive blind
                view = np.zeros((240, 320, 3), dtype=np.uint8)
                cv2.putText(view, "NO CAMERA - stopped", (20, 120),
                            cv2.FONT_HERSHEY_SIMPLEX, 0.7, (0, 0, 255), 2)
            else:
                detections, view = tracker.detect(frame)
                det = detections.get(target_id)

                if tel["state"] == 1 and 0 < tel["v_bat"] < 10.3:
                    print(f"Low battery ({tel['v_bat']:.2f} V). Charge the pack. Mission stopped.")
                    break

                if tel["state"] == 1:
                    # Ultrasonic stop. If the target is right in front, count it as reached.
                    if det is not None and abs(det["error_x"]) < CENTERED_ERR:
                        print(f"Reached Waypoint ID {target_id} (stopped by ultrasonic)")
                        wp_index += 1
                    back_off(link)
                    continue

                if det is not None:
                    area = det["area"]
                    if area >= settings.TARGET_MARKER_AREA:
                        print(f"Reached Waypoint ID {target_id}!")
                        wp_index += 1
                        link.send_command(0, 0)
                        time.sleep(0.6)
                        continue
                    base_pwm = compute_tapered_pwm(area)
                    steer = int(det["error_x"] * base_pwm * settings.STEER_KP)
                    left_pwm = base_pwm + steer
                    right_pwm = base_pwm - steer
                else:
                    # Spin slowly until the target marker is visible
                    left_pwm = settings.SEARCH_TURN_PWM
                    right_pwm = -settings.SEARCH_TURN_PWM

                cv2.putText(view, f"WP {target_id} ({wp_index + 1}/{len(settings.WAYPOINT_IDS)})  area {area:.0f}",
                            (8, 20), cv2.FONT_HERSHEY_SIMPLEX, 0.5, (0, 255, 0), 1)

            cv2.putText(view, f"state {tel['state']}  US {min(tel['us_l'], tel['us_r']):.0f} cm",
                        (8, 230), cv2.FONT_HERSHEY_SIMPLEX, 0.5, (0, 255, 255), 1)
            cv2.imshow("Mission Pilot Autonomy", view)

            link.send_command(left_pwm, right_pwm, recover=recover)
            writer.writerow([round(time.time(), 3), wp_index, tel["state"], tel["us_l"], tel["us_r"],
                             tel["v_bat"], tel["gyro_z"], left_pwm, right_pwm, round(area, 1)])

            if (cv2.waitKey(1) & 0xFF) == ord("q"):
                break
            time.sleep(max(0.0, LOOP_DT - (time.time() - t0)))

        if wp_index >= len(settings.WAYPOINT_IDS):
            print("Mission complete!")
    finally:
        link.send_command(0, 0, False)
        cv2.destroyAllWindows()
        cam.close()
        link.close()
        log_file.close()


if __name__ == "__main__":
    main()
