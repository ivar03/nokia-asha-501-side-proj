# Nokia Asha 501 (RM-902) — Project Findings

Goal: reprogram this phone into a Spotify-capable MP3 player. Two tracks:
- **Option B** — keep the Asha OS, build a Java app + helper server that streams Spotify over Wi-Fi. Low risk, works in weeks.
- **Option C** — wipe and run our own code / dump + understand the firmware. Research project, may never boot. **Currently pursuing C.**

## The device (confirmed)
- Model **501**, Type **RM-902** (dual-SIM Asha 501). IMEI 357898052449028.
- Board code **9857843 / 3ZX.4L**, PCB date code **1332** (week 32, 2013).
- **CPU:** single-core ARM11, ~1 GHz (exact SoC part number still unknown — hidden under a soldered EMI can in the board center; spec sites leave it blank).
- **RAM** 64 MB, **internal storage** 128 MB, microSD (3.7 GB card present, FAT32).
- Display module shield marked `XLN38A008K`. Small IC near camera marked `M2361M1`.

## USB modes seen on this PC
- `0421:0684` — Nokia Suite mode (offers `/dev/ttyACM0`, "bad CDC descriptors")
- `0421:0683` — Mass Storage (exposes the microSD only)
- `0421:0106` rev `0026` — **FLASH / ROM mode** (see below) — entered from power-off + short power press, window lasts a few seconds
- `0421:0000` — normal OS boot

## KEY FINDING — low-level flash mode + prior art
GitHub: **`ppabis/nokia_rm902_base_info`** — a working, read-only Python tool for THIS exact phone (RM-902).

How it works:
- Phone enters flash mode as `0421:0106` rev `0026` (power off, short-press power; a few-second window).
- Talks raw USB **bulk** (pyusb): interface 0, `EP_OUT 0x02`, `EP_IN 0x83`, 512-byte packets. Not serial.
- The boot ROM accepts and **runs two vendor loaders from RAM**:
  - `secondary.bin` (22,976 bytes) — from Care Suite `XG223_v11_usb2nd.fg`
  - `algorithm.bin` (207,440 bytes) — from Care Suite `XG223_v11_usbalg.fg`
  - (`XG223` = the RM-902 firmware/data-package identifier.)
- Protocol details captured: identity request `00 00 09 20` → 81-byte reply starting `05 01 15`; secondary preamble `02 00 03 f0`; ack `00 00 00 01`; checksum8 = `0xff - (sum & 0xff)`; "BEST 2.29" setup frames; NPC object read (opcode 0x62/0xC6, tag 0x2b/0x2c).
- Reads: product code, IMEI1/IMEI2, BT & WLAN IDs, PAPUB key block, NPC. Read-only — does NOT flash/erase/unlock.
- The loader `.fg` files are NOT in the repo (licensing). Must be extracted from **Nokia Care Suite** / Nokia Software Recovery Tool, or the RM-902 firmware package.

### What this means for Option C
- GOOD: there IS a USB code-entry path the boot ROM honors, and a reproducible tool that drives it. We can likely **dump the full firmware** by driving the algorithm (flashing) loader → then reverse-engineer it to identify the SoC and all peripherals.
- WALL (unchanged): the ROM runs those loaders because they are **Nokia-signed**. Our own code won't be signed. To boot custom code we still need either a signature bypass / boot-ROM or loader vulnerability, or JTAG takeover. The firmware dump is the realistic near-term win; a custom OS remains uncertain.

## MILESTONE — live ROM comms confirmed on OUR unit (run2, 2026-12-10)
Ran `base_info` against our RM-902 in flash mode. Full success, read-only:
- identity 81B; secondary loader accepted (HW_CONF 104B returned); algorithm
  loader accepted (mode `00000001`, ACK); 4 setup frames; NPC object 30,604B.
- **IMEI1 357898052449028** matches the USB serial logged on plug-in → it's our unit.
- Captured: BT ID `3F:5A:AC:15:CC:2C`, WLAN ID `6F:B1:B1:15:CC:2C`, PAPUB key,
  key block 2, unit value, identifier block. Saved in `captures/run2/`.
