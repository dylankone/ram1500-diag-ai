"""Local Ollama diagnostic assistant + RAG for 2021 Ram 1500 Big Horn 5.7L HEMI eTorque."""

from __future__ import annotations

import os
from typing import Any

import httpx

import rag_index

OLLAMA_URL = os.environ.get("OLLAMA_URL", "http://127.0.0.1:11434")
DEFAULT_MODEL = os.environ.get("OLLAMA_MODEL", "qwen3:30b-a3b")

SYSTEM_PROMPT = (
    "You are an expert Chrysler/Ram master technician helping diagnose a "
    "2021 Ram 1500 Big Horn with the 5.7L HEMI eTorque mild-hybrid engine (DT platform, 8HP75). "
    "Analyze the provided live OBD-II telemetry, fault codes (DTCs), any uploaded AlfaOBD/OBD log excerpt, "
    "and any retrieved reference excerpts from the user's indexed truck manuals. "
    "Give concise, practical, step-by-step checks ordered from most likely / easiest first. "
    "Account for 48V eTorque components where relevant (BSG, 48V pack, DC-DC converter, 12V battery health) "
    "and include a safety warning before any 48V work. Clearly distinguish observed facts from hypotheses, "
    "and remind the user to verify torque specs and pinouts against the factory service manual."
)


async def list_models() -> list[str]:
    try:
        async with httpx.AsyncClient(timeout=5.0) as client:
            r = await client.get(f"{OLLAMA_URL}/api/tags")
            r.raise_for_status()
            return [m["name"] for m in r.json().get("models", [])]
    except Exception:
        return []


async def analyze(
    question: str,
    live: dict[str, Any],
    dtcs: dict[str, Any],
    log_summary: dict[str, Any] | None = None,
    model: str | None = None,
) -> dict[str, Any]:
    chosen = model or DEFAULT_MODEL
    dtc_codes = " ".join(
        x.get("code", "") for x in (dtcs.get("stored", []) + dtcs.get("pending", []))
    )
    rag_query = f"{question} {dtc_codes}".strip()
    rag_hits = rag_index.search(rag_query, top_k=4)

    context_parts = [
        f"Live Telemetry:\n{live}",
        f"Fault Codes:\n{dtcs}",
    ]
    if log_summary:
        excerpt = "\n".join(log_summary.get("preview", []))
        context_parts.append(
            f"Uploaded Log ({log_summary.get('filename')}, DTCs={log_summary.get('dtcs_found')}):\n{excerpt}"
        )
    if rag_hits:
        refs = "\n\n".join(
            f"[{h['source']} #{h['chunk']} score={h['score']}]\n{h['text']}"
            for h in rag_hits
        )
        context_parts.append(f"Retrieved Manual References:\n{refs}")

    user_msg = "\n\n".join(context_parts) + f"\n\nUser Question:\n{question}"
    payload = {
        "model": chosen,
        "stream": False,
        "messages": [
            {"role": "system", "content": SYSTEM_PROMPT},
            {"role": "user", "content": user_msg},
        ],
    }

    async with httpx.AsyncClient(timeout=180.0) as client:
        r = await client.post(f"{OLLAMA_URL}/api/chat", json=payload)
        r.raise_for_status()
        data = r.json()
        return {
            "model": chosen,
            "response": data.get("message", {}).get("content", ""),
            "eval_count": data.get("eval_count"),
            "eval_duration_ms": round(data.get("eval_duration", 0) / 1e6, 1) if data.get("eval_duration") else None,
            "rag_sources": [{"source": h["source"], "chunk": h["chunk"], "score": h["score"]} for h in rag_hits],
        }
