# Nokia Asha 501 (RM-902) — Flash partition map

Recovered 2026-12-10 by reading the **SWBL named object** (read-only, opcode 0x62)
from the running algorithm loader. The SWBL partition embeds the flash TOC.
Entry format: 32 bytes = [name:12][addr:4][size:4][pad:8].

| Partition  | Address     | Size        | Notes |
|------------|-------------|-------------|-------|
| HWC        | 0xfffe0000  | 0x400       | hw config (PMM region) |
| SWBL       | 0xfffe0400  | 0x800       | secondary boot loader + TOC |
| NPC        | 0xfffe0c00  | 0x400       | PMM / IMEI / keys |
| CCC        | 0xfffe1000  | 0x400       | |
| R&D        | 0x07da0000  | 0x40000     | R&D cert area |
| SUSD       | 0x00000800  | 0x2cf8      | |
| MEMSET     | 0x00006e00  | 0x2ab0      | DRAM/memory init (ST-E) |
| PRIMAPP    | 0x0000a000  | 0x454c      | |
| LOADER     | 0x00024000  | 0x11b40     | 2nd-stage loader (X-LOADER chain) |
| PASUBTOC   | 0x0003f000  | 0x1000      | |
| PAPUBKEYS  | 0x00040000  | 0xdcde8     | public keys / certs |
| UPDAPP     | 0x00340000  | 0x0209bd20  | ~32 MB update agent |
| **MCUSW**  | 0x026a0000  | 0x01100000  | **~17.8 MB — MAIN OS FIRMWARE** |
| PPM        | 0x037a0000  | 0x04600000  | ~73 MB content/apps pack |
| ISA-USER   | 0x04600000  | 0xffffffff  | user data (to end of eMMC) |

## SoC confirmation (hardware blocks named in SWBL code)
`DENALI` (Denali DRAM controller), `CGU` (clock gen unit), `PMU`, `SCU` (ARM Snoop
Control Unit → multicore-class ARM), `L2CC` (L2 cache controller), `CS0/CS1/SDRAM`.
→ **ST-Ericsson** application processor with an ARM (Cortex-class, SCU/L2CC) core,
Denali DRAM controller, ISSW secure boot. Matches the `ISSW`/`RAP3`/`X-LOADER` chain.

## Dump strategy
- Named-object read (opcode 0x62, SAFE/read-only) returns up to 120*255 = 30,600 B per
  object. Small partitions (SWBL, NPC, CCC, HWC, MEMSET, LOADER, PRIMAPP, PASUBTOC) come
  back complete; big ones (MCUSW, PPM, UPDAPP) return only their first ~30 KB.
- To get the FULL MCUSW (the OS) we need either: (a) a selector/offset on the named read
  (request has a trailing selector byte — test paging), or (b) the address-based flash
  read via the flash-op server (riskier: shares server with write/erase).
- Objects already captured complete this session: SWBL, LOADER, MEMSET, HWC, CCC, R&D, NPC,
  SUSD, PRIMAPP, PASUBTOC, PAPUBKEYS, UPDAPP(start).

## Named-object read — CEILING REACHED (probe v3, 2026-12-10)
- **Selector byte is NOT a page/offset.** LOADER sel=1 → 0 bytes, sel=2 → error frame.
  So big partitions can't be paged through the named read.
- **MCUSW named-read returns a signature/cert header, not OS code**: payload begins
  `a3959780 02000000 <32-byte hash> ...` then zeros — nearly identical to LOADER's cert
  header. For big SIGNED code partitions the loader returns the certificate, not the image.
- Conclusion: named-object read (opcode 0x62) gave everything it can — partition map,
  PMM/config objects, small boot/init code, and cert headers. **The MCUSW OS image
  (17.8 MB) and PPM are NOT reachable via named read.**

### To dump the OS (MCUSW) we must use the ADDRESS-BASED flash read
Via the flash-op server `0x80019588` (type 0x01, record tags 0x27/0x28 = addr/len,
partition-name record, op tags 0x5d/0x5e). RISK: this server also does write/erase/verify
(executor 0x80013ec0 has a verify loop → 0x5e looks write-flavored). Before sending ANY
address-based command we must positively identify the READ op (0x5d vs 0x5e) to avoid an
accidental write/erase. Safe validation plan: first read a small range we already know
(e.g. SWBL/MEMSET start) and compare bytes; only scale up once it matches.
