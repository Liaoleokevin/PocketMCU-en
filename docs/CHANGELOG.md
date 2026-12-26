# Changelog and Known Issues

## Version milestones

| Version | Highlights |
|---|---|
| 1.0.0 | First release: pure-Java AVR compiler PocketC + pure-Java flashers (STK500v1 / AVR109 / ESP ROM) + WebView editor |
| 2.0.x | Route B: proot + Ubuntu 22.04 arm64 + arduino-cli 1.6.1 + STM32 core 2.12.0 + GCC 14.2.1; bottom-sheet UI; compile stats; CT117E-M4 (STM32G431RBT6) support |
| 2.1.0 | Automatic board detection; pre-compile / pre-flash self-checks folded into detection |
| 3.0.0–3.0.8 | Compile stats (Flash/RAM, CPU/memory peaks, phase timings); draggable output panel; `--jobs 3`; persistent `--build-path` incremental builds; `DAP_Connect` response parsing fix; crash log `crash.log` |
| 3.0.9–3.2.1 | SWD debugging period: persistent HID reader thread, connect-under-reset, SWD clock downshift, SRAM algorithm self-test and batch calibration (this board: readSkew 0 / writeBatch 8) |
| 3.2.2 | Disassembled `stm32g4xx_128.bin`, fixed `STATIC_BASE` (0x20006F54 → 0x20006F50) → first end-to-end flash on hardware (erase → program → verify → reset) |
| 3.2.3 | LOCKUP fix (`VC_CORERESET` while reset is held, confirm `S_HALT=1` before release; `releaseDebug()` + `SYSRESETREQ` at the end; LOCKUP diagnostics and one automatic retry); direct-power operation verified |
| 3.3.x | Folder sketches (multi-`.ino` merged build); board auto-detection and check flow refinements (unsupported boards only warn, never erase); UI and output panel tweaks |
| 4.0.0 | Single APK with three series toolkits routed by board (`series/`): `ct117e` (G431 dedicated FLM), `stm32` (CMSIS-DAP auto-detect, register-level flasher for F0/F1/F3/F4/G0/G4/L0/L1), `esp32` (arduino-esp32 3.3.13 + serial ROM Bootloader multi-image flashing); legacy AVR compiler/flasher removed |
| 4.0.1 | Fixed `importFile` JS bridge argument error |
| 4.0.2 | Faster flashing: ESP32 tries 921600 bps; SWD clock 1 MHz→4 MHz boost; batched read-back verify; wait-bit optimisation |
| 4.0.3 | Added "Image to code · LCD" (160×120 RGB565, scaled 2× to fill the panel) |
| 4.0.4 | Fixed SWD batch-write out-of-bounds (`SwdTarget.calibrate` scratch buffer raised to 12 words + double length clamp in `rawWrite`) |
| 4.0.5 | Drawer footer buttons switched to full-width vertical layout |
| 4.0.6 | Crystal detection (HSERDY measured over SWD) + crystal switching: button grey until detected; 7 clock presets; picking one auto-creates a folder sketch (`clock_config.ino` + main file); automatic HSI fallback when HSE fails |
| 4.1.0 | Chinese/English bilingual UI: `I18n.t()` runtime translation + 612-entry `EnCatalog` + frontend `L10n`/`EN_TEXT` (148 entries); language button in the drawer footer with automatic restart; `image_sketch_en.tpl` English template |
| 4.1.1 | Fixed `arduino-cli.yaml` writing an empty `network.proxy`, which made every index/download fail with `proxyconnect tcp: dial tcp :0: connect: connection refused`; old configs are rewritten automatically |
| 4.1.2 | Seed minimal `package_index.json` / `library_index.json` placeholders so a DNS-hijacked `downloads.arduino.cc` no longer aborts; index update no longer fails when the official index is unreachable but the ESP32 index succeeded |
| 4.1.3 | Bundled complete ESP32 offline runtime in the APK: arduino-esp32 3.3.13, arm64 `esp-x32` / `esp-rv32`, `esptool 5.3.1`, `mklittlefs` / `mkspiffs` / `openocd` / `dfu-util`, prebuilt libs for ESP32/S2/S3/C3/C6 and portable Python 3.11; first compile extracts 2.4 GB locally with no download, cleans stale partial installs, and updates the free-space preflight to ~3.5 GB |

## New examples (`firmware/`)

| File | Content | Verification |
|---|---|---|
| `led_blink.ino` | Register-level: all LEDs on 0.8 s at boot → 300 ms blink; hold B1 to keep all on | Verified on hardware |
| `lcd_cpu_info.ino` | 8080 parallel bus + automatic uC8230/ILI9325 detection + 16×24 font, shows CPU/chip info | Text confirmed on a real LCD |
| `clock_hse_170m.ino` | External 24 MHz HSE → PLL → 170 MHz `SystemClock_Config()` override (falls back to HSI) | Syntax check passed; runtime behaviour falls under the not-yet-verified crystal switching item |

## Known issues / not yet verified on hardware

1. Crystal detection (HSERDY measurement) and actual operation of the clock presets (170/80/48/24/16 MHz) have not been verified on hardware.
2. The automatic process restart after a language switch may be blocked on some ROMs; the English layout has not been fully verified.
3. ESP32 series compile + 921600 flashing and the generic STM32 series flasher have not been verified on real boards (protocol unit tests pass).
4. No online library manager: third-party libraries must be placed in the sketch folder as `.h/.cpp`.
5. CMSIS-DAP only; no ST-Link / DFU / RDP unlock; STM32F7 is identify-only.
6. Remote bundles are currently hosted on CDN short links (`ProotCompiler.ROOTFS_URL` / `ARDUINO15_URL` / `PYTHON_URL`); re-host them for long-term public distribution.

## When reporting an issue, please include

- Phone model, Android version, PocketMCU version
- Board series/model (SWD chip model or ESP32 model)
- Full output panel log and `crash.log` where relevant
- Whether it is reproducible and the steps