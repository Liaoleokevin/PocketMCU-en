# PocketMCU

**An Android app for developing microcontrollers from a phone**: plug the board into the phone with an OTG cable, write code, compile with one tap, flash with one tap, and watch the serial output — no PC required.

Current version: **4.1.3** (versionCode 50, minSdk 26 / Android 8.0+, targetSdk 28 by design)
Languages: **中文 / English** — switch in the ☰ drawer footer; the app restarts and remembers your choice.

---

## What it is

PocketMCU runs a real `arduino-cli` + official Arduino cores + GCC toolchain on the phone: a bundled `proot` executes an Ubuntu 22.04 arm64 userland; since 4.1.3 the complete ESP32 offline runtime is bundled in the APK (no first-compile download), while the STM32 base environment is downloaded on first compile. **Every flashing protocol is implemented in pure Java** — Cortex-M SWD debug-register access plus ST Flash algorithms, and the ESP32 serial ROM Bootloader — so no desktop tools are needed.

The primary target is the **Lanqiao Cup CT117E-M4 (STM32G431RBT6)** board, alongside generic **STM32** and **ESP32** series toolkits.

| Board series | Compile | Flash |
|---|---|---|
| Lanqiao Cup CT117E-M4 (STM32G431RBT6) | arduino-cli + STM32 core 2.12.0 + arm-none-eabi-gcc 14.2.1 (24 MHz HSE, 128 KB Flash / 32 KB RAM) | on-board CMSIS-DAP (DAPLink) → SWD, ST Flash algorithm (FLM) |
| STM32 series (CMSIS-DAP, auto chip detect) | same (FQBN picked from the detected chip) | CMSIS-DAP SWD, register-level Flash driver (F0/F1/F3/F4/G0/G4/L0/L1; F7 identify-only) |
| ESP32 series (ESP32 / S2 / S3 / C3 / C6) | arduino-esp32 3.3.13 (offline runtime bundled in the APK since 4.1.3; extracted locally on first compile, no download) | USB serial ROM Bootloader (esptool protocol, multi-image offsets from flash_args) |

---

## Features in 4.1.3

| Module | Description |
|---|---|
| Editor | WebView + CodeMirror 5: C/C++ highlight, bracket match/auto-close, active line, line numbers, autosave; draggable editor/output divider (height remembered) |
| Files & folder sketches | File drawer; folder sketches with multiple `.ino` / `.h` / `.cpp` are **merged as a whole folder** so every file's `setup()/loop()` runs; compiling and flashing apply to the whole folder |
| Auto board detection | Reads `DBGMCU_IDCODE` / chip ID over SWD, or interrogates the chip over USB serial using the esptool protocol, then routes to the right series toolkit |
| Pre-flight checks | ✓ / ⚠ / ✗ items in the output panel; a failed check only warns and **never erases or writes** |
| Build stats | Firmware Flash/RAM usage, compile time, average CPU load / peak memory, per-phase timings; `--jobs 3`; persistent `--build-path` incremental builds (seconds after edits) |
| Crystal detect & switch | During board detection the app measures whether the external 24 MHz HSE crystal starts (HSERDY via SWD). The crystal button stays grey until detection succeeds; then 7 clock presets (HSI/HSE at 170 / 80 / 48 / 24 / 16 MHz) are available. Picking one **auto-creates a folder sketch** containing `clock_config.ino` (`extern "C" SystemClock_Config()`) plus a main file; drop your own files into that folder |
| Image to code | Pick an image → resized to 160×120 RGB565 → generates a CT117E-M4 LCD `.ino` (scaled 2× to fill the 320×240 panel); localized comment templates for zh/en |
| Faster flashing | ESP32: tries `CHANGE_BAUDRATE` to 921600 bps (falls back to 115200); SWD: boosts clock 1 MHz → 4 MHz when possible, batch write + batch read-back verify |
| Serial monitor | 9600–115200 baud, live output |
| Bilingual UI | Static UI strings, logs, dialogs and generated-file comments are localized (612 Java strings + 148 frontend strings; missing entries fall back to Chinese) |
| Sample sketches | ESP32 blink and CT117E-M4 LED samples written on first launch; `firmware/` ships LED, LCD CPU-info and HSE 170 MHz override examples |
| Crash log | Uncaught exceptions go to `crash.log`, viewable after restart |

---

## Quick start (CT117E-M4)

