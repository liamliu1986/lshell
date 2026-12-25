// 知了 · SMARTCHAT studio 应用图标 —— 构建与导出脚本
// 用法：node build.js
// 依赖：本机 Chrome（可用环境变量 CHROME_PATH 覆盖路径）

const fs = require('fs');
const path = require('path');
const zlib = require('zlib');
const { execFileSync } = require('child_process');
const { pathToFileURL } = require('url');

const ROOT = __dirname;
const PROJECT_ROOT = path.resolve(ROOT, '..', '..');
const SVG_DIR = path.join(ROOT, 'svg');
const PNG_DIR = path.join(ROOT, 'png');
const BUILD_DIR = path.join(ROOT, '.build');
const ANDROID_RES = path.join(PROJECT_ROOT, 'android', 'app', 'src', 'main', 'res');
const CHROME = process.env.CHROME_PATH || 'C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe';
const PROFILE = path.join(BUILD_DIR, 'chrome-profile');

const ICON_SIZES = [1024, 512, 256, 128, 64, 48, 32, 24, 16];
const GLYPH_SIZES = [512, 256, 128, 64, 32, 24, 16];
const ICO_SIZES = [16, 24, 32, 48, 64, 128, 256];
const ANDROID_DENSITIES = [
  ['mdpi', 48],
  ['hdpi', 72],
  ['xhdpi', 96],
  ['xxhdpi', 144],
  ['xxxhdpi', 192],
];
const ANDROID_FOREGROUND_DENSITIES = [
  ['mdpi', 108],
  ['hdpi', 162],
  ['xhdpi', 216],
  ['xxhdpi', 324],
  ['xxxhdpi', 432],
];

// ---------- 图形定义（1024 画布） ----------

const DEFS = `  <defs>
    <linearGradient id="zl-bg" x1="0" y1="0" x2="1024" y2="1024" gradientUnits="userSpaceOnUse">
      <stop offset="0" stop-color="#081627"/>
      <stop offset="0.52" stop-color="#0E4B66"/>
      <stop offset="1" stop-color="#6366F1"/>
    </linearGradient>
    <radialGradient id="zl-glow" cx="290" cy="210" r="640" gradientUnits="userSpaceOnUse">
      <stop offset="0" stop-color="#FFFFFF" stop-opacity="0.20"/>
      <stop offset="1" stop-color="#FFFFFF" stop-opacity="0"/>
    </radialGradient>
    <linearGradient id="zl-wing-fill" x1="0" y1="0" x2="520" y2="0" gradientUnits="userSpaceOnUse">
      <stop offset="0" stop-color="#FFFFFF" stop-opacity="0.46"/>
      <stop offset="1" stop-color="#FFFFFF" stop-opacity="0.14"/>
    </linearGradient>
    <linearGradient id="zl-wing-edge" x1="0" y1="0" x2="520" y2="0" gradientUnits="userSpaceOnUse">
      <stop offset="0" stop-color="#FFFFFF" stop-opacity="0.92"/>
      <stop offset="1" stop-color="#FFFFFF" stop-opacity="0.48"/>
    </linearGradient>
    <path id="zl-wing" d="M0 0 C 60 -62, 290 -62, 470 -26 C 500 -18, 520 -10, 520 0 C 520 10, 500 18, 470 26 C 290 62, 60 62, 0 0 Z"/>
    <g id="zl-veins" fill="none" stroke-linecap="round">
      <path d="M0 0 C 80 -34, 260 -40, 500 -4"/>
      <path d="M0 0 C 150 4, 340 2, 500 0"/>
      <path d="M0 0 C 100 30, 270 36, 420 20"/>
      <path d="M190 -27 L 200 1"/>
      <path d="M330 -20 L 336 1"/>
      <path d="M172 2 L 164 22"/>
      <path d="M302 2 L 296 18"/>
    </g>
  </defs>`;

