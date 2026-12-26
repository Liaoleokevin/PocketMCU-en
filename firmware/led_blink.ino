// CT117E-M4（STM32G431RBT6）最小验证程序：8 颗 LED 一起闪
// 硬件：LD1~LD8 接 PC8~PC15，经 74HC573 锁存，锁存端 PD2（LE，高电平透明 / 低电平锁存）
//       按键 B1 = PB0（按下为低电平）
// 直接操作寄存器（不依赖 STM32duino 的引脚编号表），避免 PinName 与 Arduino 编号混淆。
//
// 预期现象：烧录完成后 LD1~LD8 一起闪（亮 300ms / 灭 300ms）；按住 B1 时全亮不闪。
//           若不闪，先按一下板子上的 RESET 键再看。

// bits 的 bit0..bit7 对应 PC8..PC15 的输出电平（1=高，0=低）；LED 低电平点亮
static void ledLatched(unsigned int bits) {
  unsigned int b = bits & 0xFFu;
  GPIOC->BSRR = (b << 8) | ((~b & 0xFFu) << 24);  // 先把数据摆到 PC8..PC15
  GPIOD->BSRR = (1u << 2);                         // PD2 = 1：打开 74HC573 锁存
  GPIOD->BSRR = (1u << (2 + 16));                  // PD2 = 0：锁存住
}

void setup() {
  RCC->AHB2ENR |= (1u << 1) | (1u << 2) | (1u << 3);  // 打开 GPIOB / GPIOC / GPIOD 时钟
  GPIOC->MODER = (GPIOC->MODER & ~0xFFFF0000u) | 0x55550000u;  // PC8..PC15 推挽输出
  GPIOD->MODER = (GPIOD->MODER & ~(3u << 4)) | (1u << 4);      // PD2 推挽输出
  GPIOB->MODER &= ~3u;                                           // PB0 输入
  GPIOB->PUPDR = (GPIOB->PUPDR & ~3u) | 1u;                      // PB0 上拉

  ledLatched(0x00);  // 全亮
  delay(800);        // 上电先全亮 0.8 秒，用来自证「新程序在跑」
}

void loop() {
  if ((GPIOB->IDR & 1u) == 0) {   // 按住 B1 → 全亮常亮
    ledLatched(0x00);
    delay(50);
    return;
  }
  ledLatched(0x00);   // 全亮（PC8..PC15 输出低）
  delay(300);
  ledLatched(0xFF);   // 全灭（PC8..PC15 输出高）
  delay(300);
}