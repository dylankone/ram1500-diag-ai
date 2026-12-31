"""FastAPI backend for 2021 Ram 1500 Big Horn 5.7L HEMI eTorque AI Diagnostic Companion."""

from __future__ import annotations

from pathlib import Path
from typing import Any

from fastapi import FastAPI, File, UploadFile
from fastapi.responses import FileResponse
from fastapi.staticfiles import StaticFiles
from pydantic import BaseModel

import ai_diag
import rag_index
from log_parser import parse_uploaded_log
from obd_client import OBDClient, list_serial_ports

BASE_DIR = Path(__file__).resolve().parent
STATIC_DIR = BASE_DIR / "static"

app = FastAPI(title="Ram 1500 eTorque AI Diagnostic Companion")
obd = OBDClient()
LAST_LOG: dict[str, Any] | None = None


class ConnectRequest(BaseModel):
    mode: str = "sim"
    port: str | None = None
    baud: int = 115200


class AnalyzeRequest(BaseModel):
    question: str = "Review the current telemetry and fault codes. What should I check first?"
    model: str | None = None
    live: dict[str, Any] | None = None
    dtcs: dict[str, Any] | None = None


@app.get("/api/ports")
def api_ports():
    return {"ports": list_serial_ports(), "mode": obd.mode, "active_port": obd.port}


@app.post("/api/mode")
def api_mode(req: ConnectRequest):
    if req.mode == "usb" and req.port:
        return obd.connect_usb(req.port, req.baud)
    return obd.use_simulator()


@app.get("/api/live")
def api_live():
    return obd.read_live()


@app.get("/api/dtcs")
def api_dtcs():
    return obd.read_dtcs()


@app.get("/api/models")
async def api_models():
    return {"models": await ai_diag.list_models(), "default": ai_diag.DEFAULT_MODEL}


@app.get("/api/manuals/status")
def api_manuals_status():
    return rag_index.status()


@app.post("/api/manuals/reindex")
def api_manuals_reindex():
    return rag_index.build_index()


@app.post("/api/manuals/upload")
async def api_manuals_upload(file: UploadFile = File(...)):
    name = Path(file.filename or "manual.txt").name
    dest = rag_index.MANUALS_DIR / name
    dest.parent.mkdir(parents=True, exist_ok=True)
    dest.write_bytes(await file.read())
    return rag_index.build_index()


@app.post("/api/upload-log")
async def api_upload_log(file: UploadFile = File(...)):
    global LAST_LOG
    content = await file.read()
    LAST_LOG = parse_uploaded_log(file.filename or "upload.log", content)
    return LAST_LOG


@app.post("/api/ai/analyze")
async def api_analyze(req: AnalyzeRequest):
    live = req.live if req.live is not None else obd.read_live()
    dtcs = req.dtcs if req.dtcs is not None else obd.read_dtcs()
    return await ai_diag.analyze(
        question=req.question,
        live=live,
        dtcs=dtcs,
        log_summary=LAST_LOG,
        model=req.model,
    )


@app.get("/")
def index():
    return FileResponse(STATIC_DIR / "index.html")


app.mount("/static", StaticFiles(directory=str(STATIC_DIR)), name="static")