// 蝉：头部 + 触角 + 双翼（半透明带翅脉）+ 提示符 >_
const MARK = `  <g transform="translate(0,52)">
    <g transform="translate(512,300) rotate(48)">
      <use href="#zl-wing" fill="url(#zl-wing-fill)" stroke="url(#zl-wing-edge)" stroke-width="9"/>
      <use href="#zl-veins" stroke="#FFFFFF" stroke-opacity="0.55" stroke-width="7"/>
    </g>
    <g transform="translate(512,300) rotate(132) scale(1,-1)">
      <use href="#zl-wing" fill="url(#zl-wing-fill)" stroke="url(#zl-wing-edge)" stroke-width="9"/>
      <use href="#zl-veins" stroke="#FFFFFF" stroke-opacity="0.55" stroke-width="7"/>
    </g>
    <g fill="none" stroke="#FFFFFF" stroke-width="22" stroke-linecap="round">
      <path d="M480 214 L 458 166"/>
      <path d="M544 214 L 566 166"/>
    </g>
    <rect x="432" y="206" width="160" height="104" rx="52" fill="#FFFFFF"/>
    <g fill="none" stroke="#FFFFFF" stroke-width="80" stroke-linecap="round" stroke-linejoin="round">
      <path d="M372 470 L 500 598 L 372 726"/>
      <path d="M566 726 L 694 726"/>
    </g>
  </g>`;

const TILE_ROUNDED = `  <rect width="1024" height="1024" rx="232" fill="url(#zl-bg)"/>
  <rect width="1024" height="1024" rx="232" fill="url(#zl-glow)"/>
  <rect x="1.5" y="1.5" width="1021" height="1021" rx="230.5" fill="none" stroke="#FFFFFF" stroke-opacity="0.16" stroke-width="3"/>`;

const TILE_FULL = `  <rect width="1024" height="1024" fill="url(#zl-bg)"/>
  <rect width="1024" height="1024" fill="url(#zl-glow)"/>`;

function svgDoc(body, title) {
  return `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 1024 1024" width="1024" height="1024" role="img" aria-label="${title}">
${DEFS}
${body}
</svg>
`;
}

// Android Adaptive Icon 的关键内容应落在中心安全区。使用比 1024 更大的
// viewBox 等效缩小图形，避免圆形/水滴蒙版裁切翼尖和触角。
const ADAPTIVE_SCALE = 0.8;
const ADAPTIVE_VIEW_SIZE = 1024 / ADAPTIVE_SCALE;
const ADAPTIVE_VIEW_X = 512 - ADAPTIVE_VIEW_SIZE / 2;
const ADAPTIVE_VIEW_Y = 500 - ADAPTIVE_VIEW_SIZE / 2;

function adaptiveForegroundSvg(title) {
  return `<svg xmlns="http://www.w3.org/2000/svg" viewBox="${ADAPTIVE_VIEW_X} ${ADAPTIVE_VIEW_Y} ${ADAPTIVE_VIEW_SIZE} ${ADAPTIVE_VIEW_SIZE}" width="1024" height="1024" role="img" aria-label="${title}">
${DEFS}
${MARK}
</svg>
`;
}

// ---------- PNG 读写 ----------

// Chrome 在 Windows 上有最小窗口尺寸，小于约 500px 的视口会被撑开导致截图被裁。
// 因此统一用 1024×1024 视口渲染，把 SVG 按目标尺寸放在左上角，再由脚本裁出目标尺寸。
const VIEWPORT = 1024;