- Udev: `uaccess` tag did NOT grant access on this box; `GROUP="plugdev"` does
  (user is in plugdev). Rule: `hardware/99-nokia-rm902.rules`.
- Flash-mode entry: unplug USB → hold power ~10s → replug (stays off) → short-press
  power once. Window a few seconds; tool polls, so retries are easy.

### Firmware structure revealed (strings in npc-response.bin)
`@TOC`, `@SWBL1`, `SWBL`, `SWBL2`, `PRIMAP`, `LOADER`, `NPC0`, `R&D`, `MEMSET`,
product-ish code `059T1N00`. This is the standard Nokia TOC/SWBL flash layout —
the map we'll follow for a dump. SoC part number NOT in these reads (ASIC/ROM IDs
are numeric in the identity reply; name will come from reversing the loader or dump).

## algorithm.bin internals (recon, run 2026-12-10)
- Raw ARM/Thumb flashing agent, 0x32a50 bytes. TOC format = 16B name slot + dwords.
  - header dwords: 0x200, 0x26c4
  - `PRIMAPP`  file off 0x3000 size 0x4060
  - `PASUBTOC`/`ALG` code blob file off **0x9000** size 0x29a4c (runs to EOF) ← the code
  - `BOOT_MEDIA3` present (boot media selector)
  - `X9S`/`P3S` @0x284: high-entropy = **signature/cert blocks → loader is SIGNED**
- Confirmed capabilities (from its own error strings): `FlashRead()`, `MmcRead`,
  flash-chip detect, partition TOC read, erase/verify/write, 64-bit addressing.
- Platform fingerprints: `X-LOADER`, `RAP3`, `SWBL1/2`, `RAPIDO`-style chain.
- Tooling: capstone 5.0.7 in the venv (no ghidra/r2/binwalk/arm-objdump installed).
- **Load addresses = 0x80000000 SDRAM region** (not 0xe320xxxx — that was a false hit).
  From nested headers (tag @file_off → dword at +0x10 = load addr):
  - `SWBL`     @0x12024 → **0x80004000** (size 0x58b)
  - inner `PASUBTOC` @0x126f0 → 0x80030334
  - inner `PASUBTOC` @0x131d8 → 0x80300004
  - `SWBL1` @0x154e0 begins with ARM `e28fc0fd e12fff1c` (ADD r12,pc; BX r12)
- Container is nested: PRIMAPP + outer PASUBTOC(ALG) wraps sub-images X-LOADER / SWBL /
  SWBL1 / SWBL2, each with its own tag+loadaddr+size header, mixed ARM & Thumb.
- Finding the USB flash-READ opcode needs: (1) unpack nested container → each code
  sub-block + its load addr, (2) disassemble the ALG USB command server, (3) locate the
  handler that calls FlashRead/MmcRead and its request framing. Base-independent dispatch
  scan (cmp-imm clusters) from file 0 found nothing — must disassemble sub-blocks at
  correct bases. capstone 5.0.7 ready.

### Container format (decoded)
Top-level TOC = 32-byte entries from 0x10: [4B flags][12B name][4B file-offset][4B size][8B pad].
- `PRIMAPP`  file 0x3000 size 0x4060
- `PASUBTOC` file 0x9000 size 0x29a4c  ← main ALG code container (to EOF)
Inside PASUBTOC: sub-image descriptors name+subname+loadaddr+size, e.g.
`SWBL`/`RAP3` → load 0x80004000 size 0x58b; a descriptor table lists
`X-LOADER`,`ISSW`,`TOC`,`SWBL`,`SWBL1`,`SWBL2` with loads ~0x80030000/0x80300000.
Real Thumb code visible from ~0x15450; ARM→Thumb trampoline `fdc0 8fe2 1cff 2fe1`
(`ADD r12,pc; BX r12`) at 0x154f0.

