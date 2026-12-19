import cv2
import numpy as np


class ArucoTracker:
    def __init__(self):
        self.dictionary = cv2.aruco.getPredefinedDictionary(cv2.aruco.DICT_4X4_50)
        self.params = cv2.aruco.DetectorParameters()
        self.detector = cv2.aruco.ArucoDetector(self.dictionary, self.params)

    def detect(self, frame):
        gray = cv2.cvtColor(frame, cv2.COLOR_BGR2GRAY)
        corners, ids, _ = self.detector.detectMarkers(gray)
        detections = {}
        if ids is not None:
            cv2.aruco.drawDetectedMarkers(frame, corners, ids)
            h, w = frame.shape[:2]
            cx_frame = w / 2.0
            for idx, marker_id in enumerate(ids.flatten()):
                pts = corners[idx][0]
                cx = float(np.mean(pts[:, 0]))
                area = float(cv2.contourArea(pts))
                error_x = (cx - cx_frame) / cx_frame  # Normalized -1.0 (left) to +1.0 (right)
                detections[int(marker_id)] = {
                    "id": int(marker_id),
                    "error_x": error_x,
                    "area": area,
                    "center": (int(cx), int(np.mean(pts[:, 1]))),
                }
        return detections, frame
