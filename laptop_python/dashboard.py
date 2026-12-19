import time
import settings
from serial_link import RoverLink

STATE_NAMES = {0: "NORMAL", 1: "SAFE_STOP", 2: "COMM_LOSS"}


def main():
    print(f"Connecting to {settings.SERIAL_PORT} at {settings.BAUD_RATE} baud...")
    link = RoverLink(settings.SERIAL_PORT, settings.BAUD_RATE)
    try:
        while True:
            t = link.get_telemetry()
            st_name = STATE_NAMES.get(t["state"], "UNKNOWN")
            print(
                f"\r[{st_name:<9}] US_L:{t['us_l']:5.1f}cm | US_R:{t['us_r']:5.1f}cm | "
                f"Bat:{t['v_bat']:5.2f}V | GyroZ:{t['gyro_z']:6.1f}dps | "
                f"OK:{t['rx_ok']} BAD:{t['rx_bad']} TEL:{t['tel_packets']}   ",
                end="",
                flush=True,
            )
            link.send_command(0, 0, False)  # heartbeat so OK count rises (motors stay stopped)
            time.sleep(0.1)
    except KeyboardInterrupt:
        print("\nClosing telemetry dashboard.")
    finally:
        link.close()


if __name__ == "__main__":
    main()
