"""Lightweight local RAG index over truck manuals using Ollama nomic-embed-text."""

from __future__ import annotations

import json
import math
import os
from pathlib import Path
from typing import Any

import httpx
from pypdf import PdfReader

BASE_DIR = Path(__file__).resolve().parent
MANUALS_DIR = BASE_DIR / "manuals"
INDEX_PATH = BASE_DIR / "data" / "rag_index.json"
OLLAMA_URL = os.environ.get("OLLAMA_URL", "http://127.0.0.1:11434")
EMBED_MODEL = os.environ.get("OLLAMA_EMBED_MODEL", "nomic-embed-text")
CHUNK_SIZE = 900
CHUNK_OVERLAP = 150


def _extract_text(path: Path) -> str:
    ext = path.suffix.lower()
    if ext == ".pdf":
        reader = PdfReader(str(path))
        pages = []
        for idx, page in enumerate(reader.pages, start=1):
            txt = (page.extract_text() or "").strip()
            if txt:
                pages.append(f"[Page {idx}]\n{txt}")
        return "\n\n".join(pages)
    return path.read_text(encoding="utf-8", errors="ignore")


def _chunk_text(text: str) -> list[str]:
    text = " ".join(text.split())
    if not text:
        return []
    chunks = []
    start = 0
    while start < len(text):
        end = min(len(text), start + CHUNK_SIZE)
        chunks.append(text[start:end])
        if end >= len(text):
            break
        start = max(0, end - CHUNK_OVERLAP)
    return chunks


def _embed(client: httpx.Client, text: str) -> list[float]:
    r = client.post(
        f"{OLLAMA_URL}/api/embeddings",
        json={"model": EMBED_MODEL, "prompt": text},
    )
    r.raise_for_status()
    return r.json()["embedding"]


def _cosine(a: list[float], b: list[float]) -> float:
    dot = sum(x * y for x, y in zip(a, b))
    na = math.sqrt(sum(x * x for x in a))
    nb = math.sqrt(sum(y * y for y in b))
    return dot / (na * nb) if na and nb else 0.0


def build_index() -> dict[str, Any]:
    MANUALS_DIR.mkdir(parents=True, exist_ok=True)
    INDEX_PATH.parent.mkdir(parents=True, exist_ok=True)
    files = sorted(
        p for p in MANUALS_DIR.iterdir()
        if p.is_file() and p.suffix.lower() in {".pdf", ".txt", ".md"}
    )
    entries: list[dict[str, Any]] = []
    with httpx.Client(timeout=60.0) as client:
        for p in files:
            chunks = _chunk_text(_extract_text(p))
            for i, ch in enumerate(chunks):
                vec = _embed(client, ch)
                entries.append({
                    "source": p.name,
                    "chunk": i,
                    "text": ch,
                    "embedding": vec,
                })
    payload = {
        "embed_model": EMBED_MODEL,
        "files": [p.name for p in files],
        "chunk_count": len(entries),
        "entries": entries,
    }
    INDEX_PATH.write_text(json.dumps(payload), encoding="utf-8")
    return status()


def status() -> dict[str, Any]:
    MANUALS_DIR.mkdir(parents=True, exist_ok=True)
    disk_files = sorted(
        p.name for p in MANUALS_DIR.iterdir()
        if p.is_file() and p.suffix.lower() in {".pdf", ".txt", ".md"}
    )
    if not INDEX_PATH.exists():
        return {"indexed": False, "files_on_disk": disk_files, "indexed_files": [], "chunk_count": 0, "embed_model": EMBED_MODEL}
    data = json.loads(INDEX_PATH.read_text(encoding="utf-8"))
    return {
        "indexed": True,
        "files_on_disk": disk_files,
        "indexed_files": data.get("files", []),
        "chunk_count": data.get("chunk_count", 0),
        "embed_model": data.get("embed_model", EMBED_MODEL),
    }


def search(query: str, top_k: int = 4) -> list[dict[str, Any]]:
    if not INDEX_PATH.exists():
        return []
    data = json.loads(INDEX_PATH.read_text(encoding="utf-8"))
    entries = data.get("entries", [])
    if not entries:
        return []
    with httpx.Client(timeout=30.0) as client:
        qvec = _embed(client, query)
    scored = []
    for e in entries:
        score = _cosine(qvec, e["embedding"])
        scored.append({"source": e["source"], "chunk": e["chunk"], "score": round(score, 3), "text": e["text"]})
    scored.sort(key=lambda x: x["score"], reverse=True)
    return scored[:top_k]
