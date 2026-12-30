"""Clean-room OBD-II (ELM327/STN) serial client + 2021 Ram 1500 simulator."""

from __future__ import annotations

import math
import random
import threading
import time
from typing import Any

import serial
import serial.tools.list_ports

DTC_DESCRIPTIONS = {
    "P0300": "Random/Multiple Cylinder Misfire Detected",
    "P0304": "Cylinder 4 Misfire Detected",
    "P0171": "System Too Lean (Bank 1)",
    "P0456": "Evaporative Emission System Leak Detected (Very Small Leak)",
    "P0520": "Engine Oil Pressure Sensor/Switch Circuit",
    "U0100": "Lost Communication with ECM/PCM",
}


def list_serial_ports() -> list[dict[str, str]]:
    ports = []
    for p in serial.tools.list_ports.comports():
        ports.append({
            "device": p.device,
            "description": p.description or "",
            "hwid": p.hwid or "",
        })
    return ports


def _parse_hex_bytes(raw: str) -> list[int]:
    tokens = raw.replace("\r", " ").replace("\n", " ").split()
    out = []
    for t in tokens:
        if len(t) == 2:
            try:
                out.append(int(t, 16))
            except ValueError:
                pass
    return out


class OBDClient:
    def __init__(self) -> None:
        self.lock = threading.Lock()
        self.mode: str = "sim"  # "sim" or "usb"
        self.port: str | None = None
        self.baud: int = 115200
        self.ser: serial.Serial | None = None
        self.last_error: str | None = None
        self._t0 = time.time()

    def connect_usb(self, port: str, baud: int = 115200) -> dict[str, Any]:
        with self.lock:
            self._close_locked()
            try:
                ser = serial.Serial(port, baudrate=baud, timeout=1.5, write_timeout=1.5)
                for cmd in ("ATZ", "ATE0", "ATL0", "ATS1", "ATH0", "ATSP0"):
                    self._send_raw(ser, cmd)
                self.ser = ser
                self.port = port
                self.baud = baud
                self.mode = "usb"
                self.last_error = None
                return {"ok": True, "mode": "usb", "port": port, "baud": baud}
            except Exception as exc:
                self.last_error = str(exc)
                self.mode = "sim"
                return {"ok": False, "error": str(exc)}

    def use_simulator(self) -> dict[str, Any]:
        with self.lock:
            self._close_locked()
            self.mode = "sim"
            self.port = None
            self.last_error = None
            return {"ok": True, "mode": "sim"}

    def _close_locked(self) -> None:
        if self.ser is not None:
            try:
                self.ser.close()
            except Exception:
                pass
            self.ser = None

    def _send_raw(self, ser: serial.Serial, cmd: str) -> str:
        ser.reset_input_buffer()
        ser.write((cmd + "\r").encode("ascii"))
        buf = b""
        deadline = time.time() + 2.0
        while time.time() < deadline:
            chunk = ser.read(256)
            if chunk:
                buf += chunk
                if b">" in buf:
                    break
        return buf.decode("ascii", errors="ignore").replace(">", "").strip()

    def _query_pid(self, ser: serial.Serial, pid: str) -> list[int]:
        raw = self._send_raw(ser, f"01{pid}")
        if "NO DATA" in raw.upper() or "ERROR" in raw.upper():
            return []
        bs = _parse_hex_bytes(raw)
        if len(bs) >= 2 and bs[0] == 0x41 and f"{bs[1]:02X}" == pid.upper():
            return bs[2:]
        return []

    def read_live(self) -> dict[str, Any]:
        with self.lock:
            if self.mode == "usb" and self.ser is not None:
                return self._read_usb_live(self.ser)
            return self._read_sim_live()

    def _read_usb_live(self, ser: serial.Serial) -> dict[str, Any]:
        data: dict[str, Any] = {
            "mode": "usb",
            "port": self.port,
            "connected": True,
            "ts": time.time(),
        }
        try:
            if (b := self._query_pid(ser, "0C")) and len(b) >= 2:
                data["rpm"] = round(((b[0] * 256) + b[1]) / 4.0)
            if (b := self._query_pid(ser, "0D")):
                data["speed_mph"] = round(b[0] * 0.621371)
            if (b := self._query_pid(ser, "05")):
                data["coolant_f"] = round((b[0] - 40) * 9 / 5 + 32, 1)
            if (b := self._query_pid(ser, "0F")):
                data["intake_f"] = round((b[0] - 40) * 9 / 5 + 32, 1)
            if (b := self._query_pid(ser, "04")):
                data["engine_load_pct"] = round(b[0] * 100 / 255, 1)
            if (b := self._query_pid(ser, "06")):
                data["stft_b1_pct"] = round((b[0] - 128) * 100 / 128, 2)
            if (b := self._query_pid(ser, "07")):
                data["ltft_b1_pct"] = round((b[0] - 128) * 100 / 128, 2)
            if (b := self._query_pid(ser, "08")):
                data["stft_b2_pct"] = round((b[0] - 128) * 100 / 128, 2)
            if (b := self._query_pid(ser, "09")):
                data["ltft_b2_pct"] = round((b[0] - 128) * 100 / 128, 2)
            if (b := self._query_pid(ser, "11")):
                data["throttle_pct"] = round(b[0] * 100 / 255, 1)
            if (b := self._query_pid(ser, "42")) and len(b) >= 2:
                data["battery_v"] = round(((b[0] * 256) + b[1]) / 1000.0, 2)
            if (b := self._query_pid(ser, "5C")):
                data["oil_temp_f"] = round((b[0] - 40) * 9 / 5 + 32, 1)
        except Exception as exc:
            self.last_error = str(exc)
            data["connected"] = False
            data["error"] = str(exc)
        return data

    def _read_sim_live(self) -> dict[str, Any]:
        t = time.time() - self._t0
        wave = math.sin(t * 0.35)
        jitter = lambda s: random.uniform(-s, s)
        return {
            "mode": "sim",
            "vehicle": "2021 Ram 1500 Big Horn (5.7L HEMI eTorque Simulator)",
            "connected": True,
            "ts": time.time(),
            "rpm": round(720 + 950 * (0.5 + 0.5 * wave) + jitter(25)),
            "speed_mph": round(max(0, 35 * (0.5 + 0.5 * wave) + jitter(1.0))),
            "coolant_f": round(203.0 + 4.0 * math.sin(t * 0.08) + jitter(0.4), 1),
            "oil_temp_f": round(212.0 + 3.0 * math.sin(t * 0.06) + jitter(0.4), 1),
            "intake_f": round(78.0 + jitter(0.8), 1),
            "engine_load_pct": round(24.0 + 22.0 * (0.5 + 0.5 * wave) + jitter(1.5), 1),
            "throttle_pct": round(16.0 + 18.0 * (0.5 + 0.5 * wave) + jitter(0.8), 1),
            "stft_b1_pct": round(1.6 + jitter(1.2), 2),
            "ltft_b1_pct": round(4.7 + jitter(0.3), 2),
            "stft_b2_pct": round(0.8 + jitter(1.1), 2),
            "ltft_b2_pct": round(2.1 + jitter(0.3), 2),
            "battery_v": round(14.18 + jitter(0.08), 2),
        }

    def read_dtcs(self) -> dict[str, Any]:
        with self.lock:
            if self.mode == "sim" or self.ser is None:
                return {
                    "mode": "sim",
                    "stored": [
                        {"code": "P0456", "status": "stored", "description": DTC_DESCRIPTIONS["P0456"]},
                    ],
                    "pending": [
                        {"code": "P0171", "status": "pending", "description": DTC_DESCRIPTIONS["P0171"]},
                    ],
                }
            return {
                "mode": "usb",
                "stored": self._decode_dtcs(self._send_raw(self.ser, "03"), "stored"),
                "pending": self._decode_dtcs(self._send_raw(self.ser, "07"), "pending"),
            }

    def _decode_dtcs(self, raw: str, status: str) -> list[dict[str, str]]:
        if "NO DATA" in raw.upper():
            return []
        bs = _parse_hex_bytes(raw)
        if not bs or bs[0] not in (0x43, 0x47):
            return []
        bs = bs[1:]
        prefixes = ["P", "C", "B", "U"]
        out = []
        for i in range(0, len(bs) - 1, 2):
            a, b = bs[i], bs[i + 1]
            if a == 0 and b == 0:
                continue
            code = f"{prefixes[(a >> 6) & 0x03]}{(a >> 4) & 0x03}{a & 0x0F:X}{b:02X}"
            out.append({
                "code": code,
                "status": status,
                "description": DTC_DESCRIPTIONS.get(code, "Manufacturer/Generic DTC"),
            })
        return out
