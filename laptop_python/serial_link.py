import threading
import time
import serial


def compute_xor_checksum(payload: str) -> int:
    cs = 0
    for ch in payload.encode("ascii"):
        cs ^= ch
    return cs


class RoverLink:
    def __init__(self, port: str, baud: int = 9600):
        self.port = port
        self.baud = baud
        self.ser = serial.Serial(port, baud, timeout=0.1, write_timeout=0.5)
        time.sleep(1.5)  # Allow macOS Bluetooth RFCOMM channel to stabilize
        self.seq = 1
        self.lock = threading.Lock()
        self.running = True

        self.telemetry = {
            "state": 2,
            "us_l": 0.0,
            "us_r": 0.0,
            "v_bat": 0.0,
            "gyro_z": 0.0,
            "rx_ok": 0,
            "rx_bad": 0,
            "tel_packets": 0,
        }

        self.rx_thread = threading.Thread(target=self._read_loop, daemon=True)
        self.rx_thread.start()

    def send_command(self, left_pwm: int, right_pwm: int, recover: bool = False):
        left_pwm = max(-255, min(255, int(left_pwm)))
        right_pwm = max(-255, min(255, int(right_pwm)))
        rec_flag = 1 if recover else 0

        with self.lock:
            payload = f"CMD,{self.seq},{left_pwm},{right_pwm},{rec_flag}"
            cs = compute_xor_checksum(payload)
            packet = f"${payload}*{cs:02X}\n"
            try:
                self.ser.write(packet.encode("ascii"))
            except (serial.SerialException, OSError):
                self._reconnect()
            self.seq += 1

    def _reconnect(self):
        # Bluetooth dropped: reopen the port (rover is already stopped by its 300 ms timeout)
        print("\n[link] Bluetooth lost, reconnecting...")
        try:
            self.ser.close()
        except Exception:
            pass
        while self.running:
            try:
                self.ser = serial.Serial(self.port, self.baud, timeout=0.1, write_timeout=0.5)
                time.sleep(1.5)
                print("[link] Reconnected.")
                self.seq = 1   # firmware accepts seq 1 as a fresh start
                return
            except (serial.SerialException, OSError):
                time.sleep(1.0)

    def _read_loop(self):
        while self.running:
            try:
                raw = self.ser.readline().decode("ascii", errors="ignore").strip()
                if not raw.startswith("$TEL,") or "*" not in raw:
                    continue
                body, cs_hex = raw[1:].split("*", 1)
                if len(cs_hex) < 2:
                    continue
                if compute_xor_checksum(body) != int(cs_hex[:2], 16):
                    continue

                parts = body.split(",")
                if len(parts) == 8:
                    with self.lock:
                        self.telemetry["state"] = int(parts[1])
                        self.telemetry["us_l"] = float(parts[2])
                        self.telemetry["us_r"] = float(parts[3])
                        self.telemetry["v_bat"] = float(parts[4])
                        self.telemetry["gyro_z"] = float(parts[5])
                        self.telemetry["rx_ok"] = int(parts[6])
                        self.telemetry["rx_bad"] = int(parts[7])
                        self.telemetry["tel_packets"] += 1
            except (serial.SerialException, OSError):
                time.sleep(0.5)   # port is being reopened by send_command
            except Exception:
                time.sleep(0.02)

    def get_telemetry(self) -> dict:
        with self.lock:
            return dict(self.telemetry)

    def close(self):
        self.running = False
        try:
            self.send_command(0, 0, False)
            time.sleep(0.05)
            self.ser.close()
        except Exception:
            pass