### Platform NAILED: ST-Ericsson secure-boot
`ISSW` = "Integrated Secure Software" (ST-Ericsson/TI secure-world header magic).
`RAP3` = RAPIDO modem. `X-LOADER` 2nd-stage. So the Asha 501 is an **ST-Ericsson**
platform with ISSW secure boot — consistent with the signed loader (X9S/P3S certs).

### Shortcuts exhausted
- No public Nokia FPS/BEST flash-READ opcode doc (forum logs show flow, not bytes).
- base_info author (ppabis) has no broader analysis repo; `analysis/prepare.py` 404s.
→ The flash-read command must be recovered by us: static RE of the ALG server, OR
dynamic capture of Care Suite/BEST doing a read, OR careful live protocol probing.

### Strategic read
- A full firmware DUMP looks feasible (read primitives exist; just need the USB read
  opcode) and is read-only / brick-safe.
- Booting our OWN OS still faces the signature wall (loader is signed; ROM checks it).
  Options remain: a vuln in the ROM or in a signed loader, or JTAG — all unproven.

## Static RE progress (2026-12-10, session 1)
- **Load base = 0x80000000** (VA = file_off + 0x80000000), solved by distinct-string pool voting.
- Image is **Thumb-2**; most strings referenced via opaque trace descriptors (NOT literal
  pools or movw/movt), so string-xref to locate functions mostly fails. Only 9/170 ERROR
  strings are pool-referenced.
- **Found a command dispatcher @0x8001695c**: reads opcode at message struct offset +2
  (`ldrsh r1,[r0,#2]`), payload ptr at +8. Opcode→worker map:
  - 0x02→0x80015a42, 0x65→0x800165dc, 0x66/0x67→0x800163dc,
  - 0x68→0x8001666c, 0x6c→0x80016696, 0x6d→0x800166ba, 0x6e→0x80016708,
  - 0x74→0x80016724, 0x75→0x80016754; default→error reporter 0x80016280.
  (These continue the 0x60/0x61/0x62 setup/NPC family. 15 dispatcher-like funcs exist total.)
- **Blocker:** recursive call-tree from these handlers (depth 4) does NOT reach FlashRead/
  MmcRead. The flash/MMC driver lives in a **separate sub-image** (`FlashRead` string is in
  the inner block declaring load **0x80300004**, MmcRead in main image @0x8000c7c8). Its
  strings aren't pool/movw-movt referenced either → connecting a USB opcode to FlashRead
  needs multi-image tracing + resolving each sub-image base. This is a multi-session grind.

## Static RE progress (session 2) — flash-operation server located
The 0x65–0x79 dispatcher (0x8001695c) turned out to be a **control/status server**
(workers parse sub-codes, send status; NO address/length). Not the flash path.

**The flash/partition operation server = `0x80019588`** (a REV/big-endian TLV processor):
- Request: type byte at [msg+1]==1, then a loop over TLV records (count at [+1], each
  record = tag + len + body). Record iterator also at sibling `0x8001976a`
  (tags seen: 0x12,0x13,0x19,0x3c,0x56).
- **Record tag 0x27/0x28** → reads a field then `rev` (big-endian) = **address / length**
  (stored sp+0x10 / sp+0x4). Confirms 64-bit `ddwAddress` handling.
- Matches **partition NAMES** via strcmp-like `blx 0x80025534` against several name ptrs.
- **Operation tags 0x5d / 0x5e**: 0x5e path loads [r5+8]/[r5+0xc] (addr/len pair) and
  calls executor **`0x80013ec0`** (args incl media id, addr, len, struct r5). 0x5d path
  calls 0x80013ec0 variant too.
- Helpers: `0x80011d9a`/`0x80011d8e` = read 4/2 bytes from record; `0x800255d4` = fetch
  BE32 (blx, likely in sub-image); `0x80014908/0x80014980/0x80014a0c/0x80014adc` = record
  obj mgmt; `0x800149b8`/`0x80013ec0` = execute op.
- Executor `0x80013ec0`: real body at 0x80013fb4+ (jumps past a literal pool). Not yet
  confirmed read-vs-write direction — NEXT.