1. Download `PocketMCU-4.1.3.apk` from [Releases](https://github.com/Liaoleokevin/PocketMCU-en/releases) (~523 MB; Android 8.0+, USB Host / OTG required; the ESP32 runtime is bundled, so no download is needed for ESP32; STM32 base environment downloads ~113 MB on first use, Wi-Fi recommended).
2. Connect the board's **flash port (CN2, DAPLink side)** to the phone with a Type-C **data** cable; ensure jumpers **J6 (SWCLK) / J7 (NRST) / J8 (SWDIO)** are fitted; allow the USB device prompt.
3. Choose **Lanqiao Cup CT117E-M4 (STM32G431RBT6)** in the board dropdown (or tap Detect after plugging in), then write code or paste `firmware/led_blink.ino`.
4. Tap **Compile**: for ESP32 the first build extracts the bundled 2.4 GB runtime locally (no download); for STM32 it downloads the userland (~34 MB) and toolchain (~79 MB); later builds are incremental and report Flash/RAM usage.
5. Tap **Flash**: detect → SWD connect → load Flash algorithm to SRAM → erase → program → read-back verify → reset & run.

Step-by-step instructions and FAQ: [docs/USAGE.md](docs/USAGE.md). Hardware, pin map, toolchain and flash parameters: [docs/CONFIGURATION.md](docs/CONFIGURATION.md). Version history and known issues: [docs/CHANGELOG.md](docs/CHANGELOG.md). Word documents: `docs/PocketMCU-User-Manual.docx` and `docs/PocketMCU-Software-Introduction.docx`.

---

## Repository layout

```
.
├── README.md
├── LICENSE                       # MIT for this project; third-party notices below
├── .gitignore
├── docs/                         # USAGE / CONFIGURATION / CHANGELOG + Word manual & intro
├── firmware/                     # CT117E-M4 sample sketches
│   ├── led_blink.ino
│   ├── lcd_cpu_info.ino
│   └── clock_hse_170m.ino
└── PocketMCU/                    # Android project (Gradle 7.6.4 / AGP 7.4.2 / Java 11)
    └── app/src/
        ├── main/java/com/pocketmcu/
        │   ├── MainActivity.java          WebView shell + JS bridge + USB perms + serial monitor
        │   ├── series/                    per-series toolkits (ct117e / stm32 / esp32) + router
        │   ├── swd/                       CMSIS-DAP v1, SWD, G431 FLM flasher, generic STM32 flasher, chip catalog
        │   ├── flash/                     ESP32 serial ROM flasher + serial transport + board targets
        │   ├── toolchain/                 proot + arduino-cli pipeline + resource monitor
        │   ├── diag/                      board detection + pre-flight checks
        │   ├── clock/                     crystal clock presets + SystemClock_Config generator
        │   ├── compiler/                  Intel HEX / compile exception
        │   ├── usb/                       USB serial adapter
        │   └── i18n/                      I18n.t() runtime translation + EnCatalog
        ├── main/assets/                   www (UI/CodeMirror), proot, flm, image templates
        └── test/java/com/pocketmcu/       22 unit tests
```

---

## Building from source

Requirements: **JDK 17**, **Android SDK Platform 33**, **Build-Tools 33.0.2**, **Gradle 7.6.4**.

```bash
export JAVA_HOME=/path/to/jdk17
export ANDROID_HOME=/path/to/android-sdk
cd PocketMCU
gradle --no-daemon testDebugUnitTest   # 22 unit tests
gradle --no-daemon assembleDebug
```

Release signing (optional; falls back to debug signing when unset):

```bash
export POCKETMCU_KEYSTORE=/path/to/your.jks
export POCKETMCU_KEYSTORE_PASSWORD=...
export POCKETMCU_KEY_ALIAS=...
export POCKETMCU_KEY_PASSWORD=...
gradle --no-daemon assembleRelease     # → app/build/outputs/apk/release/app-release.apk (~523 MB)
```

> Build note: the ESP32 offline runtime `esp32env.tar.xz` (~499 MB) exceeds GitHub's 100 MB per-file limit and is not committed; the Gradle task `fetchEsp32Env` downloads it from CDN into `app/src/main/assets/esp32env.tar.xz` before building (skipped if present). The portable Python archive `python3.tar.xz` is included in the repository.
>
> No keystore, password or local SDK path is shipped. The remote environment bundles are referenced by `ProotCompiler.ROOTFS_URL`, `ARDUINO15_URL` and `PYTHON_URL`; re-host them and update those constants for long-term public hosting.

---

## Verified / known issues (honest status)

| Item | Status |
|---|---|
| STM32 on-device compile (proot + arduino-cli + STM32 core 2.12.0) | ✅ Verified on real hardware |
| CT117E-M4 SWD flashing (erase → program → verify → reset & run) | ✅ Verified on real hardware (direct-power operation verified too) |
| Multi-`.ino` folder sketch merged build | ✅ Implemented, covered by unit tests; verified as real projects are compiled |
| Image to code (CT117E LCD) | ✅ Generated sketch works (160×120 RGB565 scaled 2×); orientation can be adjusted with `IMG_FLIP_H/V` |
| Crystal detect (HSERDY) + 7 clock presets | ⚠️ Implemented; config code passes syntax check and unit tests — **HSE reading and actual clocks not verified on hardware** |
| Bilingual switch (4.1.0) | ⚠️ Builds; **switching and English layout not verified on a device** (if auto-restart is blocked, reopen the app manually) |
| ESP32 series (compile + 921600 flashing) | ⚠️ Implemented, protocol unit tests pass; not verified on a real ESP32 board |
| Generic STM32 series (register-level flashing) | ⚠️ Implemented, unit tests pass; not verified on real boards |
| Direct-power port (USB DEVICE) | Remove jumper **J7 (NRST)** (and J6/J8 if needed) before switching; otherwise the unpowered DAPLink holds the MCU in reset |
| Known limitations | No online library manager (drop libraries as `.h/.cpp` into the sketch folder); no ST-Link / DFU / RDP unlock; F7 is identify-only |

---

## Third-party components and licenses

- This project's own code: **MIT** (see `LICENSE`).
- Bundled or downloaded components keep their own licenses: **proot** (GPL-2.0), **Ubuntu 22.04 arm64 rootfs**, **arduino-cli** (GPL-3.0), **STMicroelectronics STM32 Arduino core** (LGPL-2.1 etc.), **xpack arm-none-eabi-gcc** (GPL-3.0 etc.), **espressif arduino-esp32 core and toolchains**, **portable Python 3.11** (PSF), **stm32g4xx_128.bin** (ST Flash algorithm, for STM32 devices only), **CodeMirror 5** (MIT), **usb-serial-for-android** (LGPL-2.1), **Apache Commons Compress** (Apache-2.0), **XZ for Java** (Public Domain).
- Protocol flows reference public open-source implementations (esptool, pyOCD, Emirfs/mobile-stm32-programmer) under their respective licenses.

> Trademarks: Arduino, ESP8266, ESP32, STMicroelectronics and Lanqiao Cup / CT117E-M4 belong to their respective owners and are referenced for compatibility only. This is a personal learning/verification project, not an official product.