# Ram 1500 eTorque AI Diagnostic Companion (`ram1500-diag-ai`)

A clean-room, open-source diagnostic dashboard and local AI + RAG copilot for a **2021 Ram 1500 Big Horn — 5.7L HEMI eTorque (DT platform, 8HP75)**, built strictly on public **OBD-II / ISO 15765-4 CAN / ELM327 / STN** standards.

> **Disclaimer:** Read-only diagnostic & AI analysis companion. This project contains zero proprietary third-party code or bypasses. Always verify torque specs, pinouts, and 48V eTorque disable procedures against the official factory service manual (FSM) before servicing.

---

## Features
- **Built-in 2021 Ram 1500 eTorque Simulator:** Test the live dashboard, DTC scanner, and AI copilot at your desk before plugging into the truck.
- **USB-to-OBD-II Support (`pyserial`):** Auto-detects ELM327 / STN / OBDLink USB serial adapters (`Mode 01` live PIDs + `Mode 03/07` fault codes).
- **AlfaOBD / OBD Log Parser:** Upload exported `.csv` or `.txt` diagnostic logs for instant summary and DTC extraction.
- **Local RAG over Truck Manuals (`nomic-embed-text`):** Upload `.pdf`, `.txt`, or `.md` service docs directly in the UI; chunks and embeds locally with cosine similarity (`data/rag_index.json`, zero heavy vector-DB dependencies) and cites matching manual chunks in every answer.
- **Local Ollama AI Copilot:** Tailored system prompt for the **5.7L HEMI + 48V eTorque** system (BSG, 48V battery pack, DC-DC converter, 12V battery health, and 48V safety warnings) using `qwen3:30b-a3b` or `qwen2.5-coder:32b`.

## Quick Start
```bash
python3 -m venv .venv
.venv/bin/pip install -r requirements.txt
.venv/bin/uvicorn app:app --host 0.0.0.0 --port 8095
```
Open `http://127.0.0.1:8095` in your browser.

---

*Built by [Dylan Kone](https://github.com/dylankone) · [LinkedIn](https://www.linkedin.com/in/dylankone/)*