function renderPng(svgText, size, outFile) {
  if (size > VIEWPORT) throw new Error(`目标尺寸 ${size} 超过渲染视口 ${VIEWPORT}`);
  const html = `<!doctype html><html><head><meta charset="utf-8"><style>html,body{margin:0;padding:0;background:transparent}svg{display:block;width:${size}px;height:${size}px}</style></head><body>${svgText}</body></html>`;
  const htmlFile = path.join(BUILD_DIR, `render-${size}.html`);
  fs.writeFileSync(htmlFile, html, 'utf8');
  const raw = path.join(BUILD_DIR, `raw-${size}.png`);
  if (fs.existsSync(raw)) fs.unlinkSync(raw);
  execFileSync(CHROME, [
    '--headless=new', '--disable-gpu', '--hide-scrollbars',
    '--virtual-time-budget=1500',
    '--default-background-color=00000000',
    `--user-data-dir=${PROFILE}`,
    `--window-size=${VIEWPORT},${VIEWPORT}`,
    `--screenshot=${raw}`,
    pathToFileURL(htmlFile).href,
  ], { stdio: 'ignore' });
  if (!fs.existsSync(raw)) throw new Error(`渲染失败：${outFile}`);

  const src = decodePng(raw);
  const rgba = Buffer.alloc(size * size * 4);
  for (let y = 0; y < size; y++) {
    for (let x = 0; x < size; x++) {
      const p = src.px(x, y);
      const o = (y * size + x) * 4;
      rgba[o] = p[0];
      rgba[o + 1] = p[1];
      rgba[o + 2] = p[2];
      rgba[o + 3] = p[3];
    }
  }
  fs.writeFileSync(outFile, encodePng(size, size, rgba));
}

const CRC_TABLE = (() => {
  const t = new Uint32Array(256);
  for (let n = 0; n < 256; n++) {
    let c = n;
    for (let k = 0; k < 8; k++) c = c & 1 ? 0xEDB88320 ^ (c >>> 1) : c >>> 1;
    t[n] = c >>> 0;
  }
  return t;
})();

function crc32(buf) {
  let c = 0xFFFFFFFF;
  for (let i = 0; i < buf.length; i++) c = CRC_TABLE[(c ^ buf[i]) & 0xFF] ^ (c >>> 8);
  return (c ^ 0xFFFFFFFF) >>> 0;
}

function encodePng(w, h, rgba) {
  const chunk = (type, data) => {
    const len = Buffer.alloc(4);
    len.writeUInt32BE(data.length);
    const td = Buffer.concat([Buffer.from(type, 'ascii'), data]);
    const crc = Buffer.alloc(4);
    crc.writeUInt32BE(crc32(td));
    return Buffer.concat([len, td, crc]);
  };
  const ihdr = Buffer.alloc(13);
  ihdr.writeUInt32BE(w, 0);
  ihdr.writeUInt32BE(h, 4);
  ihdr[8] = 8;
  ihdr[9] = 6;
  const stride = w * 4 + 1;
  const raw = Buffer.alloc(stride * h);
  for (let y = 0; y < h; y++) {
    raw[y * stride] = 0;
    rgba.copy(raw, y * stride + 1, y * w * 4, (y + 1) * w * 4);
  }
  return Buffer.concat([
    Buffer.from([0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A]),
    chunk('IHDR', ihdr),
    chunk('IDAT', zlib.deflateSync(raw, { level: 9 })),
    chunk('IEND', Buffer.alloc(0)),
  ]);
}

