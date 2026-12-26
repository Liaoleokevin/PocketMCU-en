// ============================================================
// PocketMCU 内置工具「图片转代码」自动生成 —— CT117E-M4 LCD 图片显示
// 图片缩到 160x120（RGB565）存进数组，显示时放大 2 倍铺满 240x320 屏幕
// 屏幕坐标：R32(x)=0..239 对应屏幕纵向(240)，R33(y)=0..319 对应屏幕横向(320)
// 显示方向不对时改下面两个翻转开关（0=不翻，1=翻转）
// ============================================================
#include <stdio.h>
#include <string.h>
#include <stdlib.h>

#define IMG_FLIP_H 0     // 左右镜像
#define IMG_FLIP_V 0     // 上下镜像

#define IMG_W 160        // 源图宽（沿 R33 横向）
#define IMG_H 120        // 源图高（沿 R32 纵向）


// ---------- 引脚映射（板子原理图 7.6 LCD） ----------
#define LCD_CS 9   // PB9
#define LCD_RS 8   // PB8
#define LCD_WR 5   // PB5
#define LCD_RD 8   // PA8

#define HI(port, n)  ((port)->BSRR = (1u << (n)))
#define LO(port, n)  ((port)->BSRR = (1u << ((n) + 16)))


// ---------- 本工具固定用精确毫秒延时 ----------
static void delayMs(unsigned long ms) { delay(ms); }

// ---------- 8080 并口读写 ----------
static void lcdGpioInit(void) {
  RCC->AHB2ENR |= 0x0Fu;           // GPIOA/B/C/D 时钟
  (void)RCC->AHB2ENR;
  GPIOC->MODER   = 0x55555555u;    // PC0~PC15 推挽输出
  GPIOC->OSPEEDR = 0xFFFFFFFFu;
  GPIOC->OTYPER  = 0;
  GPIOC->ODR     = 0xFFFF;

  GPIOA->MODER   = (GPIOA->MODER & ~(3u << (LCD_RD*2))) | (1u << (LCD_RD*2));
  GPIOA->OSPEEDR |= (3u << (LCD_RD*2));
  GPIOB->MODER   = (GPIOB->MODER & ~((3u<<(LCD_WR*2))|(3u<<(LCD_RS*2))|(3u<<(LCD_CS*2))))
                   | (1u<<(LCD_WR*2))|(1u<<(LCD_RS*2))|(1u<<(LCD_CS*2));
  GPIOB->OSPEEDR |= (3u<<(LCD_WR*2))|(3u<<(LCD_RS*2))|(3u<<(LCD_CS*2));

  // PD2 锁存器 LE：先输出低电平，隔离 LED
  LO(GPIOD, 2);
  GPIOD->MODER = (GPIOD->MODER & ~(3u << 4)) | (1u << 4);
  GPIOD->OTYPER &= ~(1u << 2);

  HI(GPIOB, LCD_CS); HI(GPIOB, LCD_WR); HI(GPIOA, LCD_RD); LO(GPIOB, LCD_RS);
}

static inline void lcdWrStrobe(void) {
  LO(GPIOB, LCD_WR);
  __NOP(); __NOP(); __NOP(); __NOP();
  HI(GPIOB, LCD_WR);
}

static void lcdCmd(uint16_t c) {
  LO(GPIOB, LCD_CS);
  LO(GPIOB, LCD_RS);                 // RS=0 命令
  GPIOC->ODR = c;
  lcdWrStrobe();
  HI(GPIOB, LCD_CS);
}

static void lcdData(uint16_t d) {
  LO(GPIOB, LCD_CS);
  HI(GPIOB, LCD_RS);                 // RS=1 数据
  GPIOC->ODR = d;
  lcdWrStrobe();
  HI(GPIOB, LCD_CS);
}

static void lcdWriteReg(uint16_t reg, uint16_t val) { lcdCmd(reg); lcdData(val); }

static uint16_t lcdReadData(void) {
  uint16_t v;
  GPIOC->MODER = 0;                  // PC0~15 切输入
  LO(GPIOB, LCD_CS); HI(GPIOB, LCD_RS);
  LO(GPIOA, LCD_RD);
  __NOP(); __NOP(); __NOP(); __NOP();
  v = (uint16_t)(GPIOC->IDR & 0xFFFF);
  HI(GPIOA, LCD_RD);
  HI(GPIOB, LCD_CS);
  GPIOC->MODER = 0x55555555u;        // 恢复输出
  return v;
}

static uint16_t lcdReadReg(uint8_t reg) {
  lcdCmd(0x0000); lcdData(reg);      // 寄存器号写入 R0
  return lcdReadData();
}




