# Example sketches (CT117E-M4 / STM32G431RBT6)

Paste the full contents of a `.ino` into the PocketMCU editor (or import it),
choose **Lanqiao Cup CT117E-M4 (STM32G431RBT6)** in the board dropdown, then
tap **Compile** → **Flash**.

## led_blink.ino — minimal test (LEDs + button)

- Pure register access (no STM32duino pin mapping): `RCC->AHB2ENR`, `GPIOC->BSRR`, `GPIOD->MODER`
- Boot: all 8 LEDs on for 0.8 s
- Loop: all on 300 ms → all off 300 ms
- Hold B1 (PB0, active low): all LEDs stay on
- LEDs sit behind an SN74HC573 latch: **LE = PD2**; write PC8–15 then pulse PD2 high→low to latch (LD1–LD8 are active low)

## lcd_cpu_info.ino — LCD shows CPU info + LED heartbeat

- 8080 16-bit parallel bus: D0–D15 = PC0–PC15, CS=PB9, RS=PB8, WR=PB5, RD=PA8, RST tied to board reset
- Reads LCD register 0 for the controller ID: `0x8230` → uC8230 init sequence, otherwise ILI9325 (932X) sequence
- Built-in 16×24 bitmap font (ASCII 32–126, embedded array, no external library)
- At boot: flash LEDs 3 times (independent of the LCD — tells you the MCU is actually running), then initialise the LCD and show chip/clock info; PD2 stays 0 so the bus traffic does not disturb the LEDs
- Text confirmed on a real screen

## clock_hse_170m.ino — external 24 MHz crystal at 170 MHz

- Background: STM32duino's default `SystemClock_Config()` for `NUCLEO_G431RB` uses internal HSI16 → PLL → 170 MHz and never enables the external crystal. The function is WEAK, so a sketch can override it with `extern "C"` without touching the core.
- Clock path: HSE 24 MHz / PLLM(6) = 4 MHz → ×PLLN(85) = 340 MHz → /PLLR(2) = 170 MHz
- Falls back to the HSI16 default if HSE fails to start
- Usage: paste the clock override block at the top of any sketch. In the app you can also use the drawer's Crystal button, which generates a folder sketch with `clock_config.ino`
- Status: syntax check passed; on-board behaviour belongs to the not-yet-hardware-verified crystal switching item