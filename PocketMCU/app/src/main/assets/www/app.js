/* PocketMCU 前端逻辑：CodeMirror 编辑器 + 与 Android 桥 (window.PocketMCU) 通信 */
(function () {
  'use strict';

  // ---------------- 语言（中文 / English） ----------------
  var LANG = 'zh';
  try { LANG = localStorage.getItem('pocketmcu.lang') || 'zh'; } catch (e) {}
  var EN_TEXT = {
    "桥接未初始化（请用 PocketMCU App 打开）": "Bridge not initialised (open this inside the PocketMCU App)",
    "未知桥接方法 ": "Unknown bridge method ",
    "返回数据解析失败: ": "Failed to parse response: ",
    "行 ": "Ln ",
    ", 列 ": ", Col ",
    "保存失败: ": "Save failed: ",
    "烧录中，请稍候…": "Flashing, please wait…",
    "读取失败: ": "Read failed: ",
    "已打开 ": "Opened ",
    "主": "MAIN",
    "确认删除": "Confirm delete",
    "删除失败: ": "Delete failed: ",
    "已删除 ": "Deleted ",
    "新建文件": "New file",
    "在这个文件夹里新建 .ino / .h / .cpp": "Create a new .ino / .h / .cpp in this folder",
    "导入文件": "Import file",
    "从手机存储选一个文件放进这个文件夹": "Pick a file from phone storage and put it into this folder",
    "打开主文件": "Open main file",
    "这个文件夹是空的": "This folder is empty",
    "无法打开文件选择器": "Cannot open file picker",
    "选择要放进 ": "Choose a file to put into ",
    "/ 的文件": "/",
    "已导入 ": "Imported ",
    "已生成 ": "Generated ",
    "，选 CT117E 开发板点「编译」「烧录」": ", select the CT117E board and tap Compile → Flash",
    "还没有文件。点「＋ 文件」新建单个 .ino，或点「＋ 文件夹」建一个能放多个文件的文件夹。": "No files yet. Tap \"+ File\" to create a single .ino, or \"+ Folder\" to create a folder that can hold multiple files.",
    " 个文件": " files",
    "＋": "+",
    "往这个文件夹里加文件": "Add files to this folder",
    "已删除文件夹 ": "Deleted folder ",
    "新建文件夹": "New folder",
    "文件夹名，如 MyBlink": "Folder name, e.g. MyBlink",
    "文件名.ino，如 helper.ino": "File name.ino, e.g. helper.ino",
    "英文/数字/下划线，字母开头。会自动生成同名主文件 <文件夹名>.ino，之后可再往里加 .ino 文件，编译时一起参与。": "Letters/digits/underscore, starting with a letter. A main file <folder>.ino is created automatically; you can add more .ino files later and they compile together.",
    "可直接写文件名，也可带文件夹前缀（如 MyBlink/helper.ino）往文件夹里加文件。": "Enter a file name, or prefix it with a folder (e.g. MyBlink/helper.ino) to add a file into that folder.",
    "请输入文件夹名": "Enter a folder name",
    "创建失败": "Create failed",
    "已创建文件夹 ": "Created folder ",
    "请输入文件名": "Enter a file name",
    "已创建 ": "Created ",
    "开发板": "Board",
    "选择开发板": "Select board",
    "串口波特率": "Serial baud rate",
    "编译中…": "Compiling…",
    "编译": "Compile",
    "烧录中…": "Flashing…",
    "烧录": "Flash",
    "该板型的内置编译器尚未支持，可直接烧录 .bin 文件": "Built-in compiling is not supported for this board; flash a .bin file directly",
    "ESP32 系列工具": "ESP32 series tool",
    "蓝桥杯 CT117E 工具": "Lanqiao Cup CT117E tool",
    "STM32 系列工具": "STM32 series tool",
    "（": " (",
    " · 环境已就绪）": " · environment ready)",
    "（首次编译会自动下载 Python 约 29MB 并安装 ESP32 核心/工具链约 1.0~1.3GB，需联网）": " (first compile downloads Python ~29 MB and installs the ESP32 core/toolchain ~1.0~1.3 GB; network needed)",
    "（首次编译会自动下载约 115MB 的 STM32 编译环境）": " (first compile downloads the ~115 MB STM32 toolchain)",
    "请先打开一个 .ino 文件": "Open a .ino file first",
    "只能编译 .ino 草图文件": "Only .ino sketch files can be compiled",
    "正在编译中…": "Compiling…",
    "正在编译 ": "Compiling ",
    "▶ 编译 ": "▶ Compile ",
    "✗ 编译失败: ": "✗ Compile failed: ",
    "未知错误": "unknown error",
    "编译失败": "Compile failed",
    "✓ 编译成功  Flash ": "✓ Compiled OK  Flash ",
    "%)   用时 ": "%)   time ",
    "  已生成 HEX: ": "  HEX generated: ",
    "  已生成 BIN: ": "  BIN generated: ",
    "编译成功 · ": "Compile OK · ",
    "正在编译… ": "Compiling… ",
    " 分 ": " min ",
    "✓ 编译成功  ": "✓ Compiled OK  ",
    "用时 ": "time ",
    "  固件占用  Flash ": "  Firmware  Flash ",
    "  内存峰值 ": "  Peak memory ",
    "（占整机 ": " (of system ",
    "%）": "%)",
    "  峰值进程 ": "  Peak processes ",
    " 个": "",
    "  编译开销  CPU 平均 ": "  Compile cost  CPU avg ",
    "%（": "% (",
    " 核）": " cores)",
    "  CPU 时间 ": "  CPU time ",
    "正在烧录中…": "Flashing…",
    "请先打开要烧录的文件": "Open the file to flash first",
    "请选择开发板": "Select a board",
    "该板型暂不支持编译，请直接烧录 .bin/.hex 镜像": "Compiling is not supported for this board; flash a .bin/.hex image directly",
    "▶ 烧录 ": "▶ Flash ",
    "无法开始烧录": "Cannot start flashing",
    "烧录失败": "Flash failed",
    "正在编译并烧录…": "Compiling and flashing…",
    "只能烧录 .ino（自动编译）或 .bin / .hex 镜像文件": "Can only flash .ino (auto-compile) or .bin / .hex image files",
    "正在烧录…": "Flashing…",
    "正在烧录… ": "Flashing… ",
    " 字节)": " bytes)",
    "烧录完成": "Flash complete",
    "烧录完成 ✓": "Flash complete ✓",
    "✗ 烧录失败: ": "✗ Flash failed: ",
    "打开": "Open",
    "[串口已关闭]": "[Serial closed]",
    "打开串口失败": "Failed to open serial port",
    "关闭": "Close",
    "[串口已打开 ": "[Serial open ",
    "[串口已断开": "[Serial disconnected",
    "晶振 · 仅蓝桥杯 CT117E 支持": "Crystal · CT117E only",
    "晶振 · 未识别（先点识别）": "Crystal · not detected (tap Detect)",
    "晶振 · ": "Crystal · ",
    "外部": "Ext",
    "内部": "Int",
    "切换晶振 ▾": "Crystal ▾",
    "请先点「识别」检测晶振": "Tap \"Detect\" to detect the crystal first",
    "外部晶振 HSE": "External HSE",
    "内部晶振 HSI": "Internal HSI",
    "切换晶振（自动生成对应文件夹）": "Switch crystal (creates a matching folder)",
    "编译/烧录中，请稍候…": "Compiling/flashing, please wait…",
    "切换失败": "Switch failed",
    "✗ 切换晶振失败: ": "✗ Crystal switch failed: ",
    "✓ 已切换晶振：": "✓ Crystal switched: ",
    "打开已有文件夹 ": "opened existing folder ",
    "已生成文件夹 ": "created folder ",
    "（时钟配置 ": " (clock config ",
    "）": ")",
    "  直接往这个文件夹里新建 / 导入程序即可，编译时会自动带上时钟配置。": "  Create/import programs in this folder directly; the clock config is included automatically at compile time.",
    "✗ 检测失败: ": "✗ Detection failed: ",
    "✗ 检测未通过：": "✗ Detection not passed: ",
    "检测未通过": "Detection not passed",
    "▶ 自动识别开发板…": "▶ Auto-detecting board…",
    "✗ 识别启动失败: ": "✗ Failed to start detection: ",
    "✓ 已自动选择：": "✓ Auto-selected: ",
    "已识别 ": "Detected ",
    "识别到的板子暂不支持": "The detected board is not supported yet",
    "未识别到开发板，沿用当前选择": "No board detected; keeping the current selection",
    "✓ 板子检测通过": "✓ Board check passed",
    "：": ": ",
    "检测通过": "Check passed",
    "板子检测通过": "Board check passed",
    "板子检测未通过": "Board check not passed",
    "ℹ 已按检测到的芯片把开发板切换为：": "ℹ Board switched to the detected chip: ",
    "正在检测…": "Checking…",
    "──────── 检测 ────────": "──────── Detect ────────",
    "▶ 检测开发板：读开发板 + 读芯片（板子需已连接，不会擦写）": "▶ Probing board: read board + chip (board must be connected; nothing is erased or written)",
    "检测启动失败": "Failed to start detection",
    "无法打开图片选择器": "Cannot open image picker",
    "选一张图片，自动生成 LCD 显示代码": "Pick an image to generate LCD display code",
    "开发板: ": "Board: ",
    "⚠ 上次启动崩溃（已记录，可发给开发者）：\n": "⚠ Last launch crashed (logged; you can send it to the developer):\n",
    "PocketMCU 4.1.3 已就绪。只内置三个系列工具包：ESP32 系列（arduino-cli + ESP32 核心 → USB 串口 ROM Bootloader 烧录）、STM32 系列（arduino-cli + ST 核心 → CMSIS-DAP SWD 通用烧录）、蓝桥杯 CT117E-M4（G431 专用 SWD 烧录）。选哪个系列的开发板，就调用哪个系列的工具。": "PocketMCU 4.1.3 ready. Three series toolkits built in: ESP32 series (arduino-cli + ESP32 core → USB serial ROM Bootloader), STM32 series (arduino-cli + ST core → CMSIS-DAP SWD flashing), Lanqiao Cup CT117E-M4 (G431 dedicated SWD flashing). Whichever board series you pick, its own toolkit is used.",
    "用法：☰ 选择/新建 .ino（或「＋ 文件夹」建多文件草图）→ 选择开发板 → 编译 → 用 OTG 连接开发板后点烧录。": "Usage: ☰ pick/create a .ino (or \"+ Folder\" for a multi-file sketch) → select board → Compile → connect the board via OTG and tap Flash.",
    "⚠ 当前不在 PocketMCU App 中，无法访问文件和烧录功能。": "⚠ Not running inside the PocketMCU App; files and flashing are unavailable.",
    "语言：中文 → English": "Language: English → 中文",
    "正在切换语言，App 将自动重启…": "Switching language, restarting the app…"
  };
  function L10n(s) {
    if (LANG !== 'en') return s;
    var v = EN_TEXT[s];
    return v !== undefined ? v : s;
  }

  var B = window.PocketMCU;
  var cm = null;
  var files = [];          // 扁平文件 [{name, size}]
  var folders = [];        // 文件夹草图 [{name, files:[{name,size,main}]}]
  var current = null;      // 当前文件路径："Blink.ino" 或 "MyBlink/MyBlink.ino"
  var dialogMode = 'file'; // 'file' | 'folder'
  var boards = [];         // [{key, label, canCompile}]
  var board = null;        // 当前板型 key
  var dirty = false;
  var saveTimer = null;
  var monitorOn = false;
  var flashing = false;
  var compiling = false;
  var compileCb = null;
  var pendingDelete = null; // 待确认删除的文件名
  var lastFlashPct = -1;

  // 晶振（仅 CT117E / STM32G431）：识别到板子并检测过外部晶振后才能切换
  var crystalKnown = false;     // 本次是否已识别过晶振（未识别时按钮灰色禁用）
  var crystalHseOk = false;     // 外部 24MHz 晶振是否起振
  var crystalPresets = [];
  var crystalKey = null;
  try { crystalKey = localStorage.getItem('pocketmcu.crystal') || null; } catch (e) {}

  var $ = function (id) { return document.getElementById(id); };
  var outEl, monEl, statusEl, cursorEl, toastTimer = null;

  // ---------------- 工具 ----------------
  function log(el, text, cls) {
    var line = document.createElement('span');
    if (cls) line.className = cls;
    line.textContent = text + '\n';
    el.appendChild(line);
    el.scrollTop = el.scrollHeight;
    // 限制输出长度
    if (el.childNodes.length > 600) el.removeChild(el.firstChild);
  }
  function out(text, cls) { log(outEl, text, cls); }
  function mon(text, cls) { log(monEl, text, cls); }
  function setStatus(text, cls) {
    statusEl.textContent = text;
    statusEl.className = cls || '';
  }
  function toast(text) {
    var t = $('toast');
    t.textContent = text;
    t.classList.add('show');
    clearTimeout(toastTimer);
    toastTimer = setTimeout(function () { t.classList.remove('show'); }, 2200);
  }
  function callBridge(name, args) {
    args = args || [];
    try {
      if (!B) return JSON.stringify({ ok: false, error: L10n('桥接未初始化（请用 PocketMCU App 打开）') });
      switch (name) {
        case 'listFiles': return B.listFiles();
        case 'readFile': return B.readFile(String(args[0]));
        case 'writeFile': return B.writeFile(String(args[0]), String(args[1]));
        case 'newFile': return B.newFile(String(args[0]));
        case 'newFolder': return B.newFolder(String(args[0]));
        case 'deleteFile': return B.deleteFile(String(args[0]));
        case 'deleteFolder': return B.deleteFolder(String(args[0]));
        case 'importFolder': return B.importFile(String(args[0] || ''));
        case 'listBoards': return B.listBoards();
        case 'compileFile': return B.compileFile(String(args[0]), String(args[1] || ''));
        case 'flashFile': return B.flashFile(String(args[0]), String(args[1]));
        case 'stopFlash': return B.stopFlash();
        case 'openMonitor': return B.openMonitor(parseInt(args[0], 10) || 9600);
        case 'closeMonitor': return B.closeMonitor();
        case 'importFile': return B.importFile(String(args[0] || ''));
        case 'crystalPresets': return B.crystalPresets();
        case 'useCrystal': return B.useCrystal(String(args[0] || ''));
        case 'importImage': return B.importImage();
        case 'setLanguage': return B.setLanguage(String(args[0] || 'zh'));
        case 'preflight': return B.preflight(String(args[0] || ''));
        case 'probeBoard': return B.probeBoard(String(args[0] || ''));
        case 'autoDetect': return B.autoDetect();
        default: return JSON.stringify({ ok: false, error: L10n('未知桥接方法 ') + name });
      }
    } catch (e) {
      return JSON.stringify({ ok: false, error: String(e) });
    }
  }
  function parse(s) { try { return JSON.parse(s); } catch (e) { return { ok: false, error: L10n('返回数据解析失败: ') + s }; } }
  function b64ToBytes(b64) {
    var bin = atob(b64);
    var arr = new Uint8Array(bin.length);
    for (var i = 0; i < bin.length; i++) arr[i] = bin.charCodeAt(i);
    return arr;
  }
  function extOf(name) { var i = name.lastIndexOf('.'); return i < 0 ? '' : name.substring(i + 1).toLowerCase(); }
  function baseName(name) { var i = name.lastIndexOf('.'); return i < 0 ? name : name.substring(0, i); }
  function fileNameOf(path) { var i = path.lastIndexOf('/'); return i < 0 ? path : path.substring(i + 1); }
  function folderOf(path) { var i = (path || '').indexOf('/'); return i < 0 ? null : path.substring(0, i); }
  function pathOf(folder, file) { return folder ? folder + '/' + file : file; }

  // ---------------- 输出面板高度（可上下拖动） ----------------
  function initPanelResizer() {
    var rz = $('panelResizer'), panel = $('panel');
    if (!rz || !panel) return;
    var KEY = 'pocketmcu.panelH';
    var MIN_H = 72, MIN_EDITOR = 96;

    function maxH() {
      // 顶栏 46 + 状态条 24 + 拖动条 16 + 编辑区至少留 96
      return Math.max(MIN_H, window.innerHeight - 46 - 24 - 16 - MIN_EDITOR);
    }
    function apply(h) {
      h = Math.max(MIN_H, Math.min(maxH(), Math.round(h)));
      panel.style.height = h + 'px';
      if (cm) cm.refresh();
      return h;
    }
    function save() {
      try { localStorage.setItem(KEY, String(Math.round(panel.getBoundingClientRect().height))); } catch (e) {}
    }

    // 恢复上次拖好的高度
    var saved = 0;
    try { saved = parseFloat(localStorage.getItem(KEY) || '0'); } catch (e) {}
    if (saved > 0) apply(saved);

    function reset() {
      panel.style.height = '';
      try { localStorage.removeItem(KEY); } catch (e) {}
      if (cm) cm.refresh();
    }
    var dragging = false, startY = 0, startH = 0, pid = null, lastDown = 0;

    rz.addEventListener('pointerdown', function (e) {
      var now = Date.now();
      if (now - lastDown < 320) {          // 双击/双指快速点两下 = 恢复默认
        lastDown = 0;
        reset();
        return;
      }
      lastDown = now;
      dragging = true; startY = e.clientY; startH = panel.getBoundingClientRect().height;
      pid = e.pointerId;
      rz.classList.add('dragging');
      try { rz.setPointerCapture(pid); } catch (err) {}
      e.preventDefault();
    });
    rz.addEventListener('pointermove', function (e) {
      if (!dragging) return;
      apply(startH + (startY - e.clientY));   // 往上拖 = 面板变高
      e.preventDefault();
    });
    function end() {
      if (!dragging) return;
      dragging = false;
      rz.classList.remove('dragging');
      try { if (pid !== null) rz.releasePointerCapture(pid); } catch (err) {}
      save();
      if (cm) cm.refresh();
    }
    rz.addEventListener('pointerup', end);
    rz.addEventListener('pointercancel', end);
    rz.addEventListener('dblclick', reset);
    window.addEventListener('resize', function () {
      if (panel.getBoundingClientRect().height > maxH()) apply(maxH());
    });
  }

  // ---------------- 编辑器 ----------------
  function initEditor() {
    cm = CodeMirror.fromTextArea($('code'), {
      mode: 'text/x-c++src',
      theme: 'pocket',
      lineNumbers: true,
      lineWrapping: true,
      indentUnit: 2,
      tabSize: 2,
      indentWithTabs: false,
      electricChars: false,
      autoCloseBrackets: true,
      matchBrackets: true,
      styleActiveLine: true,
      extraKeys: {
        Tab: function (cm) {
          if (cm.somethingSelected()) cm.indentSelection('add');
          else cm.replaceSelection('  ', 'end');
        },
        'Shift-Tab': function (cm) { cm.indentSelection('subtract'); }
      }
    });
    cm.on('change', function () {
      dirty = true;
      updateCursor();
      clearTimeout(saveTimer);
      saveTimer = setTimeout(saveCurrent, 600);
    });
    cm.on('cursorActivity', updateCursor);
  }
  function updateCursor() {
    if (!cm) return;
    var c = cm.getCursor();
    cursorEl.textContent = L10n('行 ') + (c.line + 1) + L10n(', 列 ') + (c.ch + 1);
  }

  function saveCurrent() {
    if (!current || !dirty) return;
    clearTimeout(saveTimer);
    var r = parse(callBridge('writeFile', [current, cm.getValue()]));
    if (r.ok) dirty = false;
    else toast(L10n('保存失败: ') + (r.error || ''));
  }

  function openFile(name) {
    if (flashing) { toast(L10n('烧录中，请稍候…')); return; }
    if (name === current) { closeDrawer(); return; }
    saveCurrent();
    var r = parse(callBridge('readFile', [name]));
    if (!r.ok) { toast(L10n('读取失败: ') + (r.error || '')); return; }
    current = name;
    dirty = false;
    cm.setValue(r.content || '');
    cm.clearHistory();
    cm.setCursor({ line: 0, ch: 0 });
    // 重置撤销栈到当前内容
    cm.clearHistory();
    lastFlashPct = -1;
    renderFiles();
    closeDrawer();
    setStatus(L10n('已打开 ') + name);
    var canCompile = boards.some(function (b) { return b.key === board && b.canCompile; });
    $('btnCompile').disabled = !(canCompile && extOf(name) === 'ino');
  }

  // ---------------- 文件抽屉 ----------------
  function allPaths() {
    var a = files.map(function (f) { return f.name; });
    folders.forEach(function (d) {
      (d.files || []).forEach(function (f) { a.push(d.name + '/' + f.name); });
    });
    return a;
  }

  function refreshFiles(cb) {
    var r = parse(callBridge('listFiles', []));
    files = r.files || [];
    folders = r.folders || [];
    renderFiles();
    if (cb) cb();
    // 当前文件已不存在 → 自动打开第一个
    var paths = allPaths();
    if (current && paths.indexOf(current) < 0) current = null;
    if (!current && paths.length > 0) {
      var pick = null;
      // 优先打开文件夹草图的主文件，其次扁平 .ino
      for (var i = 0; i < folders.length && !pick; i++) {
        (folders[i].files || []).forEach(function (f) { if (f.main) pick = folders[i].name + '/' + f.name; });
      }
      if (!pick) {
        var firstIno = files.filter(function (f) { return extOf(f.name) === 'ino'; })[0] || files[0];
        if (firstIno) pick = firstIno.name;
      }
      if (pick) openFile(pick);
    }
  }

  function makeFileItem(path, label, size, active, isMain, inFolder) {
    var item = document.createElement('div');
    item.className = 'file-item' + (inFolder ? ' sub' : '') + (active ? ' active' : '');
    var ext = extOf(path);
    if (isMain) {
      var badge = document.createElement('span');
      badge.className = 'badge main-tag';
      badge.textContent = L10n('主');
      item.appendChild(badge);
    } else if (ext === 'hex' || ext === 'bin') {
      var b2 = document.createElement('span');
      b2.className = 'badge';
      b2.textContent = ext.toUpperCase();
      item.appendChild(b2);
    } else if (ext && ext !== 'ino') {
      var b3 = document.createElement('span');
      b3.className = 'badge';
      b3.textContent = ext.toUpperCase();
      item.appendChild(b3);
    }
    var nm = document.createElement('span');
    nm.className = 'fname';
    nm.textContent = label;
    item.appendChild(nm);
    var sz = document.createElement('span');
    sz.className = 'fsize';
    sz.textContent = size > 1024 ? (size / 1024).toFixed(1) + 'K' : size + 'B';
    item.appendChild(sz);
    var del = document.createElement('button');
    del.className = 'del' + (pendingDelete === path ? ' warn' : '');
    del.textContent = pendingDelete === path ? L10n('确认删除') : '✕';
    del.addEventListener('click', function (ev) {
      ev.stopPropagation();
      if (pendingDelete !== path) {
        pendingDelete = path;
        renderFiles();
        return;
      }
      pendingDelete = null;
      var r = parse(callBridge('deleteFile', [path]));
      if (!r.ok) { toast(L10n('删除失败: ') + (r.error || '')); return; }
      if (current === path) { current = null; dirty = false; }
      toast(L10n('已删除 ') + label);
      refreshFiles();
    });
    item.appendChild(del);
    item.addEventListener('click', function () { pendingDelete = null; openFile(path); });
    return item;
  }

  function folderMain(folder) {
    var d = folders.filter(function (x) { return x.name === folder; })[0];
    if (!d) return null;
    var m = (d.files || []).filter(function (f) { return f.main; })[0] || (d.files || [])[0];
    return m ? folder + '/' + m.name : null;
  }

  // 文件夹操作：新建文件 / 导入文件 / 打开主文件
  function openFolderActions(folder) {
    openSheet({
      title: folder + '/',
      action: true,
      items: [
        { value: 'new', title: L10n('新建文件'), sub: L10n('在这个文件夹里新建 .ino / .h / .cpp') },
        { value: 'import', title: L10n('导入文件'), sub: L10n('从手机存储选一个文件放进这个文件夹') },
        { value: 'open', title: L10n('打开主文件'), sub: folder + '.ino' }
      ],
      onPick: function (v) {
        if (v === 'new') { openDialog('file', folder + '/'); return; }
        if (v === 'import') { importTo(folder); return; }
        var p = folderMain(folder);
        if (p) openFile(p); else toast(L10n('这个文件夹是空的'));
      }
    });
  }

  function importTo(folder) {
    var r = parse(callBridge(folder ? 'importFolder' : 'importFile', folder ? [folder] : []));
    if (!r.ok) toast(r.error || L10n('无法打开文件选择器'));
    else if (folder) toast(L10n('选择要放进 ') + folder + L10n('/ 的文件'));
  }

  window.onFileImported = function (path) {
    refreshFiles(function () { if (path) openFile(path); });
    toast(L10n('已导入 ') + path);
  };

  // 图片转代码完成：刷新列表并打开生成的草图
  window.onImageConverted = function (path) {
    refreshFiles(function () { if (path) openFile(path); });
    toast(L10n('已生成 ') + path + L10n('，选 CT117E 开发板点「编译」「烧录」'));
  };

  function renderFiles() {
    var list = $('fileList');
    list.innerHTML = '';
    if (files.length === 0 && folders.length === 0) {
      var empty = document.createElement('div');
      empty.style.cssText = 'padding:20px 14px;color:#8b949e;font-size:13px;';
      empty.textContent = L10n('还没有文件。点「＋ 文件」新建单个 .ino，或点「＋ 文件夹」建一个能放多个文件的文件夹。');
      list.appendChild(empty);
      return;
    }
    // 文件夹草图
    folders.forEach(function (d) {
      var key = 'dir:' + d.name;
      var head = document.createElement('div');
      head.className = 'folder-head';
      var ico = document.createElement('span');
      ico.className = 'folder-ico';
      ico.textContent = '▾';
      head.appendChild(ico);
      var nm = document.createElement('span');
      nm.className = 'fname';
      nm.textContent = d.name + '/';
      head.appendChild(nm);
      var cnt = document.createElement('span');
      cnt.className = 'fsize';
      cnt.textContent = (d.files || []).length + L10n(' 个文件');
      head.appendChild(cnt);
      var add = document.createElement('button');
      add.className = 'del';
      add.textContent = L10n('＋');
      add.title = L10n('往这个文件夹里加文件');
      add.addEventListener('click', function (ev) {
        ev.stopPropagation();
        openFolderActions(d.name);
      });
      head.appendChild(add);
      var del = document.createElement('button');
      del.className = 'del' + (pendingDelete === key ? ' warn' : '');
      del.textContent = pendingDelete === key ? L10n('确认删除') : '✕';
      del.addEventListener('click', function (ev) {
        ev.stopPropagation();
        if (pendingDelete !== key) { pendingDelete = key; renderFiles(); return; }
        pendingDelete = null;
        var r = parse(callBridge('deleteFolder', [d.name]));
        if (!r.ok) { toast(L10n('删除失败: ') + (r.error || '')); return; }
        if (folderOf(current) === d.name) { current = null; dirty = false; }
        toast(L10n('已删除文件夹 ') + d.name);
        refreshFiles();
      });
      head.appendChild(del);
      head.addEventListener('click', function () {
        pendingDelete = null;
        var main = (d.files || []).filter(function (f) { return f.main; })[0] || (d.files || [])[0];
        if (main) openFile(d.name + '/' + main.name);
      });
      list.appendChild(head);
      (d.files || []).forEach(function (f) {
        var p = d.name + '/' + f.name;
        list.appendChild(makeFileItem(p, f.name, f.size, p === current, !!f.main, true));
      });
    });
    // 扁平文件
    files.forEach(function (f) {
      list.appendChild(makeFileItem(f.name, f.name, f.size, f.name === current, false, false));
    });
  }

  function openDrawer() { $('btnNew').disabled = flashing; $('btnNewFolder').disabled = flashing; syncCrystalBtn(); $('drawerMask').classList.remove('hidden'); refreshFiles(); }
  function closeDrawer() { $('drawerMask').classList.add('hidden'); }
  window.closeOverlays = function () {
    if (!$('dialogMask').classList.contains('hidden')) { closeDialog(); return true; }
    if (!$('drawerMask').classList.contains('hidden')) { closeDrawer(); return true; }
    return false;
  };

  // ---------------- 新建文件对话框 ----------------
  function openDialog(mode, prefill) {
    dialogMode = mode || 'file';
    var inp = $('dialogInput');
    $('dialogTitle').textContent = dialogMode === 'folder' ? L10n('新建文件夹') : L10n('新建文件');
    inp.value = prefill || (dialogMode === 'folder' ? '' : '');
    inp.placeholder = dialogMode === 'folder' ? L10n('文件夹名，如 MyBlink') : L10n('文件名.ino，如 helper.ino');
    var msg = $('dialogMsg');
    if (dialogMode === 'folder') {
      msg.textContent = L10n('英文/数字/下划线，字母开头。会自动生成同名主文件 <文件夹名>.ino，之后可再往里加 .ino 文件，编译时一起参与。');
    } else {
      msg.textContent = L10n('可直接写文件名，也可带文件夹前缀（如 MyBlink/helper.ino）往文件夹里加文件。');
    }
    msg.className = '';
    $('dialogMask').classList.remove('hidden');
    setTimeout(function () {
      inp.focus();
      try { inp.setSelectionRange(inp.value.length, inp.value.length); } catch (e) {}
    }, 60);
  }
  function closeDialog() { $('dialogMask').classList.add('hidden'); }
  function confirmDialog() {
    var name = $('dialogInput').value.trim();
    var msg = $('dialogMsg');
    if (dialogMode === 'folder') {
      if (!name) { msg.textContent = L10n('请输入文件夹名'); msg.className = 'err'; return; }
      var rf = parse(callBridge('newFolder', [name]));
      if (!rf.ok) { msg.textContent = rf.error || L10n('创建失败'); msg.className = 'err'; return; }
      closeDialog();
      var fname = rf.name;
      var main = rf.main || (fname + '.ino');
      toast(L10n('已创建文件夹 ') + fname + '/');
      refreshFiles(function () {
        openFile(fname + '/' + main);
        openFolderActions(fname);
      });
      return;
    }
    if (!name) { msg.textContent = L10n('请输入文件名'); msg.className = 'err'; return; }
    if (name.indexOf('.') < 0) name += '.ino';
    var r = parse(callBridge('newFile', [name]));
    if (!r.ok) { msg.textContent = r.error || L10n('创建失败'); msg.className = 'err'; return; }
    closeDialog();
    refreshFiles(function () { openFile(r.name || name); });
    toast(L10n('已创建 ') + (r.name || name));
  }

  // ---------------- 底部选择弹层 ----------------
  // opts: { title, grid, items:[{value,title,sub,badge,badgeCls}], value, onPick(value) }
  function openSheet(opts) {
    var list = $('sheetList');
    var mask = $('sheetMask');
    $('sheetTitle').textContent = opts.title || '';
    list.className = 'sheet-list' + (opts.grid ? ' grid' : '');
    list.innerHTML = '';
    (opts.items || []).forEach(function (it) {
      var row = document.createElement('button');
      row.type = 'button';
      row.className = 'sheet-item' + (String(it.value) === String(opts.value) ? ' selected' : '');
      row.setAttribute('role', opts.action ? 'button' : 'radio');
      if (!opts.action) row.setAttribute('aria-checked', String(it.value) === String(opts.value) ? 'true' : 'false');
      if (it.badge) {
        var bd = document.createElement('span');
        bd.className = 'si-badge ' + (it.badgeCls || 'stm');
        bd.textContent = it.badge;
        row.appendChild(bd);
      }
      var body = document.createElement('span');
      body.className = 'si-body';
      var t = document.createElement('span');
      t.className = 'si-title';
      t.textContent = it.title;
      body.appendChild(t);
      if (it.sub) {
        var sb = document.createElement('span');
        sb.className = 'si-sub';
        sb.textContent = it.sub;
        body.appendChild(sb);
      }
      row.appendChild(body);
      if (!opts.action) {
        var ck = document.createElement('span');
        ck.className = 'si-check';
        ck.textContent = '✓';
        row.appendChild(ck);
      }
      row.addEventListener('click', function () {
        closeSheet();
        if (opts.onPick) opts.onPick(it.value);
      });
      list.appendChild(row);
    });
    mask.classList.remove('hidden');
    // 让当前选中项滚到可见区域
    setTimeout(function () {
      var cur = list.querySelector('.sheet-item.selected');
      if (cur && cur.scrollIntoView) cur.scrollIntoView({ block: 'center' });
    }, 0);
  }
  function closeSheet() { $('sheetMask').classList.add('hidden'); }

  // "蓝桥杯 CT117E-M4 (STM32G431RBT6)" -> { title:"蓝桥杯 CT117E-M4", sub:"STM32G431RBT6" }
  function splitLabel(label) {
    var m = /^(.*?)\s*[（(]([^()（）]*)[)）]\s*$/.exec(label || '');
    if (m) return { title: m[1], sub: m[2] };
    // "ESP32 系列 · ESP32-S3" -> { title:"ESP32 系列", sub:"ESP32-S3" }
    var d = /^(.*?)\s*·\s*(.*)$/.exec(label || '');
    if (d) return { title: d[1], sub: d[2] };
    return { title: label || '', sub: '' };
  }
  function boardBadge(label) {
    if (/ESP/.test(label)) return { text: 'ESP', cls: 'esp' };
    if (/蓝桥杯|CT117E/.test(label)) return { text: 'CT117E', cls: 'ct' };
    return { text: 'STM32', cls: 'stm' };
  }
  function syncBoardBtn() {
    var b = boards.filter(function (x) { return x.key === board; })[0];
    $('boardBtnText').textContent = b ? splitLabel(b.label).title : L10n('开发板');
  }
  function syncBaudBtn() {
    $('baudBtnText').textContent = $('baudSel').value || '9600';
  }
  function openBoardSheet() {
    openSheet({
      title: L10n('选择开发板'),
      value: board,
      items: boards.map(function (b) {
        var sp = splitLabel(b.label);
        var bg = boardBadge(b.label);
        return { value: b.key, title: sp.title, sub: sp.sub, badge: bg.text, badgeCls: bg.cls };
      }),
      onPick: function (v) {
        var sel = $('boardSel');
        if (sel.value === v) return;
        sel.value = v;
        sel.dispatchEvent(new Event('change'));
      }
    });
  }
  function openBaudSheet() {
    var sel = $('baudSel');
    var items = [];
    for (var i = 0; i < sel.options.length; i++) {
      items.push({ value: sel.options[i].value, title: sel.options[i].textContent, sub: 'bps' });
    }
    openSheet({
      title: L10n('串口波特率'),
      grid: true,
      value: sel.value,
      items: items,
      onPick: function (v) {
        sel.value = v;
        syncBaudBtn();
      }
    });
  }

  // ---------------- 板型 ----------------
  function initBoards() {
    var r = parse(callBridge('listBoards', []));
    boards = r.boards || [];
    var sel = $('boardSel');
    sel.innerHTML = '';
    boards.forEach(function (b) {
      var o = document.createElement('option');
      o.value = b.key;
      o.textContent = b.label;
      sel.appendChild(o);
    });
    var saved = null;
    try { saved = localStorage.getItem('pocketmcu.board'); } catch (e) {}
    if (saved && boards.some(function (b) { return b.key === saved; })) board = saved;
    else board = boards.length ? boards[0].key : null;
    if (board) sel.value = board;
    onBoardChanged();
    syncBoardBtn();
  }
  function updateButtons() {
    var b = boards.filter(function (x) { return x.key === board; })[0];
    var canCompile = !!(b && b.canCompile);
    var isIno = current && extOf(current) === 'ino';
    $('btnCompile').disabled = !(canCompile && isIno) || compiling || flashing;
    $('btnCompile').textContent = compiling ? L10n('编译中…') : L10n('编译');
    $('btnFlash').disabled = flashing || compiling || !b || !(canCompile || b.protocol === 'ESP' || extOf(current || '') === 'bin' || extOf(current || '') === 'hex');
    $('btnFlash').textContent = flashing ? L10n('烧录中…') : L10n('烧录');
    if (b && !b.canCompile) {
      $('btnCompile').title = L10n('该板型的内置编译器尚未支持，可直接烧录 .bin 文件');
    } else {
      $('btnCompile').title = '';
    }
  }
  function boardToolName(b) {
    if (!b) return '';
    if (b.seriesTool) return b.seriesTool;
    if (b.protocol === 'ESP') return L10n('ESP32 系列工具');
    return b.key === 'ct117e' ? L10n('蓝桥杯 CT117E 工具') : L10n('STM32 系列工具');
  }
  function boardEnvHint(b) {
    if (!b) return '';
    if (b.prootReady) return L10n('（') + boardToolName(b) + L10n(' · 环境已就绪）');
    if (b.protocol === 'ESP') return L10n('（首次编译会自动下载 Python 约 29MB 并安装 ESP32 核心/工具链约 1.0~1.3GB，需联网）');
    if (b.key === 'stm32') return L10n('（首次编译会自动下载约 115MB 的 STM32 编译环境）');
    return L10n('（首次编译会自动下载约 115MB 的 STM32 编译环境）');
  }
  function onBoardChanged() { updateButtons(); syncBoardBtn(); syncCrystalBtn(); }

  // ---------------- 编译 ----------------
  function doCompile(silent, onDone) {
    saveCurrent();
    if (!current) { toast(L10n('请先打开一个 .ino 文件')); return null; }
    if (extOf(current) !== 'ino') { toast(L10n('只能编译 .ino 草图文件')); return null; }
    if (compiling) { toast(L10n('正在编译中…')); return null; }
    var b = boards.filter(function (x) { return x.key === board; })[0];
    setStatus(L10n('正在编译 ') + current + ' …');
    if (!silent) {
      out(L10n('▶ 编译 ') + current + '   [' + (boardLabel(board)) + ' · ' + boardToolName(b) + ']', 'log-accent');
      switchTab('out');
    }
    if (b && b.asyncCompile) {
      // STM32：后端 proot + arduino-cli 异步编译，结果通过 onCompileEvent 推送
      compiling = true;
      compileCb = onDone || null;
      window.__lastCompileStage = null;
      updateButtons();
      var ar = parse(callBridge('compileFile', [current, board]));
      if (!ar.ok) {
        compiling = false; compileCb = null; updateButtons();
        out(L10n('✗ 编译失败: ') + (ar.error || L10n('未知错误')), 'log-err');
        setStatus(L10n('编译失败'), 'err'); toast(L10n('编译失败'));
        if (onDone) onDone(ar);
        return ar;
      }
      return null;
    }
    var t0 = Date.now();
    var r = parse(callBridge('compileFile', [current, board || '']));
    if (!r.ok) {
      out(L10n('✗ 编译失败: ') + (r.error || L10n('未知错误')), 'log-err');
      setStatus(L10n('编译失败'), 'err');
      toast(L10n('编译失败'));
      if (onDone) onDone(r);
      return r;
    }
    var cap = capOf(board);
    out(L10n('✓ 编译成功  Flash ') + r.flashBytes + ' B / ' + fmtSize(cap.flash) + ' (' + (r.flashBytes * 100 / cap.flash).toFixed(1)
      + '%)   RAM ' + r.ramBytes + ' B / ' + fmtSize(cap.ram) + ' (' + (r.ramBytes * 100 / cap.ram).toFixed(1)
      + L10n('%)   用时 ') + fmtMs(r.timeMs || (Date.now() - t0)), 'log-ok');
    if (r.hexPath) out(L10n('  已生成 HEX: ') + r.hexPath, 'log-info');
    if (r.binPath) out(L10n('  已生成 BIN: ') + r.binPath, 'log-info');
    setStatus(L10n('编译成功 · ') + r.flashBytes + ' B Flash · ' + r.ramBytes + ' B RAM', 'ok');
    updateButtons();
    if (onDone) onDone(r);
    return r;
  }

  window.onCompileEvent = function (ev) {
    if (typeof ev === 'string') { try { ev = JSON.parse(ev); } catch (e) { return; } }
    if (!ev) return;
    switch (ev.type) {
      case 'log':
        out(ev.text, ev.level === 'error' ? 'log-err' : 'log-info');
        break;
      case 'stage': {
        var total = ev.total || 0;
        var pct = total > 0 ? Math.floor(ev.done * 100 / total) : -1;
        if (ev.stage && ev.stage !== window.__lastCompileStage) {
          window.__lastCompileStage = ev.stage;
          out('  ' + ev.stage + (pct >= 0 ? ' ' + pct + '%' : ''), 'log-info');
        }
        if (pct >= 0) setStatus(L10n('正在编译… ') + (ev.stage || '') + ' ' + pct + '%');
        break;
      }
      case 'done': {
        compiling = false;
        window.__lastCompileStage = null;
        var st = printCompileStats(ev);
        out(L10n('  已生成 BIN: ') + (ev.binPath || ('build/' + ev.name + '.bin')), 'log-info');
        setStatus(L10n('编译成功 · ') + st.flashBytes + ' B Flash · ' + st.ramBytes + ' B RAM', 'ok');
        updateButtons();
        var cb = compileCb; compileCb = null;
        if (cb) cb({ ok: true, flashBytes: st.flashBytes, ramBytes: st.ramBytes, timeMs: ev.timeMs, name: ev.name });
        break;
      }
      case 'error': {
        compiling = false;
        window.__lastCompileStage = null;
        out(L10n('✗ 编译失败: ') + (ev.error || L10n('未知错误')), 'log-err');
        setStatus(L10n('编译失败'), 'err');
        toast(L10n('编译失败'));
        updateButtons();
        var cb2 = compileCb; compileCb = null;
        if (cb2) cb2({ ok: false, error: ev.error });
        break;
      }
    }
  };
  // 各板型的 Flash / RAM 容量（字节），用于算占用百分比
  var BOARD_CAP = {
    esp32: { flash: 4194304, ram: 327680 },
    esp32s2: { flash: 4194304, ram: 327680 },
    esp32s3: { flash: 8388608, ram: 536870912 },
    esp32c3: { flash: 4194304, ram: 409600 },
    esp32c6: { flash: 4194304, ram: 524288 },
    ct117e: { flash: 131072, ram: 32768 },
    stm32: { flash: 2097152, ram: 131072 }
  };

  function capOf(key) { return BOARD_CAP[key] || BOARD_CAP.esp32; }

  function fmtSize(b) {
    if (b >= 1048576) return (b / 1048576).toFixed(2) + ' MB';
    if (b >= 1024) return (b / 1024).toFixed(1) + ' KB';
    return b + ' B';
  }

  function fmtMs(ms) {
    if (!ms || ms < 1000) return (ms || 0) + ' ms';
    if (ms < 60000) return (ms / 1000).toFixed(1) + ' s';
    return Math.floor(ms / 60000) + L10n(' 分 ') + Math.round(ms % 60000 / 1000) + ' s';
  }

  /** 编译完成后的统计块：固件占用 + 编译开销（CPU/内存）。 */
  function printCompileStats(ev) {
    var cap = capOf(board);
    var fb = ev.flashBytes || 0, rb = ev.ramBytes || 0;
    var name = ((ev.displayName || (ev.name ? ev.name + '.ino' : '')) ? (ev.displayName || (ev.name + '.ino')) + '  ' : '');
    out(L10n('✓ 编译成功  ') + name + L10n('用时 ') + fmtMs(ev.timeMs), 'log-ok');
    out(L10n('  固件占用  Flash ') + fmtSize(fb) + ' / ' + fmtSize(cap.flash)
      + ' (' + (fb * 100 / cap.flash).toFixed(1) + '%)'
      + '   RAM ' + fmtSize(rb) + ' / ' + fmtSize(cap.ram)
      + ' (' + (rb * 100 / cap.ram).toFixed(1) + '%)', 'log-info');
    if (ev.cpuPercent > 0) {
      var cores = ev.cores || 1;
      var avgCores = ev.cpuSeconds && ev.timeMs ? (ev.cpuSeconds / (ev.timeMs / 1000)) : 0;
      var mem = L10n('  内存峰值 ') + (ev.peakRssKb / 1024).toFixed(1) + ' MB'
        + (ev.totalMemKb ? L10n('（占整机 ') + (ev.peakRssKb * 100 / ev.totalMemKb).toFixed(1) + L10n('%）') : '')
        + (ev.peakProcs ? L10n('  峰值进程 ') + ev.peakProcs + L10n(' 个') : '');
      out(L10n('  编译开销  CPU 平均 ') + ev.cpuPercent + L10n('%（') + avgCores.toFixed(2) + ' / ' + cores + L10n(' 核）')
        + L10n('  CPU 时间 ') + (ev.cpuSeconds || 0) + ' s', 'log-info');
      out(mem, 'log-info');
    }
    return { flashBytes: fb, ramBytes: rb };
  }

  function boardLabel(key) {
    var b = boards.filter(function (x) { return x.key === key; })[0];
    return b ? b.label : key;
  }

  // ---------------- 烧录 ----------------
  function doFlash() {
    if (flashing) { toast(L10n('正在烧录中…')); return; }
    // 烧录前先自动识别板子：识别到什么就按什么烧，不用手选
    runAutoDetect(function () { doFlashInner(); }, true);
  }

  function doFlashInner() {
    if (flashing) { toast(L10n('正在烧录中…')); return; }
    saveCurrent();
    if (!current) { toast(L10n('请先打开要烧录的文件')); return; }
    var ext = extOf(current);
    var b = boards.filter(function (x) { return x.key === board; })[0];
    if (!b) { toast(L10n('请选择开发板')); return; }
    if (ext === 'ino') {
      if (!b.canCompile) { toast(L10n('该板型暂不支持编译，请直接烧录 .bin/.hex 镜像')); return; }
      if (b.asyncCompile) {
        // STM32：后端在烧录任务里「先编译再烧录」，直接发起
        out(L10n('▶ 烧录 ') + current + ' → ' + b.label + '   [' + boardToolName(b) + ']', 'log-accent');
        switchTab('out');
        lastFlashPct = -1;
        var r0 = parse(callBridge('flashFile', [current, board]));
        if (!r0.ok) { out('✗ ' + (r0.error || L10n('无法开始烧录')), 'log-err'); setStatus(L10n('烧录失败'), 'err'); return; }
        flashing = true;
        updateButtons();
        setStatus(L10n('正在编译并烧录…'));
        return;
      }
      var c = doCompile(true);
      if (!c || !c.ok) { switchTab('out'); return; }
      out(L10n('▶ 烧录 ') + current + ' → ' + b.label + '   [' + boardToolName(b) + ']', 'log-accent');
    } else if (ext === 'bin' || ext === 'hex') {
      out(L10n('▶ 烧录 ') + current + ' → ' + b.label + '   [' + boardToolName(b) + ']', 'log-accent');
    } else {
      toast(L10n('只能烧录 .ino（自动编译）或 .bin / .hex 镜像文件'));
      return;
    }
    switchTab('out');
    lastFlashPct = -1;
    var r = parse(callBridge('flashFile', [current, board]));
    if (!r.ok) {
      out('✗ ' + (r.error || L10n('无法开始烧录')), 'log-err');
      setStatus(L10n('烧录失败'), 'err');
      return;
    }
    flashing = true;
    updateButtons();
    setStatus(L10n('正在烧录…'));
  }

  window.onFlashEvent = function (ev) {
    if (typeof ev === 'string') { try { ev = JSON.parse(ev); } catch (e) { return; } }
    if (!ev) return;
    switch (ev.type) {
      case 'log':
        out(ev.text, ev.level === 'error' ? 'log-err' : 'log-info');
        break;
      case 'stage': {
        var total = ev.total || 0;
        var pct = total > 0 ? Math.floor(ev.done * 100 / total) : -1;
        if (ev.stage && ev.stage !== window.__lastStage) { window.__lastStage = ev.stage; out('  ' + ev.stage + (pct >= 0 ? ' ' + pct + '%' : ''), 'log-info'); }
        else if (pct >= 0 && pct !== lastFlashPct) {
          lastFlashPct = pct;
          // 更新状态条百分比
          setStatus(L10n('正在烧录… ') + pct + '% (' + ev.done + '/' + total + L10n(' 字节)'));
        }
        break;
      }
      case 'done':
        flashing = false;
        window.__lastStage = null;
        updateButtons();
        out('✓ ' + (ev.text || L10n('烧录完成')), 'log-ok');
        setStatus(L10n('烧录完成 ✓'), 'ok');
        toast(L10n('烧录完成'));
        break;
      case 'error':
        flashing = false;
        window.__lastStage = null;
        updateButtons();
        out(L10n('✗ 烧录失败: ') + (ev.text || ev.error || L10n('未知错误')), 'log-err');
        setStatus(L10n('烧录失败'), 'err');
        toast(L10n('烧录失败'));
        break;
    }
  };

  // ---------------- 串口监视器 ----------------
  function toggleMonitor() {
    if (monitorOn) {
      callBridge('closeMonitor', []);
      monitorOn = false;
      $('btnMon').textContent = L10n('打开');
      mon(L10n('[串口已关闭]'), 'log-info');
      return;
    }
    var baud = parseInt($('baudSel').value, 10) || 9600;
    var r = parse(callBridge('openMonitor', [baud]));
    if (!r.ok) { toast(r.error || L10n('打开串口失败')); mon('✗ ' + (r.error || L10n('打开串口失败')), 'log-err'); switchTab('mon'); return; }
    monitorOn = true;
    $('btnMon').textContent = L10n('关闭');
    mon(L10n('[串口已打开 ') + r.device + ' @ ' + baud + ' bps]', 'log-accent');
    switchTab('mon');
  }

  var monDecoder = null;
  window.onSerialData = function (b64) {
    try {
      if (!monDecoder) monDecoder = new TextDecoder('utf-8');
      var bytes = b64ToBytes(b64);
      var text = monDecoder.decode(bytes, { stream: true });
      if (text) mon(text);
    } catch (e) { /* 忽略解码错误 */ }
  };
  window.onSerialClosed = function (reason) {
    if (!monitorOn) return;
    monitorOn = false;
    $('btnMon').textContent = L10n('打开');
    mon(L10n('[串口已断开') + (reason ? ': ' + reason : '') + ']', 'log-warn');
  };

  // ---------------- 语言（中文 / English） ----------------
  function localizeHtml() {
    document.documentElement.lang = LANG === 'en' ? 'en' : 'zh-CN';
    if (LANG !== 'en') return;
    var els = document.querySelectorAll('[data-en]');
    for (var i = 0; i < els.length; i++) els[i].textContent = els[i].getAttribute('data-en');
    var ph = document.querySelectorAll('[data-en-ph]');
    for (var j = 0; j < ph.length; j++) ph[j].placeholder = ph[j].getAttribute('data-en-ph');
    var btn = $('btnLang');
    if (btn) btn.textContent = 'Language: English → 中文';
  }
  function toggleLanguage() {
    var next = LANG === 'en' ? 'zh' : 'en';
    try { localStorage.setItem('pocketmcu.lang', next); } catch (e) {}
    toast(L10n('正在切换语言，App 将自动重启…'));
    callBridge('setLanguage', [next]);
  }

  // ---------------- 晶振（CT117E / STM32G431） ----------------
  function loadCrystalPresets() {
    if (crystalPresets.length || !B) return;
    var r = parse(callBridge('crystalPresets', []));
    if (r.ok && r.presets) crystalPresets = r.presets;
  }
  function crystalPreset(key) {
    for (var i = 0; i < crystalPresets.length; i++) if (crystalPresets[i].key === key) return crystalPresets[i];
    return null;
  }
  /** 刷新抽屉底部「晶振」按钮：未识别 = 灰色禁用；已识别 = 显示当前主频数字（如 170MHz 外部）。 */
  function syncCrystalBtn() {
    var btn = $('btnCrystal');
    if (!btn) return;
    loadCrystalPresets();
    if (!crystalKnown || board !== 'ct117e') {
      btn.disabled = true;
      btn.classList.remove('crystal-on');
      btn.textContent = crystalKnown ? L10n('晶振 · 仅蓝桥杯 CT117E 支持') : L10n('晶振 · 未识别（先点识别）');
      return;
    }
    if (!crystalKey || !crystalPreset(crystalKey)) crystalKey = 'hsi_170';
    var p = crystalPreset(crystalKey);
    if (p && p.needHse && !crystalHseOk) { crystalKey = 'hsi_170'; p = crystalPreset(crystalKey); }
    btn.disabled = false;
    btn.classList.add('crystal-on');
    btn.textContent = p ? (L10n('晶振 · ') + p.mhz + 'MHz ' + (p.needHse ? L10n('外部') : L10n('内部')) + ' ▾') : L10n('切换晶振 ▾');
  }
  /** 识别事件里带回的晶振检测结果。 */
  function applyCrystalInfo(ev) {
    if (!ev) return;
    if (ev.hseTested) {
      crystalKnown = true;
      crystalHseOk = !!ev.hseOk;
    } else if (ev.type === 'detect' || ev.type === 'done') {
      crystalKnown = false;
      crystalHseOk = false;
    }
    syncCrystalBtn();
  }
  function openCrystalSheet() {
    if (!crystalKnown || board !== 'ct117e') { toast(L10n('请先点「识别」检测晶振')); return; }
    loadCrystalPresets();
    var items = crystalPresets.filter(function (p) { return !p.needHse || crystalHseOk; })
      .map(function (p) {
        return { value: p.key, title: p.mhz + 'MHz', sub: (p.needHse ? L10n('外部晶振 HSE') : L10n('内部晶振 HSI')) + ' · ' + p.folder + '/' };
      });
    openSheet({
      title: L10n('切换晶振（自动生成对应文件夹）'),
      grid: true,
      value: crystalKey,
      items: items,
      onPick: function (key) { chooseCrystal(key); }
    });
  }
  function chooseCrystal(key) {
    if (flashing || compiling) { toast(L10n('编译/烧录中，请稍候…')); return; }
    var r = parse(callBridge('useCrystal', [key]));
    if (!r.ok) { toast(r.error || L10n('切换失败')); out(L10n('✗ 切换晶振失败: ') + (r.error || ''), 'log-err'); return; }
    crystalKey = key;
    try { localStorage.setItem('pocketmcu.crystal', key); } catch (e) {}
    syncCrystalBtn();
    out(L10n('✓ 已切换晶振：') + r.label + ' → ' + (r.existed ? L10n('打开已有文件夹 ') : L10n('已生成文件夹 ')) + r.folder + '/'
      + L10n('（时钟配置 ') + r.config + L10n('）'), 'log-ok');
    out(L10n('  直接往这个文件夹里新建 / 导入程序即可，编译时会自动带上时钟配置。'), 'log-info');
    toast((r.existed ? L10n('已打开 ') : L10n('已生成 ')) + r.folder + '/');
    refreshFiles(function () { if (r.main) openFile(r.main); });
  }

  // ---------------- 检测 ----------------
  var checking = false;

  function checkMark(level) { return level >= 2 ? '✗ ' : level === 1 ? '⚠ ' : '✓ '; }
  function checkCls(level) { return level >= 2 ? 'log-err' : level === 1 ? 'log-warn' : 'log-ok'; }

  /** 打印一次环境自检结果，返回是否可以继续。同步、很快。 */
  function printEnvCheck(header) {
    var r = parse(callBridge('preflight', [board || '']));
    if (!r.ok) { out(L10n('✗ 检测失败: ') + (r.error || L10n('未知错误')), 'log-err'); return false; }
    if (header) out(header, 'log-accent');
    (r.items || []).forEach(function (it) {
      out(checkMark(it.level) + it.label + ' — ' + it.detail, checkCls(it.level));
    });
    if (r.fatal) {
      out(L10n('✗ 检测未通过：') + (r.reason || ''), 'log-err');
      setStatus(L10n('检测未通过'), 'err');
      toast(L10n('检测未通过'));
      return false;
    }
    return true;
  }

  /** 自动识别：插上板子后不用手选板型。cb(okToProceed) 在识别结束时调用。 */
  var detecting = false, detectCb = null, detectSilent = true;

  function runAutoDetect(cb, silent) {
    detectSilent = !!silent;
    if (detecting) { if (cb) detectCb = cb; return; }
    detecting = true;
    if (cb) detectCb = cb;
    if (!detectSilent) { switchTab('out'); out(L10n('▶ 自动识别开发板…'), 'log-accent'); }
    var r = parse(callBridge('autoDetect', []));
    if (!r.ok) {
      detecting = false;
      if (!detectSilent) out(L10n('✗ 识别启动失败: ') + (r.error || ''), 'log-err');
      var f = detectCb; detectCb = null;
      if (f) f(false);
    }
  }

  function applyDetectedBoard(ev) {
    if (ev.supported && ev.boardKey) {
      var sel = $('boardSel');
      if (sel.value !== ev.boardKey) {
        sel.value = ev.boardKey;
        sel.dispatchEvent(new Event('change'));
      }
      out(L10n('✓ 已自动选择：') + boardLabel(ev.boardKey) + L10n('（') + (ev.chip || '') + L10n('）'), 'log-ok');
      if (!detectSilent) toast(L10n('已识别 ') + (ev.chip || L10n('开发板')));
      setStatus(L10n('已识别 ') + (ev.chip || L10n('开发板')));
    } else if (ev.found) {
      out('⚠ ' + (ev.detail || L10n('识别到的板子暂不支持')), 'log-warn');
    } else {
      out('ℹ ' + (ev.detail || L10n('未识别到开发板，沿用当前选择')), 'log-info');
    }
  }

  window.onPreflightEvent = function (ev) {
    if (!ev) return;
    if (ev.type === 'detect') {
      detecting = false;
      applyDetectedBoard(ev);
      applyCrystalInfo(ev);
      var cb0 = detectCb; detectCb = null;
      if (cb0) cb0(!!(ev.found && ev.supported));
      updateButtons();
      return;
    }
    if (ev.type === 'log') { out(ev.text, ev.level === 'err' ? 'log-err' : ev.level === 'warn' ? 'log-warn' : ev.level === 'accent' ? 'log-accent' : 'log-info'); return; }
    if (ev.type === 'done') {
      checking = false;
      applyCrystalInfo(ev);
      updateButtons();
      if (ev.ok) {
        out(L10n('✓ 板子检测通过') + (ev.chip ? L10n('：') + ev.chip : ''), 'log-ok');
        setStatus(L10n('检测通过'));
        toast(L10n('板子检测通过'));
      } else {
        out('✗ ' + (ev.error || L10n('板子检测未通过')), 'log-err');
        if (ev.suggestBoardKey && $('boardSel').value !== ev.suggestBoardKey
            && boards.some(function (x) { return x.key === ev.suggestBoardKey; })) {
          $('boardSel').value = ev.suggestBoardKey;
          $('boardSel').dispatchEvent(new Event('change'));
          out(L10n('ℹ 已按检测到的芯片把开发板切换为：') + boardLabel(ev.suggestBoardKey), 'log-accent');
        }
        setStatus(L10n('检测未通过'), 'err');
        toast(L10n('检测未通过'));
      }
    }
  };

  /** 面板上的「检测」按钮：环境自检 + （STM32）读芯片 ID。 */
  function runCheck() {
    if (checking) { toast(L10n('正在检测…')); return; }
    switchTab('out');
    out(L10n('──────── 检测 ────────'), 'log-accent');
    if (!printEnvCheck()) return;
    runAutoDetect(null, false);
    var b = boards.filter(function (x) { return x.key === board; })[0];
    if (b) {
      out(L10n('▶ 检测开发板：读开发板 + 读芯片（板子需已连接，不会擦写）'), 'log-accent');
      var p = parse(callBridge('probeBoard', [board || '']));
      if (!p.ok) { out('✗ ' + (p.error || L10n('检测启动失败')), 'log-err'); return; }
      checking = true;
      updateButtons();
    }
  }

  // ---------------- 其它 UI ----------------
  function switchTab(name) {
    document.querySelectorAll('.tab').forEach(function (t) {
      t.classList.toggle('active', t.getAttribute('data-tab') === name);
    });
    outEl.classList.toggle('hidden', name !== 'out');
    monEl.classList.toggle('hidden', name !== 'mon');
  }

  window.onFilesChanged = function (msg) {
    refreshFiles();
    if (msg) toast(msg);
  };
  window.onToast = function (msg) { toast(msg); };

  function bind() {
    outEl = $('out'); monEl = $('mon'); statusEl = $('statusText'); cursorEl = $('cursorPos');

    $('btnMenu').addEventListener('click', openDrawer);
    $('drawerMask').addEventListener('click', function (e) { if (e.target === $('drawerMask')) closeDrawer(); });
    $('btnNew').addEventListener('click', function () { openDialog('file', ''); });
    $('btnNewFolder').addEventListener('click', function () { openDialog('folder', ''); });
    $('dialogCancel').addEventListener('click', closeDialog);
    $('dialogOk').addEventListener('click', confirmDialog);
    $('dialogInput').addEventListener('keydown', function (e) { if (e.key === 'Enter') confirmDialog(); });
    $('dialogMask').addEventListener('click', function (e) { if (e.target === $('dialogMask')) closeDialog(); });

    $('btnImport').addEventListener('click', function () {
      if (flashing) { toast(L10n('烧录中，请稍候…')); return; }
      importTo(null);
    });

    $('btnImgCode').addEventListener('click', function () {
      if (flashing) { toast(L10n('烧录中，请稍候…')); return; }
      var r = parse(callBridge('importImage', []));
      if (!r.ok) toast(r.error || L10n('无法打开图片选择器'));
      else toast(L10n('选一张图片，自动生成 LCD 显示代码'));
    });

    $('btnCrystal').addEventListener('click', openCrystalSheet);
    $('btnLang').addEventListener('click', toggleLanguage);
    $('btnCheck').addEventListener('click', runCheck);
    $('boardBtn').addEventListener('click', openBoardSheet);
    $('baudBtn').addEventListener('click', openBaudSheet);
    $('sheetClose').addEventListener('click', closeSheet);
    $('sheetMask').addEventListener('click', function (e) { if (e.target === $('sheetMask')) closeSheet(); });
    syncBaudBtn();

    $('boardSel').addEventListener('change', function () {
      board = this.value;
      try { localStorage.setItem('pocketmcu.board', board); } catch (e) {}
      onBoardChanged();
      var b = boards.filter(function (x) { return x.key === board; })[0];
      if (b) out(L10n('开发板: ') + b.label + boardEnvHint(b), 'log-info');
    });

    $('btnCompile').addEventListener('click', function () { doCompile(false); });
    $('btnFlash').addEventListener('click', doFlash);
    $('btnMon').addEventListener('click', toggleMonitor);
    $('btnClear').addEventListener('click', function () {
      var active = document.querySelector('.tab.active').getAttribute('data-tab');
      var el = active === 'out' ? outEl : monEl;
      el.innerHTML = '';
    });
    document.querySelectorAll('.tab').forEach(function (t) {
      t.addEventListener('click', function () { switchTab(t.getAttribute('data-tab')); });
    });

    document.addEventListener('keydown', function (e) {
      if (e.key === 'Escape') { closeSheet(); closeDialog(); }
    });

    // 离开页面时保存
    document.addEventListener('visibilitychange', function () {
      if (document.hidden) saveCurrent();
    });
  }

  // ---------------- 启动 ----------------
  function boot() {
    localizeHtml();
    bind();
    initEditor();
    initPanelResizer();
    initBoards();
    try {
      var lc = PocketMCU.lastCrash();
      if (lc) out(L10n('⚠ 上次启动崩溃（已记录，可发给开发者）：\n') + lc, 'log-warn');
    } catch (e) {}
    out(L10n('PocketMCU 4.1.3 已就绪。只内置三个系列工具包：ESP32 系列（arduino-cli + ESP32 核心 → USB 串口 ROM Bootloader 烧录）、STM32 系列（arduino-cli + ST 核心 → CMSIS-DAP SWD 通用烧录）、蓝桥杯 CT117E-M4（G431 专用 SWD 烧录）。选哪个系列的开发板，就调用哪个系列的工具。'), 'log-accent');
    out(L10n('用法：☰ 选择/新建 .ino（或「＋ 文件夹」建多文件草图）→ 选择开发板 → 编译 → 用 OTG 连接开发板后点烧录。'), 'log-info');
    if (!B) {
      out(L10n('⚠ 当前不在 PocketMCU App 中，无法访问文件和烧录功能。'), 'log-err');
      return;
    }
    refreshFiles();
    syncCrystalBtn();
    // 开机静默识别一次：板子插着就自动选好板型
    setTimeout(function () { runAutoDetect(null, true); }, 600);
  }

  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', boot);
  else boot();
})();