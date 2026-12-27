# Reverse-Engineering the Nokia Asha 501 (RM-902)

**A black-box characterization of a locked 2013 feature phone — boot chain, flash
layout, SoC, and the secure-boot wall — using only safe, read-only access.**

*Project: nokia_mp3 · Date: 2026-12-10 · Status: research complete*

---

## 0. Executive summary

The goal was to replace the phone's OS with a custom one capable of running Spotify.
Over the course of this project we gained deep, documented access to the device and
reverse-engineered its boot architecture from scratch — but established, conclusively,
that **custom (unsigned) code cannot be booted on this handset.** The boot ROM enforces
ST-Ericsson **ISSW secure boot**, and the signing key required to pass it is not present
on the device and cannot be obtained.

What *was* achieved, entirely through safe read-only operations:

- Live, reproducible communication with the phone's boot ROM and flashing loader.
- Full recovery of the **flash partition map** (every partition, address, size).
- Identification of the **SoC** (ST-Ericsson application processor) from firmware internals.
- Reverse engineering of the loader's **USB command protocol and command servers**.
- A safe method to **dump the boot-chain and configuration partitions**.

**Verdict:** the device is cryptographically locked; booting a custom OS is not feasible
without a hardware/ROM exploit that does not publicly exist. The one untested avenue is
JTAG, which is most likely fused off on production hardware.

---

## 1. The device

| Property | Value |
|---|---|
| Model | Nokia Asha 501, Type **RM-902** (dual-SIM) |
| Platform | Nokia Asha software platform 1.x (Series 40 descendant, **not Android**) |
| CPU | single-core ARM, ~1 GHz |
| RAM / storage | 64 MB / 128 MB internal + microSD |
| Board code | 9857843 / 3ZX.4L, PCB date 1332 (wk 32, 2013) |
| USB (ROM mode) | VID 0x0421 / PID 0x0106, bcdDevice 0x0026 |

Device identifiers (IMEI, BT/WLAN IDs, keys) were recovered during the work but are
**redacted** from this report as they are personal to the unit.

---

## 2. Methodology & tooling

All phone access was **read-only**. No flash write, erase, reset, or unlock command was
ever issued. Tooling:

- `pyusb` + `libusb` for raw USB bulk transfer (Linux, udev rule binding the device to the
  `plugdev` group).
- A community starting point, `ppabis/nokia_rm902_base_info`, which drives the ROM and runs
  Nokia's signed RAM loaders to read identity/NPC data. We vetted its code (confirmed
  read-only) and reused its proven handshake.
- `capstone` for ARM/Thumb disassembly of the 207 KB flashing loader (`algorithm.bin`,
  extracted from Nokia Care Suite `XG223_v11_usbalg.fg`).
- Custom read-only probes (`probe_objects.py`, `probe_v2.py`, `probe_v3.py`) to enumerate
  named objects and test paging.

### Flash-mode entry
1. Unplug USB. 2. Hold power ~10 s (fully off). 3. Replug USB (stays off).
4. Short-press power once → device enumerates as `0421:0106` for a few seconds.
A battery-out reset clears a hung loader state.

---

## 3. The boot & flashing protocol

The boot ROM speaks a bulk-USB protocol (EP_OUT 0x02, EP_IN 0x83, 512-byte packets). The
documented handshake:

1. **Identity** query `00 00 09 20` → 81-byte reply (`05 01 15 …`).
2. **Secondary loader** uploaded to RAM (preamble `02 00 03 f0`, LE32 length, 22,976-byte
   body) → phone returns a 104-byte `HW_CONF` (magic `37 47 f4 58`).
3. **Algorithm loader** uploaded (207,440 bytes) → reports mode `00000001`, ACK'd.
4. Four **BEST 2.29 setup frames** (routing 0x11, opcodes 0x60/0x61).
5. Command servers are then live.

Both RAM loaders are **Nokia-signed**; the ROM runs them only because they pass signature
verification.

