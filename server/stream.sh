#!/bin/bash
# Reads go-librespot's PCM FIFO and serves a live MP3 stream over HTTP for the phone.
# go-librespot writes s16le/44100/stereo to the FIFO; ffmpeg encodes MP3 and serves
# it on :8000. -listen 1 serves one client; the loop re-arms on disconnect.
set -u
BASE="/home/solvor/nokia-spotify"
FIFO="$BASE/audio.fifo"
PORT="${1:-8000}"
BITRATE="${2:-128k}"

[ -p "$FIFO" ] || mkfifo "$FIFO"
echo "nokia-spotify stream: serving MP3 on http://0.0.0.0:$PORT/  (bitrate $BITRATE)"

while true; do
  ffmpeg -hide_banner -loglevel warning \
    -f s16le -ar 44100 -ac 2 -i "$FIFO" \
    -f mp3 -b:a "$BITRATE" -content_type audio/mpeg \
    -listen 1 "http://0.0.0.0:$PORT/" || true
  echo "[stream] client gone / ffmpeg exited; re-arming in 1s..."
  sleep 1
done
