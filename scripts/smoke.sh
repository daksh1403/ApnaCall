#!/usr/bin/env bash
# Calls each Sarvam API ApnaCall uses once and prints how long it took.
# Usage: SARVAM_API_KEY=... scripts/smoke.sh   (the key is read from the environment, never stored)
set -euo pipefail
: "${SARVAM_API_KEY:?Set SARVAM_API_KEY first}"
api=https://api.sarvam.ai
tmp=$(mktemp -d); trap 'rm -rf "$tmp"' EXIT
hdr=(-H "api-subscription-key: $SARVAM_API_KEY" -H "Authorization: Bearer $SARVAM_API_KEY")

step() { printf '%-22s' "$1"; }
ms() { python3 -c "print(f'{($2-$1)*1000:.0f} ms')" ; }

step "Mayura translate"
t0=$(python3 -c 'import time;print(time.time())')
curl -sS --fail-with-body "${hdr[@]}" -H 'Content-Type: application/json' "$api/translate" \
  -d '{"input":"Can we talk at six?","source_language_code":"auto","target_language_code":"hi-IN","model":"mayura:v1","mode":"modern-colloquial"}' \
  > "$tmp/tr.json"
t1=$(python3 -c 'import time;print(time.time())'); ms "$t0" "$t1"
python3 -c 'import json,sys;print("   ->",json.load(open(sys.argv[1]))["translated_text"])' "$tmp/tr.json"

step "Bulbul speak"
t0=$(python3 -c 'import time;print(time.time())')
curl -sS --fail-with-body "${hdr[@]}" -H 'Content-Type: application/json' "$api/text-to-speech" \
  -d '{"text":"माँ का संदेश आया है। क्या हम छह बजे बात करें?","language_code":"hi-IN","model":"bulbul:v3","speaker":"priya","pace":0.9,"speech_sample_rate":16000,"output_audio_codec":"wav"}' \
  > "$tmp/tts.json"
t1=$(python3 -c 'import time;print(time.time())'); ms "$t0" "$t1"
python3 - "$tmp/tts.json" "$tmp/speech.wav" <<'PY'
import base64, json, sys
audios = json.load(open(sys.argv[1]))["audios"]
open(sys.argv[2], "wb").write(base64.b64decode(audios[0]))
PY

step "Saaras transcribe"
t0=$(python3 -c 'import time;print(time.time())')
curl -sS --fail-with-body "${hdr[@]}" "$api/speech-to-text" \
  -F model=saaras:v4 -F mode=transcribe -F language_code=unknown -F "file=@$tmp/speech.wav;type=audio/wav" \
  > "$tmp/stt.json"
t1=$(python3 -c 'import time;print(time.time())'); ms "$t0" "$t1"
python3 -c 'import json,sys;d=json.load(open(sys.argv[1]));print("   ->",d["transcript"],"(",d.get("language_code"),")")' "$tmp/stt.json"

step "Sarvam 105B decide"
t0=$(python3 -c 'import time;print(time.time())')
curl -sS --fail-with-body "${hdr[@]}" -H 'Content-Type: application/json' "$api/v1/chat/completions" -d @- > "$tmp/chat.json" <<'JSON'
{"model":"sarvam-105b","temperature":0.2,"reasoning_effort":"low","max_tokens":1024,
 "messages":[
  {"role":"system","content":"You help an elderly parent reply to family WhatsApp messages. If they want to reply, call reply_to_family with the exact message, written in the family member's language."},
  {"role":"system","content":"Latest family message, from Mom: \"Can we talk at six?\""},
  {"role":"user","content":"हाँ बेटा, छह बजे ठीक है"}],
 "tools":[{"type":"function","function":{"name":"reply_to_family","description":"Prepare a reply to the latest family message.",
   "parameters":{"type":"object","properties":{"message":{"type":"string"}},"required":["message"]}}}],
 "tool_choice":"auto"}
JSON
t1=$(python3 -c 'import time;print(time.time())'); ms "$t0" "$t1"
python3 -c '
import json,sys
m=json.load(open(sys.argv[1]))["choices"][0]["message"]
calls=m.get("tool_calls") or []
if calls:
    print("   -> tool:", calls[0]["function"]["name"], calls[0]["function"]["arguments"])
else:
    print("   -> no tool call:", (m.get("content") or "")[:200])
' "$tmp/chat.json"