function decodePng(file) {
  const buf = fs.readFileSync(file);
  let pos = 8, idat = [], w = 0, h = 0, colorType = 0;
  while (pos < buf.length) {
    const len = buf.readUInt32BE(pos);
    const type = buf.toString('ascii', pos + 4, pos + 8);
    const data = buf.subarray(pos + 8, pos + 8 + len);
    if (type === 'IHDR') { w = data.readUInt32BE(0); h = data.readUInt32BE(4); colorType = data[9]; }
    else if (type === 'IDAT') idat.push(data);
    else if (type === 'IEND') break;
    pos += 12 + len;
  }
  const channels = colorType === 6 ? 4 : colorType === 2 ? 3 : 0;
  if (!channels) throw new Error(`不支持的 PNG 颜色类型 ${colorType}：${file}`);
  const raw = zlib.inflateSync(Buffer.concat(idat));
  const stride = w * channels;
  const out = Buffer.alloc(h * stride);
  for (let y = 0; y < h; y++) {
    const f = raw[y * (stride + 1)];
    const line = raw.subarray(y * (stride + 1) + 1, (y + 1) * (stride + 1));
    for (let x = 0; x < stride; x++) {
      const a = x >= channels ? out[y * stride + x - channels] : 0;
      const b = y > 0 ? out[(y - 1) * stride + x] : 0;
      const c = x >= channels && y > 0 ? out[(y - 1) * stride + x - channels] : 0;
      let v = line[x];
      if (f === 1) v += a;
      else if (f === 2) v += b;
      else if (f === 3) v += (a + b) >> 1;
      else if (f === 4) {
        const p = a + b - c;
        const pa = Math.abs(p - a), pb = Math.abs(p - b), pc = Math.abs(p - c);
        v += pa <= pb && pa <= pc ? a : pb <= pc ? b : c;
      }
      out[y * stride + x] = v & 255;
    }
  }
  return {
    w, h, channels, data: out,
    px(x, y) {
      const i = (y * w + x) * channels;
      return [out[i], out[i + 1], out[i + 2], channels === 4 ? out[i + 3] : 255];
    },
  };
}

// ---------- ICO ----------

function buildIco(pngFiles, outFile) {
  const entries = pngFiles.map((f) => {
    const buf = fs.readFileSync(f);
    return { data: buf, w: buf.readUInt32BE(16), h: buf.readUInt32BE(20) };
  });
  const header = Buffer.alloc(6);
  header.writeUInt16LE(0, 0);
  header.writeUInt16LE(1, 2);
  header.writeUInt16LE(entries.length, 4);
  const dir = Buffer.alloc(16 * entries.length);
  let offset = 6 + 16 * entries.length;
  entries.forEach((e, i) => {
    const o = i * 16;
    dir.writeUInt8(e.w >= 256 ? 0 : e.w, o);
    dir.writeUInt8(e.h >= 256 ? 0 : e.h, o + 1);
    dir.writeUInt8(0, o + 2);
    dir.writeUInt8(0, o + 3);
    dir.writeUInt16LE(1, o + 4);
    dir.writeUInt16LE(32, o + 6);
    dir.writeUInt32LE(e.data.length, o + 8);
    dir.writeUInt32LE(offset, o + 12);
    offset += e.data.length;
  });
  fs.writeFileSync(outFile, Buffer.concat([header, dir, ...entries.map((e) => e.data)]));
}

// ---------- 预览图 ----------

