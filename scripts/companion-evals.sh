#!/usr/bin/env bash
# Runs the companion eval cases (server/modules/companion/src/test/resources/evals: the M10 sets plus M11 memory.json,
# whose steps also run the nightly memory consolidation on the same model) against a REAL model and
# writes a pass/fail report to ~/Desktop/QA-findings/M10/evals-<date>.md. By hand only: CI has no key and runs the
# same cases against the scripted fake (EvalCasesTest).
#
#   OPENROUTER_API_KEY=… ./scripts/companion-evals.sh                 # OpenRouter (EVAL_MODEL, default google/gemini-3-flash)
#   OLLAMA_BASE_URL=http://localhost:11434/v1 ./scripts/companion-evals.sh   # local Ollama (default ollama/qwen3:4b)
#
# Either variable may also be set in infra/local/.env. Without both it prints "skipped" and exits 0.
# Needs Docker (a throwaway Postgres). Costs real money with OpenRouter: about 70 cases × up to 4 calls (memory cases make a few more).
set -euo pipefail
cd "$(dirname "$0")/.."

# Read just these two from infra/local/.env when the shell doesn't set them (never `source` the whole file).
env_file=infra/local/.env
for name in OPENROUTER_API_KEY OLLAMA_BASE_URL; do
  if [ -z "${!name:-}" ] && [ -f "$env_file" ]; then
    value="$(grep -E "^${name}=" "$env_file" | tail -n 1 | cut -d= -f2- || true)"
    [ -n "$value" ] && export "$name=$value"
  fi
done

if [ -z "${OPENROUTER_API_KEY:-}" ] && [ -z "${OLLAMA_BASE_URL:-}" ]; then
  echo "skipped: no OPENROUTER_API_KEY or OLLAMA_BASE_URL"
  exit 0
fi

./gradlew :server:modules:companion:liveEvals