### Message framing
Request frames: `[BE32 length][type][routing][…][checksum][opcode][records…]`.
`checksum8(x) = 0xFF − (sum(x) & 0xFF)`. Records are `[tag][length][body]`.

---

## 4. Inside the flashing loader (`algorithm.bin`)

- **Load base:** `0x80000000` (SDRAM), solved by distinct-string pool voting.
- **Container format:** a TOC of 32-byte entries → `PRIMAPP`, `PASUBTOC` (main code), with
  nested sub-images (`X-LOADER`, `SWBL`, `SWBL1/2`) each carrying its own load address and a
  **signature/cert block** (`X9S`/`P3S`) — i.e. the loader itself is signed.
- **Capabilities** (from its own error strings): `FlashRead()`, `MmcRead`, flash-chip
  detection, partition TOC, erase/verify/write, 64-bit addressing.

### Command servers (reverse-engineered)
- **Control/status server @0x8001695c** — dispatches opcodes `0x65–0x79` (status, version,
  sub-commands); parses no addresses.
- **Flash-operation server @0x80019588** — a TLV processor: record tags `0x27/0x28` carry a
  big-endian **address/length**, a partition-name record selects the target, and operation
  tags select the action:
  - **`0x5d` = READ** → executor `0x800149b8 → 0x80013950`, media op at ops **+0x3c**, no verify.
  - **`0x5e` = WRITE** → executor `0x80013ec0`, media op at ops **+0x38**, followed by a
    read-back **verify loop** (the signature of write-then-verify).
- The media driver is reached through a **function-pointer vtable** (MMC driver @0x8000cfa4),
  i.e. a media-abstraction layer.

**Dispatch limitation:** the flash-op server's address appears *nowhere* in the image as a
pointer or branch target — its opcode is routed through a **relocatable handler table** fixed
up at load time. We identified *which operation reads*, but could not statically recover the
*exact opcode + record framing to invoke it* without risking an accidental write/erase.
Hence no address-based read was attempted on the phone.

---

## 5. What we extracted (safely)

The **named-object read** (opcode 0x62) — the same read the base tool uses for `NPC` — was
extended to enumerate more objects. Valid objects returned ~30 KB each:

- `NPC`, `CCC`, `HWC`, `R&D` — PMM/config (IMEI, keys, HW config).
- `MEMSET` — DRAM/memory-init code + strings (`NG_12w25`, `Loader_%s`).
- `LOADER` — 2nd-stage loader code (real ARM Thumb).
- `SWBL` — the **secondary boot loader, which embeds the flash TOC** (see §6).

**Ceiling of the safe read:** the selector byte does *not* page; and big signed code
partitions (`MCUSW`, the OS) return only their **signature certificate**, not the image.
The main OS binary is therefore not reachable without the (unresolved, risky) address-based
read.

---

## 6. Flash partition map

Recovered from the `SWBL` object's embedded TOC (entry = `[name:12][addr:4][size:4][pad:8]`):

| Partition  | Address     | Size        | Notes |
|------------|-------------|-------------|-------|
| HWC        | 0xfffe0000  | 0x400       | hw config (PMM) |
| SWBL       | 0xfffe0400  | 0x800       | secondary boot loader + TOC |
| NPC        | 0xfffe0c00  | 0x400       | PMM / identity / keys |
| CCC        | 0xfffe1000  | 0x400       | |
| R&D        | 0x07da0000  | 0x40000     | R&D cert area |
| SUSD       | 0x00000800  | 0x2cf8      | |
| MEMSET     | 0x00006e00  | 0x2ab0      | DRAM/memory init |
| PRIMAPP    | 0x0000a000  | 0x454c      | |
| LOADER     | 0x00024000  | 0x11b40     | 2nd-stage loader |
| PASUBTOC   | 0x0003f000  | 0x1000      | |
| PAPUBKEYS  | 0x00040000  | 0xdcde8     | **public** keys / certs |
| UPDAPP     | 0x00340000  | ~32 MB      | update agent |
| **MCUSW**  | 0x026a0000  | **~17.8 MB**| **main OS firmware** |
| PPM        | 0x037a0000  | ~73 MB      | content/apps pack |
| ISA-USER   | 0x04600000  | to end      | user data |