function buildPreview(iconSvg, glyphSvg, outFile) {
  const strip = (id) => [512, 256, 128, 64, 48, 32, 24, 16]
    .map((s) => `<svg class="p${s}" viewBox="0 0 1024 1024"><use href="#${id}"/></svg>`).join('');
  const html = `<!doctype html><html><head><meta charset="utf-8"><style>
    body{margin:0;font-family:"Segoe UI","Microsoft YaHei",sans-serif;background:#F4F5F9;color:#1B1C26}
    .head{padding:28px 40px 8px}
    .head h1{margin:0;font-size:26px;font-weight:600}
    .head p{margin:6px 0 0;font-size:14px;color:#6B6E80}
    .panel{margin:20px 40px;padding:36px;border-radius:24px;display:flex;align-items:flex-end;gap:28px;flex-wrap:wrap}
    .light{background:#FFFFFF;box-shadow:0 1px 3px rgba(20,20,40,.08)}
    .dark{background:#15161F}
    .tag{width:100%;font-size:13px;letter-spacing:.04em;color:#8A8EA3;margin-bottom:4px}
    .dark .tag{color:#6E7290}
    svg{display:block}
    .p512{width:256px;height:256px}.p256{width:128px;height:128px}.p128{width:96px;height:96px}
    .p64{width:64px;height:64px}.p48{width:48px;height:48px}.p32{width:32px;height:32px}
    .p24{width:24px;height:24px}.p16{width:16px;height:16px}
  </style></head><body>
  <svg width="0" height="0" style="position:absolute"><defs>
    <symbol id="ico" viewBox="0 0 1024 1024">${iconSvg.replace(/<svg[^>]*>/, '').replace(/<\/svg>\s*$/, '')}</symbol>
    <symbol id="gly" viewBox="0 0 1024 1024">${glyphSvg.replace(/<svg[^>]*>/, '').replace(/<\/svg>\s*$/, '').replace(/<defs>[\s\S]*?<\/defs>/, '')}</symbol>
  </defs></svg>
  <div class="head"><h1>知了 · SCterm</h1><p>SSH 智能运维客户端 · 应用图标预览（浅色 / 深色背景，512 → 16px）</p></div>
  <div class="panel light"><div class="tag">浅色背景</div>${strip('ico')}</div>
  <div class="panel dark"><div class="tag">深色背景</div>${strip('ico')}</div>
  <div class="panel dark"><div class="tag">透明底图形（托盘 / 单色场景）</div>${strip('gly')}</div>
  </body></html>`;
  const htmlFile = path.join(BUILD_DIR, 'preview.html');
  fs.writeFileSync(htmlFile, html, 'utf8');
  execFileSync(CHROME, [
    '--headless=new', '--disable-gpu', '--hide-scrollbars',
    '--virtual-time-budget=2000',
    `--user-data-dir=${PROFILE}`,
    '--window-size=1500,1560',
    `--screenshot=${outFile}`,
    pathToFileURL(htmlFile).href,
  ], { stdio: 'ignore' });
}

// ---------- 主流程 ----------

