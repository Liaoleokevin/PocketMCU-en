# PocketMCU Configuration Reference

Release: **4.1.3** (versionCode 50) · applicationId `com.pocketmcu`
This document lists hardware, pin map, phone requirements, toolchain versions, flash parameters, clock presets, build environment, repository files and third-party licenses.

---

## 1. Hardware bill of materials

### 1.1 Required

| # | Item | Spec / notes |
|---|---|---|
| 1 | Development board | Guoxin Changtian **CT117E-M4** (MCU **STM32G431RBT6**, LQFP64, Cortex-M4F 170 MHz, 128 KB Flash / 32 KB SRAM, 24 MHz HSE passive crystal; on-board CMSIS-DAP/DAPLink debugger; 2.4" 240×320 TFT LCD; 8 LEDs; 4 buttons; USB-UART) |
| 2 | Phone | Android **8.0+ (API 26+)** with **USB Host / OTG**; 4+ cores recommended; reserve ≥ 900 MB for STM32 builds, ≥ 3.5 GB for ESP32 first use |
| 3 | Cable | Type-C **data** cable (charge-only cables do not work); OTG adapter needed for micro-USB phones |
| 4 | Jumpers | On-board **J6 / J7 / J8** (SWCLK / NRST / SWDIO to the debugger); the debugger is unavailable if any is missing |

### 1.2 Optional

| Item | Purpose |
|---|---|
| USB direct-power cable (board USB DEVICE port) | Power only; **remove J7 (ideally also J6/J8) before switching**, otherwise the unpowered DAPLink pulls NRST low and the MCU stays in reset |
| PC | Reference/logs only; not part of the phone workflow |

### 1.3 Telling the two Type-C ports apart

| Port | Silkscreen | Connected to | Purpose |
|---|---|---|---|
| Flash port (CN2) | DAPLink side | On-board CMSIS-DAP (USB VID `0xC251` / PID `0xF001`, composite: MI_00 = CDC virtual COM, MI_02 = HID debug) | **Connect the phone here**: power + flashing + debug + virtual COM |
| USB DEVICE | `USB DEVICE` | STM32 PA11/PA12 (via J13/J14) | Direct power / STM32 native USB |

### 1.4 On-board jumpers

| Ref | Function | Notes |
|---|---|---|
| J6 | Debugger / SWCLK (PA14) | Debugger unavailable if removed |
| J7 | Debugger / NRST | Debugger unavailable if removed; **must be removed before direct power** |
| J8 | Debugger / SWDIO (PA13) | Debugger unavailable if removed |
| J13 / J14 | USB D+ (PA12) / D− (PA11) | Used by the USB DEVICE port |

---

## 2. CT117E-M4 pin map

| Peripheral | Pins | Active level / notes |
|---|---|---|
| LEDs LD1–LD8 | **PC8–PC15** | Active low; through an **SN74HC573** latch, latch enable **LE = PD2** (present data, then pulse PD2 high→low) |
| Buttons B1–B4 | **PB0 / PB1 / PB2 / PA0** | Low when pressed (enable pull-ups) |
| LCD data D0–D15 | **PC0–PC15** | 8080 16-bit parallel; PC8–15 shared with LEDs — **keep PD2 = 0 while driving the LCD** |
| LCD chip select CS# | **PB9** | Active low |
| LCD RS (command/data) | **PB8** | 0 = command, 1 = data |
| LCD write WR# | **PB5** | Active low |
| LCD read RD | **PA8** | Active low |
| LCD reset RST | Board reset | Not driven by a GPIO |
| LCD controller | uC8230 / ILI9325 compatible | 240×320 RGB565; examples read ID (reg 0x00) first: `0x8230` → 8230 sequence, otherwise 932X |
| USART1 (USB-UART bridge) | TX = **PA9**, RX = **PA10** | `HardwareSerial SerialU1(PA10, PA9);` |
| SWD | SWDIO = **PA13**, SWCLK = **PA14**, NRST | To the on-board DAPLink via J6/J7/J8 |
| Native USB | D− = **PA11**, D+ = **PA12** | Via J13/J14 to the USB DEVICE port |

---

## 3. Phone requirements and permissions

| Item | Value |
|---|---|
| Minimum OS | Android 8.0 (minSdk 26) |
| targetSdk | 28 (intentional: Android 10+ W^X blocks executing files in app-private storage, which proot needs) |
| Permissions | `INTERNET`, `ACCESS_NETWORK_STATE`, `WAKE_LOCK`; `uses-feature android.hardware.usb.host` (not required) |
| Supported boards | Lanqiao Cup CT117E-M4 (STM32G431RBT6); STM32 series via CMSIS-DAP auto-detection (F0/F1/F3/F4/G0/G4/L0/L1, F7 identify-only); ESP32 series: ESP32 / ESP32-S2 / ESP32-S3 / ESP32-C3 / ESP32-C6 |
| First download (STM32) | rootfs ≈ 34 MB + arduino15 ≈ 79 MB (≈ 600 MB extracted) |
| ESP32 environment (4.1.3) | Offline runtime bundled in the APK: arduino-esp32 3.3.13 + arm64 toolchains + prebuilt libs for 5 chips + portable Python 3.11; first compile only extracts ~2.4 GB locally with no download (APK ~523 MB) |

---

## 4. Compile pipeline (proot + arduino-cli)

| Component | Version / notes |
|---|---|
| Userland | **Ubuntu 22.04 arm64** base (rootfs, running under proot) |
| proot | Bundled in `assets/proot/` (proot, proot_loader, libtalloc.so.2, libandroid-shmem.so) |
| arduino-cli | **1.6.1** (static aarch64, `/usr/local/bin/arduino-cli`) |
| STM32 core | **STMicroelectronics:stm32 2.12.0**; cross compiler **xpack arm-none-eabi-gcc 14.2.1-1.1** (aarch64) |
| CT117E-M4 FQBN | `STMicroelectronics:stm32:Nucleo_64:pnum=NUCLEO_G431RB` |
| STM32 series FQBN | Chosen per chip from `Stm32Catalog` (e.g. `GenF1:pnum=BLUEPILL_F103CB`) |
| ESP32 core | **esp32:esp32 3.3.13**, index `https://espressif.github.io/arduino-esp32/package_esp32_index.json`, installed on device on first use |
| Portable Python | 3.11.18 (python-build-standalone, aarch64, ≈ 29 MB) extracted to `/root/py3`, used by the ESP32 build script `gen_esp32part.py` |
| Parallelism | `--jobs 3` (`ProotCompiler.COMPILE_JOBS = 3`) |
| Incremental build | Persistent `--build-path /root/build/<sketch>`; `.pmcu_stamp` records FQBN + core version + GCC version and clears the directory when any changes |
| Output | `--output-dir /buildout` → `<sketch>.bin/.hex` (ESP32 also produces multiple images and `flash_args`) |
| Remote bundles | `ProotCompiler.ROOTFS_URL`, `ARDUINO15_URL`, `PYTHON_URL` (currently CDN short links — re-host and replace for long-term public distribution) |
| Runtime dirs | `filesDir/`: `proot/`, `rootfs/`, `home/` (`/root` inside proot, holds `.arduino15`, `py3/`), `tmp/`, `dl/`, `out/`, `sketches/`, `build/` |

---

## 5. Flashing parameters

### 5.1 CMSIS-DAP v1 (HID, 64-byte reports)

| Item | Value |
|---|---|
| Interface | HID (usage_page 0xFF00), 64-byte reports; write: `SET_REPORT(0x21,0x09,0x0200)` (fallback bulk OUT); read: persistent `UsbRequest` interrupt-IN thread (fallback `GET_REPORT`) |
| Command codes | `DAP_Info 0x00` · `DAP_Connect 0x02` · `DAP_Disconnect 0x03` · `DAP_TransferConfigure 0x04` · `DAP_Transfer 0x05` · `DAP_ResetTarget 0x0A` · `DAP_SWJ_Pins 0x10` · `DAP_SWJ_Clock 0x11` · `DAP_SWJ_Sequence 0x12` |
| NRST | bit7 of `DAP_SWJ_Pins` (0x80) |
| Clock | 1 MHz during connect; `boostClock()` tries 4 MHz once the core is accessed (falls back to 2 MHz, then 1 MHz) |

### 5.2 SWD bring-up order (connect-under-reset)

1. `DAP_Connect(SWD)` → `SWJ_Clock(1 MHz)` → `TransferConfigure(4, 800, 20)`
2. NRST low → SWJ sequence (51×0xFF, 16-bit `0x9EE7`, 51×0xFF, 8×0x00) → read DPIDR (`0x2BA01477`) → `ABORT=0x1E` → `CTRL/STAT` → read AP IDR (`0x24770011`) → write CSW
3. While reset is still held write `DHCSR=0xA05F0003`, `DEMCR=0x1` (`VC_CORERESET`)
4. Release NRST → wait 150 ms → confirm `S_HALT=1, S_LOCKUP=0` → clear `DEMCR=0`, `DFSR=0x1F`, `DHCSR=0xA05F0003`
5. Read `CPUID`; if needed reset again and retry at 100 kHz

### 5.3 SRAM calibration (before every flash)

| Item | Measured on this board | Notes |
|---|---|---|
| `readSkew` | **0** | 0 = immediate result; 1 = posted (drop first read, RDBUFF tail) |
| `writeBatch` | **8** | 32-bit words per batch; `calibrate` sizes its scratch buffer for the maximum batch of 12 words and clamps lengths in `rawWrite` (bounds fix in 4.0.4) |
| How | `SwdTarget.calibrate(scratch)` | Writes 4 patterns and reads them back to detect skew; tries batch 12→8→4→1 |

### 5.4 CT117E-M4 flashing (G431Flasher, FLM algorithm)

| Item | Value |
|---|---|
| Algorithm | `assets/flm/stm32g4xx_128.bin` (ST official STM32G4 128 KB Flash algorithm) |
| Algorithm load address | `ALGO_LOAD = 0x20006D54` |
| Stack top / static base | `STACK_TOP = 0x20005D50`; `STATIC_BASE = 0x20006F50` |
| Flow | Read ID (`DBGMCU_IDCODE` 0xE0042000) / Flash size → download algorithm to SRAM → set R9/SP and call Init → erase sectors → program → read-back verify (batched reads, word-by-word rewrite on mismatch) → `releaseDebug()` + `SYSRESETREQ` to reset and run |
| Chip check | Only G431 (DEV_ID 0x469) may be flashed; unsupported chips only warn and are never erased |
| Crystal test (4.0.6) | Read `RCC_CR(0x40021000)` → write `(orig｜1<<16)&~(1<<18)` (HSEON=1, HSEBYP=0) → poll HSERDY (bit17) ≤ 80 times (≈ 160 ms) → restore original value; also read `RCC_CFGR.SWS` / `RCC_PLLCFGR` to report the running firmware's clock source. Result fields `hseTested / hseOk / hseMs` |

### 5.5 Generic STM32 flashing (Stm32Flasher)

- Register-level Flash programming without an FLM file: covers **F0 / F1 / F3 / F4 / G0 / G4 / L0 / L1**; **F7 identify-only**.
- `Stm32Catalog` maps `DBGMCU_IDCODE` DEV_ID to chip name, Flash-size register address, page size and STM32duino FQBN (some parts are identify-only without FQBN; `.bin` flashing still possible where supported).

### 5.6 ESP32 series (Esp32Flasher, esptool protocol)

| Item | Value |
|---|---|
| Supported chips | ESP32 / ESP32-S2 / ESP32-S3 / ESP32-C3 / ESP32-C6 |
| Reset | DTR/RTS combination (classic boards) or USB-Serial/JTAG sequence (VID 0x303A) |
| Sync | `SYNC(0x08)` + 0x55 boot frame |
| Chip identification | Read `0x40001000` magic (ESP32/S2); `GET_SECURITY_INFO(0x14)` chip_id (S3/C3/C6) |
| Flashing | `FLASH_BEGIN(0x02)` → `FLASH_DATA(0x03)` (0x400-byte blocks, XOR 0xEF checksum) → `SPI_FLASH_MD5(0x13)` → `FLASH_END(0x04)` |
| Speed-up | `CHANGE_BAUDRATE(0x0F)` to 921600 bps with read-back verification before flashing; stays at 115200 on failure |
| Multi-image | Writes bootloader / partitions / boot_app0 / app at the offsets from the `flash_args` generated by arduino-esp32 |

---

## 6. Crystal clock presets (`clock/ClockPresets.java`)

STM32G4 PLL constraints: PLL input (source / PLLM) 2.66–16 MHz; VCO (input × PLLN) 96–344 MHz; system clock = VCO / PLLR ≤ 170 MHz.

| key | Clock | Source | Folder | PLLM / PLLN / PLLR / PLLP | Flash latency | Voltage scale |
|---|---|---|---|---|---|---|
| `hsi_170` | 170 MHz | HSI16 | `clk_hsi_170m` | 4 / 85 / 2 / 4 | 8 | SCALE1_BOOST |
| `hse_170` | 170 MHz | HSE 24 MHz | `clk_hse_170m` | 6 / 85 / 2 / 4 | 8 | SCALE1_BOOST |
| `hsi_80` | 80 MHz | HSI16 | `clk_hsi_80m` | 4 / 40 / 2 / 2 | 4 | SCALE1 |
| `hse_80` | 80 MHz | HSE 24 MHz | `clk_hse_80m` | 6 / 40 / 2 / 2 | 4 | SCALE1 |
| `hse_48` | 48 MHz | HSE 24 MHz | `clk_hse_48m` | 6 / 24 / 2 / 2 | 2 | SCALE1 |
| `hse_24` | 24 MHz | HSE direct | `clk_hse_24m` | — | 0 | SCALE1 |
| `hsi_16` | 16 MHz | HSI16 direct | `clk_hsi_16m` | — | 0 | SCALE1 |

- Generated files: `<folder>/<folder>.ino` (placeholder `setup()/loop()`) and `<folder>/clock_config.ino` (`extern "C" void SystemClock_Config(void)`, includes the `g_clockIsHse` flag and automatic HSI fallback when HSE fails).
- Existing folders are not overwritten; only missing files are added.
- UI: the Crystal button is `disabled` (grey) until a board has been detected; HSE presets require the measured `hseOk=true`.

---

## 7. Internationalization (4.1.0)

| Item | Notes |
|---|---|
| Java side | `com.pocketmcu.i18n.I18n`: `public static volatile boolean EN`; `I18n.t("中文")` looks up `EnCatalog` (612 entries in a `HashMap`) when `EN=true`, otherwise returns the original text |
| Startup order | First line of `MainActivity.onCreate` reads `SharedPreferences("pocketmcu").getBoolean("lang_en", false)` into `I18n.EN`, so enums/static labels such as `BoardTarget` initialise in the chosen language |
| Switching | Drawer footer `#btnLang` → writes `localStorage["pocketmcu.lang"]` → JS bridge `setLanguage("en"/"zh")` → Java stores `lang_en`, relaunches the activity after 700 ms and then kills the old process |
| Frontend | `app.js` top: `LANG`, `EN_TEXT` (148 entries), `L10n()`; static HTML elements carry `data-en` / `data-en-ph`, applied by `localizeHtml()` in `boot()` |
| Templates | Image-to-code uses `image_sketch.tpl` (Chinese comments) and `image_sketch_en.tpl` (English comments) |

---

## 8. App build environment

| Item | Value |
|---|---|
| Language / build | Java 11 source compatibility; AGP **7.4.2**; Gradle **7.6.4** |
| JDK / SDK | JDK 17; compileSdk 33; buildToolsVersion 33.0.2; minSdk 26; targetSdk 28 |
| Dependencies | `com.github.mik3y:usb-serial-for-android:3.8.1`, `org.apache.commons:commons-compress:1.21`, `org.tukaani:xz:1.9`; test `junit:junit:4.13.2` |
| Repositories | `google()`, `mavenCentral()`, `jitpack.io` (usb-serial-for-android) |
| Signing | `app/build.gradle` reads `POCKETMCU_KEYSTORE / POCKETMCU_KEYSTORE_PASSWORD / POCKETMCU_KEY_ALIAS / POCKETMCU_KEY_PASSWORD` (env vars or Gradle properties); falls back to debug signing when unset |
| Unit tests | 22 tests: `ClockPresetsTest`(4), `Esp32FlasherTest`(8), `IntelHexTest`(1), `SeriesToolsTest`(4), `Stm32CatalogTest`(5) (plus the `FakeTransport` helper) |

---

## 9. Repository file list

```
README.md
LICENSE
.gitignore
docs/USAGE.md · CONFIGURATION.md · CHANGELOG.md · PocketMCU-User-Manual.docx · PocketMCU-Software-Introduction.docx
firmware/README.md · led_blink.ino · lcd_cpu_info.ino · clock_hse_170m.ino
PocketMCU/
  build.gradle · settings.gradle · gradle.properties
  app/build.gradle · app/src/main/AndroidManifest.xml
  app/src/main/java/com/pocketmcu/
    MainActivity.java
    series/{SeriesTool,SeriesTools}.java, series/{ct117e,stm32,esp32}/*.java
    swd/{CmsisDap,SwdTarget,G431Flasher,Stm32Flasher,Stm32Catalog}.java
    flash/{BoardTarget,Esp32Flasher,Io,Transport,BaudChangeable,Resettable,FlashException}.java
    toolchain/{ProotCompiler,ResourceMonitor}.java
    diag/{BoardDetector,Preflight}.java
    clock/ClockPresets.java
    compiler/{IntelHex,CompileException}.java
    usb/UsbSerialTransport.java
    i18n/{I18n,EnCatalog}.java
  app/src/main/assets/www/{index.html,style.css,app.js,lib/CodeMirror}
  app/src/main/assets/proot/{proot,proot_loader,libtalloc.so.2,libandroid-shmem.so}
  app/src/main/assets/flm/stm32g4xx_128.bin
  app/src/main/assets/{image_sketch.tpl,image_sketch_en.tpl}
  app/src/main/res/...
  app/src/test/java/com/pocketmcu/...
```

---

## 10. Third-party components and licenses

| Component | Location / acquisition | License |
|---|---|---|
| proot | `assets/proot/` | GPL-2.0 |
| Ubuntu 22.04 arm64 rootfs | downloaded at runtime | respective package licenses |
| arduino-cli 1.6.1 | inside rootfs | GPL-3.0 |
| STM32 Arduino core 2.12.0 | downloaded at runtime (arduino15 bundle) | LGPL-2.1 etc. |
| xpack arm-none-eabi-gcc 14.2.1 | downloaded at runtime (arduino15 bundle) | GPL-3.0 etc. |
| espressif arduino-esp32 3.3.13 and toolchains | installed on device at runtime | LGPL-2.1 / GPL etc. |
| Portable Python 3.11 | downloaded at runtime | PSF License |
| `stm32g4xx_128.bin` | `assets/flm/` | STMicroelectronics license, for STM32 flashing only |
| CodeMirror 5 | `assets/www/lib/` | MIT |
| usb-serial-for-android | Gradle dependency | LGPL-2.1 |
| Apache Commons Compress / XZ for Java | Gradle dependencies | Apache-2.0 / Public Domain |

---

## 11. Pre-release checklist

- [ ] No `*.jks`, `key.properties`, `local.properties`, `*.apk`, `.gradle/` or `build/` in the repository
- [ ] No hard-coded signing passwords in `app/build.gradle` (now read from environment variables)
- [ ] `versionCode / versionName` matches `MainActivity.VERSION_TEXT` and the frontend welcome text (currently 50 / 4.1.3)
- [ ] Remote bundle URLs are reachable (or replaced with your own mirrors)
- [ ] License, issue template, repository description and release assets decided
- [ ] After pushing, confirm the default branch holds no personal build outputs or large historical files