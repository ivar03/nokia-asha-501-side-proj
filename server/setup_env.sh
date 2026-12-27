#!/bin/bash
# Headless Spotify-capture environment for the Nokia bridge.
# Starts: user PulseAudio + null sink "spot", Xvfb :99, x11vnc (localhost),
# and the Spotify snap routed to the null sink. All detached (setsid) so they
# outlive this SSH command.
export XDG_RUNTIME_DIR="/run/user/$(id -u)"
export DISPLAY=:99
LOG="$HOME/nokia-spotify/logs"
mkdir -p "$LOG"

# 1. PulseAudio user daemon + null sink
if ! pactl info >/dev/null 2>&1; then
  pulseaudio --start --exit-idle-time=-1 --log-target=file:"$LOG/pulse.log" || true
  sleep 2
fi
if ! pactl list short sinks 2>/dev/null | grep -q "spot"; then
  pactl load-module module-null-sink sink_name=spot sink_properties=device.description=SpotSink
fi
pactl set-default-sink spot 2>/dev/null || true

# 2. Xvfb virtual display :99
if ! pgrep -f "Xvfb :99" >/dev/null; then
  setsid Xvfb :99 -screen 0 1280x800x24 >"$LOG/xvfb.log" 2>&1 </dev/null &
  sleep 2
fi

# 3. x11vnc bound to localhost (reach via SSH port-forward)
if ! pgrep -f "x11vnc.*:99" >/dev/null; then
  setsid x11vnc -display :99 -forever -shared -nopw -localhost -rfbport 5900 \
    >"$LOG/x11vnc.log" 2>&1 </dev/null &
  sleep 1
fi

# Clean up the abandoned librespot-path processes if present.
pkill -f go-librespot 2>/dev/null || true
pkill -f "audio.fifo" 2>/dev/null || true

# 4. Spotify snap on :99, audio to the (default) null sink.
# Match the real snap binary path, NOT the nokia-spotify project path.
if ! pgrep -f "usr/share/spotify/spotify" >/dev/null; then
  setsid env DISPLAY=:99 PULSE_SINK=spot snap run spotify >"$LOG/spotify.log" 2>&1 </dev/null &
  sleep 5
fi

echo "=== sinks ==="
pactl list short sinks 2>/dev/null
echo "=== procs ==="
pgrep -af "Xvfb :99" | head -1
pgrep -af "x11vnc" | head -1
pgrep -af "spotify" | head -2
echo ENV_READY