function main() {
  for (const d of [SVG_DIR, PNG_DIR, BUILD_DIR]) fs.mkdirSync(d, { recursive: true });
  for (const [density] of ANDROID_DENSITIES) {
    fs.mkdirSync(path.join(ANDROID_RES, `mipmap-${density}`), { recursive: true });
  }
  fs.mkdirSync(path.join(PROJECT_ROOT, 'packaging', 'linux'), { recursive: true });
  fs.mkdirSync(path.join(PROJECT_ROOT, 'src', 'main', 'resources'), { recursive: true });
  fs.mkdirSync(path.join(PROJECT_ROOT, 'installer'), { recursive: true });

  const iconSvg = svgDoc(`${TILE_ROUNDED}\n${MARK}`, '知了 · SCterm 应用图标');
  const fullSvg = svgDoc(`${TILE_FULL}\n${MARK}`, '知了 · SCterm 应用图标（满铺）');
  const glyphSvg = svgDoc(MARK, '知了 · SCterm 图形标（透明底）');
  const foregroundSvg = adaptiveForegroundSvg('知了 · SCterm Android 自适应图标前景');

  fs.writeFileSync(path.join(SVG_DIR, 'zhiliao-icon.svg'), iconSvg, 'utf8');
  fs.writeFileSync(path.join(SVG_DIR, 'zhiliao-icon-fullbleed.svg'), fullSvg, 'utf8');
  fs.writeFileSync(path.join(SVG_DIR, 'zhiliao-glyph.svg'), glyphSvg, 'utf8');
  fs.writeFileSync(path.join(SVG_DIR, 'zhiliao-adaptive-foreground.svg'), foregroundSvg, 'utf8');
  console.log('SVG 源文件已写入 svg/');

  const jobs = [];
  for (const s of ICON_SIZES) jobs.push([iconSvg, s, path.join(PNG_DIR, `icon-${s}.png`)]);
  for (const s of ICON_SIZES) jobs.push([fullSvg, s, path.join(PNG_DIR, `fullbleed-${s}.png`)]);
  for (const s of GLYPH_SIZES) jobs.push([glyphSvg, s, path.join(PNG_DIR, `glyph-${s}.png`)]);
  for (const [density, size] of ANDROID_DENSITIES) {
    jobs.push([fullSvg, size, path.join(ANDROID_RES, `mipmap-${density}`, 'ic_launcher.png')]);
  }
  for (const [density, size] of ANDROID_FOREGROUND_DENSITIES) {
    jobs.push([foregroundSvg, size, path.join(ANDROID_RES, `mipmap-${density}`, 'ic_launcher_foreground.png')]);
  }
  jobs.push([iconSvg, 256, path.join(PROJECT_ROOT, 'packaging', 'linux', 'scterm.png')]);
  jobs.push([iconSvg, 128, path.join(PROJECT_ROOT, 'src', 'main', 'resources', 'brand-mark-128.png')]);

  const problems = [];
  for (const [svg, size, out] of jobs) {
    renderPng(svg, size, out);
    const img = decodePng(out);
    const name = path.basename(out);
    const isFull = name.startsWith('fullbleed');
    if (img.w !== size || img.h !== size) problems.push(`${name} 尺寸 ${img.w}x${img.h} ≠ ${size}`);
    if (img.channels !== 4) problems.push(`${name} 缺少透明通道`);
    // 圆角图标与透明图形：左上角应基本透明；满铺/Android 图标：左上角应是深色渐变起点。
    const corner = img.px(0, 0);
    const isAndroidLauncher = out.includes(`${path.sep}mipmap-`) && name === 'ic_launcher.png';
    const isAdaptiveForeground = name === 'ic_launcher_foreground.png';
    if (isFull || isAndroidLauncher) {
      if (corner[3] !== 255) problems.push(`${name} 角落透明（alpha=${corner[3]}）`);
      if (corner[0] > 70 || corner[1] > 70 || corner[2] > 90) {
        problems.push(`${name} 角落不是深色渐变起点 rgb(${corner.slice(0, 3).join(',')})`);
      }
    } else if (!isAdaptiveForeground && corner[3] > 32) {
      problems.push(`${name} 角落不透明（alpha=${corner[3]}）`);
    }
    // 普通图标头部中心约在 (512,313)；Adaptive Icon 前景整体缩放并居中。
    const headX = isAdaptiveForeground
      ? (512 - ADAPTIVE_VIEW_X) / ADAPTIVE_VIEW_SIZE * 1024
      : 512;
    const headY = isAdaptiveForeground
      ? (313 - ADAPTIVE_VIEW_Y) / ADAPTIVE_VIEW_SIZE * 1024
      : 313;
    const head = img.px(Math.floor(headX / 1024 * size), Math.floor(headY / 1024 * size));
    if (head[3] < 235 || head[0] < 240 || head[1] < 240 || head[2] < 240) {
      problems.push(`${name} 头部位置不是实心白 rgba(${head.join(',')})`);
    }
    console.log(`  ${name.padEnd(20)} ${img.w}x${img.h} RGBA ✓`);
  }

  const icoPath = path.join(ROOT, 'zhiliao.ico');
  buildIco(ICO_SIZES.map((s) => path.join(PNG_DIR, `icon-${s}.png`)), icoPath);
  fs.copyFileSync(icoPath, path.join(PROJECT_ROOT, 'installer', 'scterm.ico'));
  console.log('zhiliao.ico 已生成，并同步到 installer/scterm.ico');

  buildPreview(iconSvg, glyphSvg, path.join(ROOT, 'preview.png'));
  console.log('preview.png 已生成');

  fs.rmSync(BUILD_DIR, { recursive: true, force: true });

  if (problems.length) {
    console.error('\n校验未通过：\n' + problems.join('\n'));
    process.exit(1);
  }
  console.log('\n全部导出完成，校验通过。');
}

main();
