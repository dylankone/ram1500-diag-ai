#!/usr/bin/env bash
set -euo pipefail

APP_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
export OLLAMA_URL="${OLLAMA_URL:-http://127.0.0.1:11434}"
export OLLAMA_MODEL="${OLLAMA_MODEL:-qwen3:14b}"
export OLLAMA_EMBED_MODEL="${OLLAMA_EMBED_MODEL:-nomic-embed-text}"
PORT="${PORT:-8095}"

mkdir -p "$APP_DIR/logs"

if ! curl -fsS "http://127.0.0.1:${PORT}/" >/dev/null 2>&1; then
  cd "$APP_DIR"
  nohup "$APP_DIR/.venv/bin/uvicorn" app:app --host 127.0.0.1 --port "$PORT" \
    > "$APP_DIR/logs/server.log" 2>&1 &
  for _ in $(seq 1 20); do
    curl -fsS "http://127.0.0.1:${PORT}/" >/dev/null 2>&1 && break
    sleep 0.3
  done
fi

if command -v google-chrome >/dev/null 2>&1; then
  exec google-chrome --app="http://127.0.0.1:${PORT}" >/dev/null 2>&1 &
else
  exec xdg-open "http://127.0.0.1:${PORT}" >/dev/null 2>&1 &
fi
