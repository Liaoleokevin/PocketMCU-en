# PocketMCU User Guide (v4.1.3)

## 1. What you need

- Android 8.0+ phone with **USB Host / OTG** support
- A board: Lanqiao Cup **CT117E-M4** (STM32G431RBT6), any STM32 board attached through a CMSIS-DAP probe, or an ESP32-series board over USB serial
- A Type-C **data** cable (charge-only cables do not work); an OTG adapter if the phone is micro-USB
- For CT117E-M4: on-board jumpers **J6 / J7 / J8** (SWCLK / NRST / SWDIO to the DAPLink) fitted
- Free storage: about 900 MB for STM32, about 3.5 GB for ESP32 on first use (since 4.1.3 the ESP32 runtime is bundled in the APK and only needs local extraction, no download; the STM32 base environment downloads ~113 MB on first use)

## 2. Wiring and power

- Connect the phone to the board's **flash port (CN2, DAPLink side)**: power, flashing and the virtual COM port all use this cable.
- The other port, `USB DEVICE`, is the STM32 native USB / direct-power port. **Remove jumper J7 (and J6/J8 if needed) before switching to direct power**, otherwise the unpowered DAPLink holds NRST low and the MCU stays in reset.
- On first plug-in Android asks to allow USB device access; tap OK.

## 3. UI at a glance

- Top bar: ☰ file drawer · board selector (dropdown or Detect) · Compile · Flash
- Center: code editor (CodeMirror 5, autosave)
- Bottom panel: Output / Serial Monitor tabs, plus Detect, baud rate, Open and Clear; drag the divider above it to resize (height is remembered)

## 4. Writing and managing code

- ☰ drawer → `+ File`, `+ Folder`; import `.ino / .hex / .bin`; open, rename or delete entries.
- **Folder sketches**: put multiple `.ino` / `.h` / `.cpp` files in one folder. On compile the folder is merged as a whole: the main `.ino` has the folder's name, other `.ino` files' `setup()`/`loop()` are merged into the same flow, and `.h/.cpp` files compile normally. Flashing also applies to the whole folder.
- Built-in samples: `ESP32_Blink.ino` and `CT117E_LED.ino` are written on first launch; more examples are in `firmware/`.

## 5. Compile

1. Pick the board series/model in the top bar (CT117E-M4 / STM32 series / ESP32 model).
2. Tap **Compile**:
   - A pre-flight check runs first (storage, proot, rootfs, arduino-cli, GCC / ESP32 core). Missing environment is downloaded automatically (slow on first use).
   - Fixed `--jobs 3` and persistent `--build-path` give incremental builds, usually a few seconds after edits.
   - On success the panel reports firmware Flash/RAM usage, compile time, CPU/memory peaks and per-phase timings.
3. On failure the compiler log is shown in the output panel.

## 6. Flash

- **CT117E-M4 / STM32 series**: chip detection over SWD first (read-only, never erases). Unsupported or old boards only get a warning. On success: erase → program → read-back verify → reset & run.
- **ESP32 series**: sync with the serial ROM bootloader → verify chip against the selected board → write bootloader / partitions / boot_app0 / app at the offsets from `flash_args`. Before writing, the app tries to switch to 921600 bps and falls back to 115200.
- Tap **Stop** to abort a flash in progress.

## 7. Crystal detection and clock switching (CT117E-M4)

- The **Crystal** button in the drawer footer is **grey and disabled until a board has been detected** ("Crystal · not detected").
- After detecting CT117E-M4 the app briefly enables HSE over SWD and polls HSERDY to measure whether the external 24 MHz crystal starts (the registers are restored afterwards; firmware is untouched).
- Once detected, the button opens 7 clock presets:

| Preset | Clock | Source |
|---|---|---|
| 170 MHz internal | 170 MHz | HSI16 → PLL |
| 170 MHz external | 170 MHz | HSE 24 MHz → PLL |
| 80 MHz internal / 80 MHz external | 80 MHz | HSI / HSE → PLL |
| 48 MHz external | 48 MHz | HSE → PLL |
| 24 MHz external | 24 MHz | HSE direct |
| 16 MHz internal | 16 MHz | HSI16 direct |

- Picking a preset **creates a folder sketch** (e.g. `clk_hse_170m/`) containing `<folder>.ino` (main placeholder) and `clock_config.ino` (rewrites `SystemClock_Config()` with `extern "C"`). Drop your own files into that folder; compiling the folder includes the clock configuration automatically.
- External-crystal presets are disabled when the measured crystal did not start; the generated code also falls back to HSI if HSE fails to start.

## 8. Image to code (CT117E-M4 LCD)

Drawer footer "Image to code · LCD" → pick an image → the app generates a `.ino` with a 160×120 RGB565 pixel array (`image_sketch.tpl`; English UI uses `image_sketch_en.tpl`). It is drawn scaled 2×2 to fill the 240×320 panel. If the orientation is wrong, change `IMG_FLIP_H` / `IMG_FLIP_V` in the sketch.

## 9. Language switch

Drawer footer "Language: English → 中文" saves the choice and restarts the app automatically; tap again to switch back. English covers the UI, logs, dialogs and comments of generated clock/image code. If a ROM blocks the automatic restart, reopen the app manually.

## 10. Serial monitor

Switch the bottom panel to **Serial Monitor**, choose the baud rate and tap **Open**. The CT117E-M4 on-board USB-UART is USART1 (PA9 TX / PA10 RX), handy for `Serial.println` debugging.

## 11. CT117E-M4 pin quick reference

| Peripheral | Pins | Notes |
|---|---|---|
| LEDs LD1–LD8 | PC8–PC15 | Active low, via 74HC573 latch; LE = PD2 (set data, then pulse PD2 high→low) |
| Buttons B1–B4 | PB0 / PB1 / PB2 / PA0 | Low when pressed |
| LCD data D0–D15 | PC0–PC15 | 8080 parallel bus, shared with LEDs; keep PD2 = 0 while driving the LCD |
| LCD CS / RS / WR / RD | PB9 / PB8 / PB5 / PA8 | RS: 0 command, 1 data |
| USART1 | PA9 TX / PA10 RX | On-board USB-UART |
| SWD | PA13 / PA14 / NRST | To the on-board DAPLink via J6/J7/J8 |

More hardware details are in [CONFIGURATION.md](CONFIGURATION.md).

## 12. FAQ

**Compile is slow the first time?**
The first build downloads and extracts the environment (STM32 about 113 MB compressed; ESP32 about 1 GB+ core download). Later builds are incremental.

**Why is targetSdk 28?**
Android 10+ forbids executing files in app-private storage (W^X), which proot needs to run arduino-cli and the compilers.

**Flashing reports a detection failure?**
Make sure the board matches the selection: other STM32 boards belong to the "STM32 series" entry, ESP32 boards need their matching ESP32 model. A failed check never erases or writes the chip.

**The program does not run on direct power?**
Remove the J7 (NRST) jumper before switching to direct power. The earlier direct-power issue has been verified to run normally since 3.2.3.

**No board is detected?**
Check the data cable, OTG support and J6/J7/J8 jumpers, then tap Detect. ST-Link, DFU and RDP unlock are not supported.

**Leftover Chinese or cramped layout in English?**
The English coverage has not been fully verified on hardware; please report issues with screenshots.

## 13. Storage and privacy

- Code, build outputs and toolchains are kept in app-private storage and removed on uninstall.
- Internet permission is only used to download the environment/toolchain (and install the ESP32 core); no account, analytics or ads.
- A crash writes `crash.log` locally only and is never uploaded automatically.