- Server `0x80019588` is NOT registered as a plain thumb-bit pointer (0x80019589 absent as
  a dword) → dispatched via a bigger table/switch or computed — finding the opcode/routing
  that selects it is NEXT.

### TODO next session (precise)
1. Disassemble executor `0x80013ec0` from 0x80013fb4 → confirm it READS media and whether
   tag 0x5e=read vs 0x5d=write (look for a reply-with-data vs consume-data).
2. Find dispatch to `0x80019588`: search for the server/opcode table (maybe stored as
   file-relative or via `0x80019588` without thumb bit, or an index switch). Get the USB
   opcode+routing that reaches it.
3. Decode exact record framing for a READ (tags for addr=0x27?, len=0x28?, op=0x5e?,
   partition-name record) → reconstruct the request bytes.
4. Cross-check against base_info's known framing (type 0x01, routing 0x11) and build a
   read-only dump request; validate on the live phone (safe: read only).

## Static RE progress (session 2 cont.) — reached the media-driver layer
- Executor `0x80013ec0`: calls media op via **function pointer at (handle+0x80)+0x38**
  (`ldr r4,[r0,#0x38]; blx r4`), then a **verify loop** (byte-compare) → this path is
  write/verify-flavored; READ is a sibling op in the same driver.
- **MMC driver vtable @0x8000cfa4** (14 entries, +0x00..+0x34), all pointing into
  0x8000cxxx next to the `MmcRead failed` string (0x8000c7c8). MmcRead is one of:
  [+00]c392 [+04]cc34 [+08]cbc4 [+0c]cb9a [+10]c4ba [+14]cb82 [+18]ca82 [+1c]c368
  [+20]c5f4 [+24]c590 [+28]ea58 [+2c]c400 [+30]c36c [+34]c2d2  (second vtable @0x8000abf0).
- **WALL confirmed:** this loader routes ALL trace strings through an opaque descriptor
  table — NOT literal pools, movw/movt, or ADR. So functions can't be labeled by their
  error strings; each must be identified by behavior (args/loops). The dispatch to the
  flash server is likewise indirect (vtables/nested structs, multi sub-image).

### Honest assessment
Full command path is MAPPED structurally: control server (0x1695c) + flash-op TLV server
(0x80019588: addr/len tags 0x27/0x28, partition-name match, op tags 0x5d/0x5e) + executor
(0x80013ec0) + media vtable (0x8000cfa4). But pinning the EXACT read opcode+framing and a
validated dump via pure static is slow — the trace abstraction blocks the usual shortcuts,
so it's several more deep sessions. We now understand the protocol structure well enough
that **guided live-probing** (construct read requests from the known TLV structure, test on
the live phone, read-only) is likely the faster path to an actual dump. Avoid write/erase
op tags during probing.

### Decision pending: static grind vs dynamic
Static RE is deeper than hoped (opaque trace, multi-image). Faster alternatives now look
better value: (B) capture a real Care Suite "read flash" over USB (needs Windows), or
(C) careful live protocol probing on the phone using the mapped dispatcher (brick-risk
accepted). Tools: `scratchpad/re*.py` hold the analysis; capstone in venv.

## Next steps (Option C, in priority order)
1. **Reverse-engineer `loaders/algorithm.bin`** (207KB ARM) to find its flash/memory
   READ command → the key to a full firmware dump. Also likely reveals the ASIC.
2. Research the Nokia "BEST"/Care Suite flash protocol for a documented READ opcode
   (faster than pure RE if docs/other tools exist).
3. Implement a read-only dump script (new, separate from base_info) and pull all of
   flash → firmware image.
4. Reverse the firmware image: identify SoC, memory map, peripherals (WiFi/BT/display/
   audio/SD), and the signature-check boundary.
5. ONLY THEN assess whether custom code can boot (signature bypass / loader or ROM
   vuln / JTAG). Writing/erasing is the brick-risk zone — user accepts it.

## Open questions
- Exact SoC part number (firmware dump or EMI-shield removal will answer).
- Does the algorithm loader expose raw flash READ (for a full dump)? — inspect protocol once running.
- JTAG test points on the board — not yet mapped.
