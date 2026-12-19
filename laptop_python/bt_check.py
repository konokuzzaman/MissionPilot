"""Quick Bluetooth link test for the HC-05.

Usage:
  python bt_check.py              # lists ports
  python bt_check.py /dev/cu.HC-05
Prints raw lines from the rover for 10 s. You should see $TEL,... lines.
"""
import sys
import time
import serial
from serial.tools import list_ports

if len(sys.argv) < 2:
    print("Available ports:")
    for p in list_ports.comports():
        print("  ", p.device)
    print("\nRun again with the HC-05 port, e.g.  python bt_check.py /dev/cu.HC-05")
    sys.exit(0)

port = sys.argv[1]
print(f"Opening {port} at 9600 ... (HC-05 LED should switch to slow double-blink)")
ser = serial.Serial(port, 9600, timeout=1)
end = time.time() + 10
lines = 0
while time.time() < end:
    raw = ser.readline().decode("ascii", errors="replace").strip()
    if raw:
        lines += 1
        print(raw)
ser.close()
print(f"\nDone. Received {lines} lines.")
if lines == 0:
    print("Port opened but nothing arrived -> check PA2->HC-05 RXD, PA3<-HC-05 TXD, GND, and that the STM32 is running (BOOT0=0, ST-Link unplugged).")