// ---------- 官方库同一套初始化 ----------
static void lcdInit8230(void) {
  lcdWriteReg(0x0000,0x0001); delayMs(10);
  lcdWriteReg(0x0001,0x0000);
  lcdWriteReg(0x0010,0x1790); lcdWriteReg(0x0060,0x2700);
  lcdWriteReg(0x0061,0x0001); lcdWriteReg(0x0046,0x0002);
  lcdWriteReg(0x0013,0x8010); lcdWriteReg(0x0012,0x80fe);
  lcdWriteReg(0x0002,0x0500); lcdWriteReg(0x0003,0x1030);
  lcdWriteReg(0x0030,0x0303); lcdWriteReg(0x0031,0x0303);
  lcdWriteReg(0x0032,0x0303); lcdWriteReg(0x0033,0x0300);
  lcdWriteReg(0x0034,0x0003); lcdWriteReg(0x0035,0x0303);
  lcdWriteReg(0x0036,0x0014); lcdWriteReg(0x0037,0x0303);
  lcdWriteReg(0x0038,0x0303); lcdWriteReg(0x0039,0x0303);
  lcdWriteReg(0x003a,0x0300); lcdWriteReg(0x003b,0x0003);
  lcdWriteReg(0x003c,0x0303); lcdWriteReg(0x003d,0x1400);
  lcdWriteReg(0x0092,0x0200); lcdWriteReg(0x0093,0x0303);
  lcdWriteReg(0x0090,0x080d); lcdWriteReg(0x0003,0x1018);
  lcdWriteReg(0x0007,0x0173);
}

static void lcdInit932X(void) {
  lcdWriteReg(0xE3,0x3008); lcdWriteReg(0xE7,0x0012); lcdWriteReg(0xEF,0x1231);
  lcdWriteReg(0x01,0x0000); lcdWriteReg(0x02,0x0700); lcdWriteReg(0x03,0x1030);
  lcdWriteReg(0x04,0x0000); lcdWriteReg(0x08,0x0207); lcdWriteReg(0x09,0x0000);
  lcdWriteReg(0x0A,0x0000); lcdWriteReg(0x0C,0x0000); lcdWriteReg(0x0D,0x0000);
  lcdWriteReg(0x0F,0x0000);
  lcdWriteReg(0x10,0x0000); lcdWriteReg(0x11,0x0007); lcdWriteReg(0x12,0x0000);
  lcdWriteReg(0x13,0x0000); delayMs(10);
  lcdWriteReg(0x10,0x1690); lcdWriteReg(0x11,0x0227); delayMs(2);
  lcdWriteReg(0x12,0x001D); delayMs(2);
  lcdWriteReg(0x13,0x0800); lcdWriteReg(0x29,0x0014); lcdWriteReg(0x2B,0x000B); delayMs(2);
  lcdWriteReg(0x20,0x0000); lcdWriteReg(0x21,0x0000);
  lcdWriteReg(0x30,0x0007); lcdWriteReg(0x31,0x0707); lcdWriteReg(0x32,0x0006);
  lcdWriteReg(0x35,0x0704); lcdWriteReg(0x36,0x1F04); lcdWriteReg(0x37,0x0004);
  lcdWriteReg(0x38,0x0000); lcdWriteReg(0x39,0x0706); lcdWriteReg(0x3C,0x0701);
  lcdWriteReg(0x3D,0x000F);
  lcdWriteReg(0x50,0x0000); lcdWriteReg(0x51,0x00EF); lcdWriteReg(0x52,0x0000);
  lcdWriteReg(0x53,0x013F); lcdWriteReg(0x60,0x2700); lcdWriteReg(0x61,0x0001);
  lcdWriteReg(0x6A,0x0000);
  lcdWriteReg(0x80,0x0000); lcdWriteReg(0x81,0x0000); lcdWriteReg(0x82,0x0000);
  lcdWriteReg(0x83,0x0000); lcdWriteReg(0x84,0x0000); lcdWriteReg(0x85,0x0000);
  lcdWriteReg(0x90,0x0010); lcdWriteReg(0x92,0x0000); lcdWriteReg(0x93,0x0003);
  lcdWriteReg(0x95,0x0110); lcdWriteReg(0x97,0x0000); lcdWriteReg(0x98,0x0000);
  lcdWriteReg(0x03,0x1018); lcdWriteReg(0x07,0x0173);
}



static void lcdSetCursor(int x, int y) {
  lcdCmd(0x20); lcdData((uint16_t)x);   // R32 = X
  lcdCmd(0x21); lcdData((uint16_t)y);   // R33 = Y
}


static void lcdClear(uint16_t color) {
  unsigned long i;
  lcdSetCursor(0, 0);
  lcdCmd(0x22);
  for (i = 0; i < 76800UL; i++) lcdData(color);
}

static void lcdInit(void) {
  uint16_t id;
  lcdGpioInit();
  delayMs(20);
  id = lcdReadReg(0x00);
  if (id == 0x8230) lcdInit8230();
  else              lcdInit932X();
}


// ---------- 图片像素（160x120，RGB565，行优先） ----------
static const uint16_t IMG[IMG_W * IMG_H] = {
//__PIXELS__
};

// ---------- 整屏画图：每像素放大 2x2，写满 240x320 ----------
static void drawImage(void) {
  int v, h;
  for (v = 0; v < 240; v++) {
    int iy = IMG_FLIP_V ? (IMG_H - 1 - (v >> 1)) : (v >> 1);
    for (h = 0; h < 320; h++) {
      int ix = IMG_FLIP_H ? (IMG_W - 1 - (h >> 1)) : (h >> 1);
      uint16_t c = IMG[iy * IMG_W + ix];
      lcdSetCursor(v, 319 - h);     // R32 = 纵向(0 在上)，R33 = 横向(屏幕左=319)
      lcdCmd(0x22);
      lcdData(c);
    }
  }
}

void setup() {
  lcdInit();
  lcdClear(0x0000);
  drawImage();
}

void loop() {
}
