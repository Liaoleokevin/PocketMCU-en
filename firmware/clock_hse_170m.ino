// ============================================================
// CT117E-M4（STM32G431RBT6）改用外部 24MHz 晶振（HSE）做 CPU 主频
//
// 背景：STM32duino 核心对 NUCLEO_G431RB 的默认 SystemClock_Config() 用的是
//       内部 HSI16 → PLL → 170MHz，外部 24MHz 晶振从来没被打开。
// 做法：核心这个函数是 WEAK 的，在草图里用 extern "C" 重写一遍同名函数，
//       链接时会用我们的实现顶替核心的默认实现（不用改核心任何文件）。
// 时钟路径：HSE 24MHz / PLLM(6) = 4MHz → ×PLLN(85) = 340MHz → /PLLR(2) = 170MHz 主频
// 若外部晶振起振失败：自动退回核心默认的 HSI16 方案，板子照样能跑，不会卡死。
//
// 用法：把下面「时钟覆盖」这一整段粘到任意草图里（放在最前面即可），
//       编译烧录后 SystemCoreClock 是 170MHz，且 RCC->CR 的 HSERDY=1。
// ============================================================

// ---------------- 时钟覆盖（复制这段到你的草图） ----------------
static bool g_clockIsHse = false;   // 1 = 当前跑的是外部晶振，0 = 退回内部 HSI16

extern "C" void SystemClock_Config(void) {
  RCC_OscInitTypeDef osc = {};
  RCC_ClkInitTypeDef clk = {};

  __HAL_RCC_PWR_CLK_ENABLE();
  HAL_PWREx_ControlVoltageScaling(PWR_REGULATOR_VOLTAGE_SCALE1_BOOST);

  // 1) 先试外部 24MHz 晶振 HSE → PLL 170MHz
  osc.OscillatorType = RCC_OSCILLATORTYPE_HSE | RCC_OSCILLATORTYPE_HSI48;
  osc.HSEState = RCC_HSE_ON;
  osc.HSI48State = RCC_HSI48_ON;
  osc.PLL.PLLState = RCC_PLL_ON;
  osc.PLL.PLLSource = RCC_PLLSOURCE_HSE;
  osc.PLL.PLLM = RCC_PLLM_DIV6;   // 24 / 6 = 4 MHz
  osc.PLL.PLLN = 85;              // 4 × 85 = 340 MHz
  osc.PLL.PLLP = RCC_PLLP_DIV2;
  osc.PLL.PLLQ = RCC_PLLQ_DIV2;
  osc.PLL.PLLR = RCC_PLLR_DIV2;   // 340 / 2 = 170 MHz

  if (HAL_RCC_OscConfig(&osc) == HAL_OK) {
    clk.ClockType = RCC_CLOCKTYPE_HCLK | RCC_CLOCKTYPE_SYSCLK
                    | RCC_CLOCKTYPE_PCLK1 | RCC_CLOCKTYPE_PCLK2;
    clk.SYSCLKSource = RCC_SYSCLKSOURCE_PLLCLK;
    clk.AHBCLKDivider = RCC_SYSCLK_DIV1;
    clk.APB1CLKDivider = RCC_HCLK_DIV1;
    clk.APB2CLKDivider = RCC_HCLK_DIV1;
    if (HAL_RCC_ClockConfig(&clk, FLASH_LATENCY_8) == HAL_OK) {
      g_clockIsHse = true;
      return;
    }
  }

  // 2) 外部晶振起振失败 → 回退核心默认的 HSI16 → PLL 170MHz
  osc.OscillatorType = RCC_OSCILLATORTYPE_HSI | RCC_OSCILLATORTYPE_HSI48;
  osc.HSIState = RCC_HSI_ON;
  osc.HSICalibrationValue = RCC_HSICALIBRATION_DEFAULT;
  osc.PLL.PLLSource = RCC_PLLSOURCE_HSI;
  osc.PLL.PLLM = RCC_PLLM_DIV4;   // 16 / 4 = 4 MHz
  osc.PLL.PLLN = 85;
  osc.PLL.PLLR = RCC_PLLR_DIV2;   // 170 MHz
  if (HAL_RCC_OscConfig(&osc) != HAL_OK) {
    Error_Handler();
  }
  clk.ClockType = RCC_CLOCKTYPE_HCLK | RCC_CLOCKTYPE_SYSCLK
                  | RCC_CLOCKTYPE_PCLK1 | RCC_CLOCKTYPE_PCLK2;
  clk.SYSCLKSource = RCC_SYSCLKSOURCE_PLLCLK;
  clk.AHBCLKDivider = RCC_SYSCLK_DIV1;
  clk.APB1CLKDivider = RCC_HCLK_DIV1;
  clk.APB2CLKDivider = RCC_HCLK_DIV1;
  if (HAL_RCC_ClockConfig(&clk, FLASH_LATENCY_8) != HAL_OK) {
    Error_Handler();
  }
}
// ---------------- 时钟覆盖结束 ----------------

// ---------------- 自测程序：串口打印当前时钟来源 ----------------
// CT117E-M4 板载 USB 转串口接 USART1：PA9(TX) / PA10(RX)，115200
HardwareSerial SerialU1(PA10, PA9);

extern "C" uint32_t SystemCoreClock;

void setup() {
  SerialU1.begin(115200);
  delay(200);
  SerialU1.println("=== CT117E-M4 clock test ===");
  SerialU1.print("HSE 起振(HSERDY) = ");
  SerialU1.println((RCC->CR & RCC_CR_HSERDY) ? 1 : 0);
  SerialU1.print("HSE 是否开着(HSEON) = ");
  SerialU1.println((RCC->CR & RCC_CR_HSEON) ? 1 : 0);
  SerialU1.print("实际用的时钟源 = ");
  SerialU1.println(g_clockIsHse ? "外部晶振 HSE 24MHz" : "内部 HSI16（回退）");
  SerialU1.print("SystemCoreClock = ");
  SerialU1.print(SystemCoreClock / 1000000UL);
  SerialU1.println(" MHz");
  SerialU1.print("HAL_RCC_GetSysClockFreq = ");
  SerialU1.print(HAL_RCC_GetSysClockFreq() / 1000000UL);
  SerialU1.println(" MHz");
}

void loop() {
}