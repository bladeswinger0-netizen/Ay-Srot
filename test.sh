#!/usr/bin/env bash
# Offline tests: Python bridge, Java core, and the two talking to each other (fake yt-dlp).
set -euo pipefail
cd "$(dirname "$0")"
python3 -B tools/check_licensing.py
python3 -B -m unittest discover -s setu/tests -q
out=$(mktemp -d)
javac --release 11 -Xlint:all -d "$out" $(find core/src -name '*.java')
export SROT_TOKEN=test-token-0123456789 SROT_PORT=18765
PYTHONDONTWRITEBYTECODE=1 PYTHONPATH=setu/tests/fake:setu python3 -m srot_setu.server >/dev/null &
pid=$!
trap 'kill $pid; rm -rf "$out"' EXIT
for _ in $(seq 50); do (echo >/dev/tcp/127.0.0.1/$SROT_PORT) 2>/dev/null && break; sleep 0.1; done
SROT_URL=http://127.0.0.1:$SROT_PORT java -cp "$out" io.github.aysrot.core.CoreTest