---

## 7. SoC identification

The phone's SoC is listed as "Unknown" by every public spec database. We identified it from
firmware internals — the `SWBL` code names its own hardware blocks:

`DENALI` (Denali DRAM controller), `CGU` (clock generation unit), `PMU`, `SCU` (ARM Snoop
Control Unit → multicore-class ARM), `L2CC` (L2 cache controller), `CS0/CS1/SDRAM`; plus the
boot-chain tags `X-LOADER`, `ISSW`, `RAP3` (RAPIDO modem).

→ **An ST-Ericsson application processor** with an ARM (Cortex-class) core, Denali DRAM
controller, and ISSW secure boot, paired with a RAPIDO-family modem.

---

## 8. The secure-boot wall & why custom code can't boot

1. The **boot ROM is mask ROM** (etched in silicon) — it cannot be erased or replaced, and it
   runs first on every power-up.
2. It enforces **ISSW secure boot**: every stage (`X-LOADER`, `SWBL`, the RAM loaders) must
   carry a valid **signature** (the `X9S`/`P3S` cert blocks we found).
3. Signatures use **asymmetric crypto**: the phone holds only the **public** key (the
   `PAPUBKEYS` partition) to *verify*. The **private** signing key lives only on Nokia's
   servers — it was never on the device, so it **cannot be dumped**, and it cannot be derived
   from the public key (factoring a modern RSA modulus is computationally infeasible).
4. Therefore unsigned code is rejected by the ROM before it executes.

### Avenues assessed
| Avenue | Result |
|---|---|
| Dump/extract the private key | **Impossible** — not on the device by design |
| Derive key from public key | **Infeasible** — RSA factoring |
| Public boot-ROM/loader exploit | **None exists** — nothing published in 12 years |
| Blind ROM-USB fuzzing | **Long odds** — no observability without a debugger |
| JTAG hardware takeover | **Untested, likely fused off** on production ST-Ericsson |

**Conclusion:** booting a custom OS on this specific handset is not feasible by any known
method. This was fundamentally determined by the secure-boot design and confirmed by every
subsequent finding.

---

## 9. If one wanted to push further (not recommended as a path to a result)

- **JTAG test** — locate the debug lines on the central gold test-point cluster, wire a probe
  (Pi Pico / FT2232H / JTAGulator), and scan for an IDCODE. Binary outcome; most likely the
  port is disabled. Only avenue that could bypass ROM secure boot.
- **Complete the OS dump** — recover the flash-op server's read opcode/framing (requires
  resolving the relocatable dispatch table) and read `MCUSW` via the confirmed `0x5d` read op,
  validated against known data first. Yields the OS binary for study — not a boot bypass.

Neither changes the secure-boot verdict.

---

## 10. What was accomplished

Starting from a locked phone with an "Unknown" chipset and no public documentation, this
project produced — with safe, read-only access only — a complete architectural
characterization: the USB boot protocol, the signed loader chain and container format, the
command servers and their read/write operations, the full flash partition map, and a positive
SoC identification. That is original reverse engineering of a device no community had
documented.

The one thing it could not produce is the only thing the end goal required: a way past the
silicon secure-boot signature check. There isn't one — and now we know that with evidence,
not assumption.

---

## Appendix — file inventory

| Path | Contents |
|---|---|
| `docs/findings.md` | running technical notes |
| `docs/partition_map.md` | partition map + SoC detail |
| `tools/base_info/` | vetted base tool + loaders (Nokia-signed) |
| `tools/base_info/probe_*.py` | read-only named-object probes |
| `tools/base_info/captures/` | raw captures (identity, PMM objects, boot partitions) |
| `hardware/99-nokia-rm902.rules` | udev rule (plugdev access) |
| `hardware/photos/` | board photographs |
