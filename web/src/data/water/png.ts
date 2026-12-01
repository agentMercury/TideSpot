/**
 * 极简 PNG 像素读取器（CHG-93）—— 与 Android `core/data/water/PngPixelReader.kt` 等价。
 *
 * 仅用于 JRC Global Surface Water 瓦片（8-bit 真彩/灰度）。支持 colorType 6(RGBA)/2(RGB)/0(灰度)、
 * bitDepth 8；解析 IHDR + 拼接 IDAT + 解压（DecompressionStream，浏览器/Node18+ 通用）+
 * 逐扫描线反滤波（None/Sub/Up/Average/Paeth），最后取指定像素的**蓝通道**（JRC occurrence 编码于此）。
 *
 * 容错：任何解析异常返回 null（上层按「无结论」处理）；不做 CRC 校验（省时且非必需）。
 * 因为 DecompressionStream 是异步 API，本函数为 async（Android 端同步，仅实现差异，结果等价）。
 */

/** 取 (px,py) 处像素的蓝通道值（0..255）；解析失败/越界返回 null。 */
export async function blueAt(png: Uint8Array, px: number, py: number): Promise<number | null> {
  try {
    return await readBlue(png, px, py);
  } catch {
    return null;
  }
}

function readU32(buf: Uint8Array, at: number): number {
  return (
    ((buf[at] & 0xff) * 0x1000000) +
    ((buf[at + 1] & 0xff) << 16) +
    ((buf[at + 2] & 0xff) << 8) +
    (buf[at + 3] & 0xff)
  );
}

async function inflateZlib(data: Uint8Array): Promise<Uint8Array> {
  const ds = new DecompressionStream('deflate');
  const writer = ds.writable.getWriter();
  void writer.write(new Uint8Array(data));
  void writer.close();
  const chunks: Uint8Array[] = [];
  let total = 0;
  const reader = ds.readable.getReader();
  for (;;) {
    const { value, done } = await reader.read();
    if (done) break;
    if (value) {
      chunks.push(value as Uint8Array);
      total += (value as Uint8Array).length;
    }
  }
  const out = new Uint8Array(total);
  let off = 0;
  for (const c of chunks) {
    out.set(c, off);
    off += c.length;
  }
  return out;
}

function paeth(a: number, b: number, c: number): number {
  const p = a + b - c;
  const pa = Math.abs(p - a);
  const pb = Math.abs(p - b);
  const pc = Math.abs(p - c);
  return pa <= pb && pa <= pc ? a : pb <= pc ? b : c;
}

async function readBlue(png: Uint8Array, px: number, py: number): Promise<number | null> {
  if (png.length < 8) return null;
  const sig = [0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a];
  for (let i = 0; i < sig.length; i += 1) if ((png[i] & 0xff) !== sig[i]) return null;

  let pos = 8;
  let width = 0;
  let height = 0;
  let bitDepth = 8;
  let colorType = 6;
  const idatChunks: Uint8Array[] = [];
  while (pos + 8 <= png.length) {
    const len = readU32(png, pos);
    const type = new TextDecoder('ascii').decode(png.subarray(pos + 4, pos + 8));
    const dataStart = pos + 8;
    if (type === 'IHDR') {
      width = readU32(png, dataStart);
      height = readU32(png, dataStart + 4);
      bitDepth = png[dataStart + 8] & 0xff;
      colorType = png[dataStart + 9] & 0xff;
    } else if (type === 'IDAT') {
      idatChunks.push(png.subarray(dataStart, dataStart + len));
    } else if (type === 'IEND') {
      break;
    }
    pos = dataStart + len + 4; // skip data + CRC
  }
  if (width <= 0 || height <= 0 || bitDepth !== 8) return null;
  const channels = colorType === 6 ? 4 : colorType === 2 ? 3 : colorType === 0 ? 1 : colorType === 4 ? 2 : -1;
  if (channels < 0) return null;
  if (px < 0 || px >= width || py < 0 || py >= height) return null;

  // 拼接 IDAT 后再解压（zlib 流可能跨多个 IDAT）
  let idatLen = 0;
  for (const c of idatChunks) idatLen += c.length;
  const idat = new Uint8Array(idatLen);
  let idOff = 0;
  for (const c of idatChunks) {
    idat.set(c, idOff);
    idOff += c.length;
  }
  const inflated = await inflateZlib(idat);

  const stride = width * channels;
  let prev = new Uint8Array(stride);
  let cur = new Uint8Array(stride);
  let off = 0;
  for (let y = 0; y < height; y += 1) {
    if (off >= inflated.length) return null;
    const filter = inflated[off++];
    if (off + stride > inflated.length) return null;
    for (let x = 0; x < stride; x += 1) {
      const raw = inflated[off + x] & 0xff;
      const a = x >= channels ? cur[x - channels] & 0xff : 0;
      const b = prev[x] & 0xff;
      const c = x >= channels ? prev[x - channels] & 0xff : 0;
      let v: number;
      switch (filter) {
        case 0:
          v = raw;
          break;
        case 1:
          v = (raw + a) & 0xff;
          break;
        case 2:
          v = (raw + b) & 0xff;
          break;
        case 3:
          v = (raw + ((a + b) >> 1)) & 0xff;
          break;
        case 4:
          v = (raw + paeth(a, b, c)) & 0xff;
          break;
        default:
          return null;
      }
      cur[x] = v;
    }
    if (y === py) {
      const base = px * channels;
      return channels === 1 ? cur[base] & 0xff : cur[base + 2] & 0xff;
    }
    const tmp = prev;
    prev = cur;
    cur = tmp;
    off += stride;
  }
  return null;
}
