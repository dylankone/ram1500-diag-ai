"""Parser for exported AlfaOBD / OBD-II CSV and plain-text logs."""

from __future__ import annotations

import csv
import io
import re
from typing import Any

DTC_RE = re.compile(r"\b([PCBU][0-3][0-9A-F]{3})\b")


def parse_uploaded_log(filename: str, content_bytes: bytes) -> dict[str, Any]:
    text = content_bytes.decode("utf-8", errors="ignore")
    dtcs = sorted(set(DTC_RE.findall(text)))
    lines = [ln.strip() for ln in text.splitlines() if ln.strip()]

    summary: dict[str, Any] = {
        "filename": filename,
        "bytes": len(content_bytes),
        "lines": len(lines),
        "dtcs_found": dtcs,
        "columns": [],
        "row_count": 0,
        "preview": lines[:12],
    }

    if filename.lower().endswith(".csv") or (lines and "," in lines[0]):
        try:
            reader = csv.reader(io.StringIO(text))
            rows = list(reader)
            if rows:
                summary["columns"] = [c.strip() for c in rows[0][:25]]
                summary["row_count"] = max(0, len(rows) - 1)
        except Exception:
            pass

    return summary
