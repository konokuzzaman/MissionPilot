import threading
import time
import cv2


class CameraStream:
    def __init__(self, url: str):
        self.url = url
        self.cap = cv2.VideoCapture(url)
        self.frame = None
        self.frame_time = 0.0
        self.lock = threading.Lock()
        self.running = True
        self.thread = threading.Thread(target=self._update, daemon=True)
        self.thread.start()

    def _update(self):
        while self.running:
            if not self.cap.isOpened():
                self.cap.open(self.url)
                time.sleep(0.5)
                continue
            ok, frm = self.cap.read()
            if ok and frm is not None:
                with self.lock:
                    self.frame = frm
                    self.frame_time = time.time()
            else:
                time.sleep(0.02)

    def read(self, max_age: float = 0.5):
        # Returns None if no frame or the newest frame is too old (Wi-Fi stall)
        with self.lock:
            if self.frame is None or time.time() - self.frame_time > max_age:
                return None
            return self.frame.copy()

    def close(self):
        self.running = False
        try:
            self.cap.release()
        except Exception:
            pass
