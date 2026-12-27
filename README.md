# Nokia Asha 501 → Spotify Player

**Can a 2013 feature phone play Spotify in 2026? This repo documents every angle we tried.**

Two approaches, documented honestly — what worked, what hit a wall, and exactly why.

---

## The phone

**Nokia Asha 501 (RM-902)** — a touchscreen feature phone from 2013. Single-core ARM ~1 GHz, 64 MB RAM, 128 MB internal storage, microSD. Runs Nokia's Asha Software Platform (a Series 40 descendant, **not Android**). Ships with Java ME (MIDP 2.0 / CLDC 1.1). No Play Store. No sideloading native code. Wi-Fi capable.

The goal: get Spotify audio playing on this phone.

---

## Approach A — Firmware reverse-engineering (Phase 1)

**Goal:** replace the OS with something that can run Spotify natively.

**Short answer:** not feasible. The phone has ST-Ericsson ISSW secure boot and Nokia's private signing key is not on the device. We documented everything we found anyway, because nobody had done it before.

### What we found

**USB boot protocol.** The phone has a hidden flash mode (power off → replug USB → short-press power). It enumerates as `VID 0421 / PID 0106` and speaks a raw USB bulk protocol (`EP_OUT 0x02 / EP_IN 0x83`, 512-byte packets). The boot ROM accepts two Nokia-signed RAM loaders (`secondary.bin` + `algorithm.bin`, extracted from Nokia Care Suite `XG223_v11_*.fg`), after which a command server is live.

