# Ram 1500 AI Diagnostic Companion (`ram1500-diag-ai`)

A clean-room, open-source diagnostic dashboard and local AI copilot for a **2021 Ram 1500**, built strictly on public **OBD-II / ISO 15765-4 CAN / ELM327 / STN** standards.

Runs **100% offline** in the cab of your truck on a laptop GPU, or points at a larger **Ollama** host on your LAN when you are back at the garage.

## Features
- **Built-in 2021 Ram 1500 Simulator:** Test the full live dashboard, DTC scanner, and AI copilot at your desk before plugging into the truck.
- **USB-to-OBD-II Support (`pyserial`):** Auto-detects ELM327 / STN / OBDLink USB serial adapters (`Mode 01` live PIDs + `Mode 03/07` active & pending fault codes).
- **AlfaOBD Export Log Parser:** Upload exported `.csv` or `.txt` diagnostic logs for instant summary & DTC extraction.
- **Bring-Your-Own-Manual Local RAG (`pypdf` + Ollama embeddings):** Drop PDF, TXT, or Markdown service manuals and wiring references into `manuals/` (or upload through the UI) to index them locally and retrieve cited excerpts during analysis.
- **Local or Remote AI Copilot (`Ollama`):** Analyzes live telemetry snapshots, fault codes, uploaded logs, and matching manual excerpts — with model and endpoint selection driven by environment variables.
- **One-Click Linux Launcher (`launch.sh`):** Starts the local server on `:8095` if it isn't already running and opens the UI as a standalone browser app window.

## Configuration (Environment Variables)

| Variable | Default | Purpose |
|---|---|---|
| `OLLAMA_URL` | `http://127.0.0.1:11434` | Ollama server URL (`127.0.0.1` for offline laptop mode, or `http://<ollama-host>:11434` for a remote GPU host) |
| `OLLAMA_MODEL` | `qwen3:30b-a3b` | Chat model used for diagnostics (e.g. `qwen3:14b` for 12 GB laptop VRAM, or `qwen3:30b-a3b` / `qwen2.5-coder:32b` on a desktop GPU) |
| `OLLAMA_EMBED_MODEL` | `nomic-embed-text` | Embedding model used for local manual RAG indexing and search |

## Quickstart

```bash
python3 -m venv .venv
.venv/bin/pip install -r requirements.txt
```

### Pull Models (Ollama)
```bash
# Offline laptop (12 GB VRAM example)
ollama pull nomic-embed-text
ollama pull qwen3:14b
```

### Run Locally (Offline / In-Cab)
```bash
OLLAMA_URL=http://127.0.0.1:11434 \
OLLAMA_MODEL=qwen3:14b \
OLLAMA_EMBED_MODEL=nomic-embed-text \
.venv/bin/uvicorn app:app --host 127.0.0.1 --port 8095
```
Open `http://127.0.0.1:8095` in your browser, or run `./launch.sh` (which can also be pointed to from a Linux `.desktop` launcher).

### Run Against a Remote Ollama Host (Garage / LAN)
```bash
OLLAMA_URL=http://<ollama-host>:11434 \
OLLAMA_MODEL=qwen3:30b-a3b \
OLLAMA_EMBED_MODEL=nomic-embed-text \
.venv/bin/uvicorn app:app --host 0.0.0.0 --port 8095
```

### Linux USB Serial Access
For plug-and-play access to `/dev/ttyUSB0` (OBDLink EX/SX/MX+, ELM327, STN) without `sudo`, add your user to the `dialout` group and log back in:
```bash
sudo usermod -aG dialout "$USER"
```


## Android Companion App (`mobile/`)
A rootless Kotlin + Material 3 Android app that reads live OBD-II PIDs and DTCs over a standard **USB-C to USB-A adapter** (`usb-serial-for-android`: FTDI, CP210x, CH340, PL2303) and sends snapshots over **Tailscale / LAN** to this server's `/api/ai/analyze` endpoint for full Ollama + manual RAG diagnostics on your phone.

- **Features:** USB-C OBDLink EX/SX/MX+ / ELM327 support, built-in simulator, offline JSON snapshot saving, Tailscale/LAN endpoint dropdown, Markdown-formatted AI diagnosis with cited manual sources, and a collapsible-style TX/RX adapter debug log.
- **Build:**
  ```bash
  cd mobile
  # Set sdk.dir in local.properties first
  gradle assembleDebug
  ```
- **API:** `POST /api/ai/analyze` accepts optional `live` and `dtcs` JSON objects so the phone sends real truck readings directly to the server.

## Notes
- Manuals you upload or place in `manuals/` are indexed locally into `data/rag_index.json` and are never sent to external cloud APIs.
- Always follow manufacturer safety procedures when inspecting **48V eTorque** components.