Starting point: [`ppabis/nokia_rm902_base_info`](https://github.com/ppabis/nokia_rm902_base_info) — a working, read-only Python tool for this exact model that drives the ROM and reads identity/NPC data.

**SoC identified from firmware.** Every public spec sheet lists the Asha 501's chip as "Unknown." We recovered it from firmware strings inside the SWBL partition: `DENALI` (Denali DRAM controller), `ISSW` (ST-Ericsson Integrated Secure Software), `RAP3` (RAPIDO modem), `SCU`/`L2CC` (ARM Cortex-class core). **Platform: ST-Ericsson application processor with RAPIDO modem, ISSW secure boot.**

**Full flash partition map** (recovered from the SWBL object's embedded TOC):

| Partition | Address | Size | Notes |
|---|---|---|---|
| HWC | 0xfffe0000 | 0x400 | hardware config |
| SWBL | 0xfffe0400 | 0x800 | secondary bootloader + TOC |
| NPC | 0xfffe0c00 | 0x400 | identity, keys, IMEI |
| MEMSET | 0x00006e00 | 0x2ab0 | DRAM init |
| LOADER | 0x00024000 | 0x11b40 | 2nd-stage loader |
| PAPUBKEYS | 0x00040000 | 0xdcde8 | public key / certs |
| **MCUSW** | 0x026a0000 | ~17.8 MB | **main OS firmware** |
| PPM | 0x037a0000 | ~73 MB | apps/content pack |

**Loader reverse-engineered (capstone/ARM Thumb).** `algorithm.bin` is a 207 KB ARM/Thumb flashing agent loaded to `0x80000000`. We mapped two command servers:
- Control server `@0x8001695c` — handles opcodes `0x65–0x79` (status, version)
- Flash-operation server `@0x80019588` — TLV records with address (`tag 0x27`), length (`tag 0x28`), partition name, and operation: **`tag 0x5d` = READ**, `tag 0x5e` = WRITE (confirmed by write-then-verify loop in executor `0x80013ec0`).

**The wall.** The flash-op server's USB routing opcode goes through a relocatable handler table fixed up at load time — we could not statically recover the exact byte framing without risking a write command. So we stopped before attempting a live dump.

### Why custom code can't boot

1. The boot ROM is mask ROM — it runs first, always.
2. ISSW enforces a signature check on every boot stage.
3. The signing key (private) lives only on Nokia's servers — it was never on the device.
4. No public exploit for the ST-Ericsson ROM exists after 12 years.
5. JTAG is likely fused off on production units (untested — this is the only remaining avenue).

**Verdict: cryptographically locked. Custom OS is not feasible by any known method.**

---

## Approach B — J2ME MIDlet + home-server streaming (Phase 2)

**Goal:** keep the Asha OS, build a Java ME app that connects to a home server and plays a live Spotify MP3 stream.

The Asha 501 runs MIDP 2.0 / CLDC 1.1. It has Wi-Fi and JSR-135 (Mobile Media API). With a home server running Spotify (via [go-librespot](https://github.com/devgianlu/go-librespot)) and streaming MP3 over HTTP, the phone can in principle play it with the built-in media player.

### Architecture

```
Spotify app (phone/PC)
        │  Spotify Connect
        ▼
  go-librespot          ← Spotify Connect receiver on the home server
        │  PCM audio
        ▼
  PulseAudio null-sink ("spot")
        │  monitor source
        ▼
  ffmpeg                ← encodes to 128 kbps MP3 on the fly
        │  MP3 stream
        ▼
  stream_server.py      ← HTTP fan-out server, GET /stream.mp3
        │  HTTP/1.1
        ▼
  Nokia Asha 501        ← J2ME MIDlet plays the stream
```

### Building J2ME for Nokia Asha 501 — everything that bites you

This is the section most people searching will need. Nokia's JVM is strict in ways modern toolchains don't expect.

#### 1. Class file version must be 47 (Java 1.3)

The Asha 501's JVM rejects class files newer than version 47. Any class compiled with Java 8+ in default mode (version 52+) silently crashes — no error message, just an immediate black screen.

```bash
/usr/lib/jvm/java-8-openjdk-amd64/bin/javac \
  -source 1.3 -target 1.3 \
  -cp stubs_classes \
  -d build/classes \
  src/SpotifyStreamer.java
```

Verify: `javap -verbose build/classes/SpotifyStreamer.class | grep "major version"` → must print `47`.

#### 2. CLDC preverification is mandatory (this is the big one)

The Asha 501's JVM requires the CLDC **StackMap** attribute — a preverification step that Java 6+ replaced with **StackMapTable** (a different, incompatible attribute). Without preverification, any class with non-trivial control flow crashes at **class load time**, before `startApp()` is ever called.

Symptoms: the app opens, shows a loading screen for a second, then closes. No error. This looks identical to a class-version crash, which makes it very hard to diagnose.

**How to detect it:** strip everything down to a Hello World (trivial methods, no loops, no branches). If Hello World opens but your real app doesn't, it's preverification.

**Fix:** run ProGuard with `-microedition`. This regenerates CLDC-compatible StackMap attributes.

```bash
proguard \
  -injars dist/SpotifyStreamer.jar \
  -outjars dist/SpotifyStreamer_pv.jar \
  -libraryjars /usr/lib/jvm/java-8-openjdk-amd64/jre/lib/rt.jar \
  -libraryjars stubs_classes \
  -microedition \
  -dontshrink -dontoptimize -dontobfuscate \
  -keep "public class SpotifyStreamer"
```

Install ProGuard: `apt install proguard-cli`

#### 3. No anonymous inner classes

Anonymous `Runnable` lambdas (`new Thread(() -> { ... })`) produce `SpotifyStreamer$1.class`, `SpotifyStreamer$2.class`, etc. These inner classes get preverified separately and are linked at runtime. On the Asha 501, this linkage fails — the class loader crashes.

**Fix:** implement `Runnable`, `CommandListener`, and `PlayerListener` directly on the main MIDlet class. One `.class` file, no inner classes.

```java
public class SpotifyStreamer extends MIDlet
        implements CommandListener, PlayerListener, Runnable {
    // ...
    public void commandAction(Command c, Displayable d) {
        if (c == playCmd) { new Thread(this).start(); }  // 'this' implements Runnable
    }
    public void run() { startPlayer(); }
}
```

#### 4. MMAPI (JSR-135) is present but `Manager.createPlayer(url)` doesn't work

The good news: `javax.microedition.media.*` is available on the Asha 501. The bad news: Nokia's internal HTTP handler (invoked by `Manager.createPlayer("http://...")`) fails with `err 0 in socket::open`.

**Fix:** open the HTTP connection yourself with `Connector.open()`, then pass the `InputStream` to `Manager.createPlayer()`.

```java
HttpConnection httpConn = (HttpConnection) Connector.open(STREAM_URL);
httpConn.setRequestMethod(HttpConnection.GET);
int rc = httpConn.getResponseCode();
if (rc != HttpConnection.HTTP_OK) { /* handle error */ return; }
InputStream httpStream = httpConn.openInputStream();
player = Manager.createPlayer(httpStream, "audio/mpeg");
player.realize();
player.prefetch();
player.start();
```

You need compile-time stubs for `javax.microedition.io.HttpConnection`, `Connector`, etc. — Nokia's MIDP implementation provides these at runtime but they're not in the JDK.

#### 5. JAD file: MIDlet-Jar-Size must be exact

The phone verifies the JAR size against the `.jad` file. Any mismatch → install fails.

```
MIDlet-1: Spotify Player,,SpotifyStreamer
MIDlet-Jar-Size: 2794
MIDlet-Jar-URL: SpotifyStreamer.jar
MIDlet-Name: Spotify Player
MIDlet-Vendor: solvorlabs
MIDlet-Version: 1.0.0
MicroEdition-Configuration: CLDC-1.1
MicroEdition-Profile: MIDP-2.0
MIDlet-Permissions: javax.microedition.io.Connector.http,javax.microedition.io.Connector.socket
```

The `MIDlet-Permissions` line is required. Without it the phone's security manager blocks all network connections with error 65541.

#### 6. Installing without a web server

If you download the `.jad` over-the-air and the JAR URL is relative, the phone tries to fetch it from the same server and fails if the server isn't set up correctly. The easiest workaround: **copy the `.jar` directly to the SD card** and install it from the file manager. The `.jad` is only needed for OTA installs.

### Complete build script

```bash
JDK8=/usr/lib/jvm/java-8-openjdk-amd64/bin

# 1. Compile stubs (javax.microedition.io.*)
mkdir -p stubs_classes
$JDK8/javac -source 1.3 -target 1.3 \
  -d stubs_classes $(find stubs -name '*.java')

# 2. Compile MIDlet
mkdir -p build/classes
$JDK8/javac -source 1.3 -target 1.3 \
  -cp stubs_classes -d build/classes src/SpotifyStreamer.java

# 3. Package
$JDK8/jar cmf manifest_tmp/MANIFEST.MF dist/SpotifyStreamer.jar -C build/classes .

# 4. Preverify (CLDC StackMap — mandatory for Asha 501)
proguard \
  -injars dist/SpotifyStreamer.jar \
  -outjars dist/SpotifyStreamer_pv.jar \
  -libraryjars $JDK8/../jre/lib/rt.jar \
  -libraryjars stubs_classes \
  -microedition -dontshrink -dontoptimize -dontobfuscate \
  -keep "public class SpotifyStreamer"
cp dist/SpotifyStreamer_pv.jar dist/SpotifyStreamer.jar

# 5. Update JAD size
SIZE=$(wc -c < dist/SpotifyStreamer.jar)
sed -i "s/^MIDlet-Jar-Size:.*/MIDlet-Jar-Size: $SIZE/" dist/SpotifyStreamer.jad
```

### Server setup

The server side uses [go-librespot](https://github.com/devgianlu/go-librespot) as a Spotify Connect receiver. `server/stream_server.py` is a small HTTP fan-out server that runs `ffmpeg` to capture audio and encode it to MP3, broadcasting to all connected clients. `server/setup_env.sh` sets up a PulseAudio null-sink and starts everything.

**Current status of the server pipeline:** the MIDlet builds, installs, and runs. It connects to the HTTP server over Wi-Fi, makes a valid GET request, and the HTTP 200 response is sent. **Audio is not yet flowing end-to-end** — the PulseAudio null-sink monitor source delivers zero bytes to ffmpeg despite Spotify actively writing to the sink. This is an ongoing investigation (see `docs/findings.md` for the debug trail).

Specifically: `ffmpeg -f pulse -i spot.monitor` connects to the source (we see it enumerate the stream at 48 kHz) and reports encoding kilobytes of audio — but the output pipe and output files both show zero bytes. The working theory is an ffmpeg AVIO output buffer larger than the data produced in short test windows; a 10-second test producing zero bytes contradicts this. The PulseAudio null-sink monitor mechanism itself is the remaining suspect.

**Workaround being investigated:** `go-librespot` is configured with `audio_backend: pipe` and writes raw PCM to `audio.fifo`. Running `stream_server.py` with `NS_SOURCE=fifo` bypasses PulseAudio entirely and reads from that FIFO — this avoids the monitor issue.

### What is confirmed working

| Item | Status |
|---|---|
| MIDlet compiles (Java 1.3 / version 47) | ✅ |
| ProGuard preverification (CLDC StackMap) | ✅ |
| MIDlet installs and launches on Asha 501 | ✅ |
| MMAPI (JSR-135) present on device | ✅ |
| Wi-Fi network connection (`Connector.open`) | ✅ |
| HTTP GET to stream server | ✅ |
| go-librespot Spotify Connect registration | ✅ |
| PulseAudio null-sink set up | ✅ |
| stream_server.py HTTP fan-out | ✅ |
| **End-to-end audio playback on phone** | 🔧 in progress |

---

## Repo layout

```
midlet/
  src/SpotifyStreamer.java      ← J2ME MIDlet source
  stubs/                       ← javax.microedition.io compile-time stubs
  dist/SpotifyStreamer.jar      ← built + preverified JAR
  dist/SpotifyStreamer.jad      ← JAD descriptor

server/
  stream_server.py             ← HTTP MP3 fan-out server
  setup_env.sh                 ← PulseAudio null-sink + ffmpeg + go-librespot setup
  config.yml                   ← go-librespot configuration

docs/
  REPORT.md                    ← full firmware RE write-up
  findings.md                  ← running technical notes (both phases)
  partition_map.md             ← flash partition map

hardware/
  99-nokia-rm902.rules         ← udev rule for flash-mode USB access

tools/
  base_info/                   ← vetted read-only ROM communication tool
```

---

## If you want to continue from here

**On the J2ME side:** the MIDlet code is in `midlet/src/SpotifyStreamer.java`. The build process above is deterministic. The phone-specific gotchas are all documented in this README — preverification and the `Connector.open` pattern are the two things nobody documents anywhere else.

**On the server side:** the PulseAudio null-sink monitor delivering zero bytes is the open problem. Things to try:
1. `parec -r -d spot.monitor | wc -c` — test PulseAudio capture independently of ffmpeg.
2. `pactl list modules short` — check how the null-sink module was created.
3. Run `stream_server.py` with `NS_SOURCE=fifo` to bypass PulseAudio and read from go-librespot's raw PCM FIFO directly.
4. If FIFO works, ffmpeg's output buffering (`-write_xing 0 -id3v2_version 0 pipe:1`) may still need attention for real-time streaming.

**On the firmware RE side:** the flash-op server's read operation (`tag 0x5d`) is mapped. The remaining step is recovering the USB opcode that routes to it — either by resolving the relocatable handler table in `algorithm.bin` or by capturing a live Care Suite read session on Windows.

---

## References

- [`ppabis/nokia_rm902_base_info`](https://github.com/ppabis/nokia_rm902_base_info) — the read-only ROM communication tool that started Phase 1
- [`devgianlu/go-librespot`](https://github.com/devgianlu/go-librespot) — open-source Spotify Connect receiver used in Phase 2
- Nokia Care Suite / Nokia Software Recovery Tool — source of the signed loader files (`XG223_v11_*.fg`); not redistributed here
- MIDP 2.0 spec (JSR-118), CLDC 1.1 spec (JSR-139), MMAPI spec (JSR-135)
- ProGuard manual, `-microedition` flag

---

*If this helped you, or you pushed it further, open an issue — happy to hear what you found.*
