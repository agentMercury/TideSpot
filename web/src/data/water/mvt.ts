/**
 * 极简 Mapbox Vector Tile（MVT / protobuf）解码器（CHG-93）—— 与 Android
 * `core/data/water/MvtDecoder.kt` 逐字节等价。
 *
 * 只解码 `water` 图层的多边形，供 OsmWaterProbe 判断坐标点是否落在水体内并读取
 * `class`（ocean/lake/river/pond/swimming_pool）。
 *
 * 仅覆盖所需子集：
 * - 外层重复 field 3 = Layer；Layer：name(1,string) / features(2,message) / keys(3,string) /
 *   values(4,message) / extent(5,varint，默认 4096)；
 * - Feature：type(3,varint：1=point/2=line/3=polygon) / tags(2,packed uint32) / geometry(4,packed uint32)；
 * - geometry：command-integer = (count<<3)|cmd；cmd 1=MoveTo/2=LineTo/7=ClosePath；坐标为 zigzag 相对增量。
 *
 * 容错：任何结构化异常一律吞掉并按「本图层解析失败」返回 null，绝不向上抛。
 */

export interface WaterHit {
  klass: string | null;
}

export interface WaterLayer {
  extent: number;
  /** 每个多边形是若干环，环以 [x,y,x,y,...] 的整数网格坐标存储。 */
  polygons: number[][][];
  /** 与 polygons 一一对应的 class。 */
  classes: Array<string | null>;
}

type FieldHandler = (fn: number, wt: number, valueStart: number, valueLen: number, valueVarint: number) => void;

function readVarint(buf: Uint8Array, start: number): [number, number] {
  let result = 0;
  let shift = 0;
  let pos = start;
  for (;;) {
    const b = buf[pos++] & 0xff;
    result += (b & 0x7f) * 2 ** shift;
    if ((b & 0x80) === 0) break;
    shift += 7;
    if (shift > 63) throw new Error('varint too long');
  }
  return [result, pos];
}

function forEachField(buf: Uint8Array, start: number, end: number, onField: FieldHandler): void {
  let pos = start;
  while (pos < end) {
    const key = readVarint(buf, pos);
    pos = key[1];
    const fn = Math.floor(key[0] / 8);
    const wt = key[0] & 0x7;
    if (wt === 0) {
      const v = readVarint(buf, pos);
      pos = v[1];
      onField(fn, wt, pos, 0, v[0]);
    } else if (wt === 2) {
      const lenv = readVarint(buf, pos);
      pos = lenv[1];
      const vStart = pos;
      const vLen = lenv[0];
      pos += vLen;
      onField(fn, wt, vStart, vLen, 0);
    } else if (wt === 5) {
      pos += 4;
    } else if (wt === 1) {
      pos += 8;
    } else {
      throw new Error('unsupported wire type');
    }
  }
}

function readPackedU32(buf: Uint8Array, start: number, len: number): Int32Array {
  const end = start + len;
  const out: number[] = [];
  let pos = start;
  while (pos < end) {
    let result = 0;
    let shift = 0;
    for (;;) {
      const b = buf[pos++] & 0xff;
      result += (b & 0x7f) * 2 ** shift;
      if ((b & 0x80) === 0) break;
      shift += 7;
      if (pos >= end) break;
    }
    out.push(result | 0);
  }
  return Int32Array.from(out);
}

function parseValueClass(buf: Uint8Array, start: number, len: number): string | null {
  const end = start + len;
  let result: string | null = null;
  forEachField(buf, start, end, (fn, wt, vStart, vLen) => {
    if (fn === 1 && wt === 2 && result === null) {
      result = new TextDecoder().decode(buf.subarray(vStart, vStart + vLen));
    }
  });
  return result;
}

function zigZag(n: number): number {
  return (n >>> 1) ^ -(n & 1);
}

function decodePolygonRings(geom: Int32Array): number[][] | null {
  const rings: number[][] = [];
  let cur: number[] = [];
  let cx = 0;
  let cy = 0;
  let i = 0;
  let open = false;
  const flush = () => {
    if (cur.length >= 6) rings.push(cur);
    cur = [];
  };
  while (i < geom.length) {
    const cmdInt = geom[i++];
    const id = cmdInt & 0x7;
    const count = cmdInt >>> 3;
    if (id === 1) {
      if (open) flush();
      open = true;
      for (let k = 0; k < count; k += 1) {
        if (i + 1 >= geom.length) return null;
        cx += zigZag(geom[i++]);
        cy += zigZag(geom[i++]);
        cur.push(cx, cy);
      }
    } else if (id === 2) {
      if (!open) open = true;
      for (let k = 0; k < count; k += 1) {
        if (i + 1 >= geom.length) return null;
        cx += zigZag(geom[i++]);
        cy += zigZag(geom[i++]);
        cur.push(cx, cy);
      }
    } else if (id === 7) {
      // ClosePath：环已隐含闭合
    } else {
      return null;
    }
  }
  if (open) flush();
  return rings;
}

interface ParsedFeature {
  polygonRings: number[][];
  klass: string | null;
}

function parseFeature(
  buf: Uint8Array,
  start: number,
  len: number,
  keys: string[],
  values: Array<string | null>,
): ParsedFeature | null {
  const end = start + len;
  let type = 0;
  let tags: Int32Array = Int32Array.from([]);
  let geom: Int32Array = Int32Array.from([]);
  forEachField(buf, start, end, (fn, wt, vStart, vLen, vVarint) => {
    if (fn === 3 && wt === 0) type = vVarint;
    else if (fn === 2 && wt === 2) tags = readPackedU32(buf, vStart, vLen);
    else if (fn === 4 && wt === 2) geom = readPackedU32(buf, vStart, vLen);
  });
  if (type !== 3 || geom.length === 0) return null;
  let klass: string | null = null;
  let t = 0;
  while (t + 1 < tags.length) {
    const keyIdx = tags[t];
    const valIdx = tags[t + 1];
    if (keyIdx >= 0 && keyIdx < keys.length && keys[keyIdx] === 'class' && valIdx >= 0 && valIdx < values.length) {
      klass = values[valIdx];
    }
    t += 2;
  }
  const rings = decodePolygonRings(geom);
  if (rings === null || rings.length === 0) return null;
  return { polygonRings: rings, klass };
}

function parseLayer(buf: Uint8Array, start: number, len: number): WaterLayer | null {
  const end = start + len;
  let name = '';
  let extent = 4096;
  const featureRanges: Array<[number, number]> = [];
  const keys: string[] = [];
  const valuesClass: Array<string | null> = [];
  forEachField(buf, start, end, (fn, wt, vStart, vLen, vVarint) => {
    if (fn === 1 && wt === 2) name = new TextDecoder().decode(buf.subarray(vStart, vStart + vLen));
    else if (fn === 2 && wt === 2) featureRanges.push([vStart, vLen]);
    else if (fn === 3 && wt === 2) keys.push(new TextDecoder().decode(buf.subarray(vStart, vStart + vLen)));
    else if (fn === 4 && wt === 2) valuesClass.push(parseValueClass(buf, vStart, vLen));
    else if (fn === 5 && wt === 0) extent = vVarint;
  });
  if (name !== 'water') return null;
  const polygons: number[][][] = [];
  const classes: Array<string | null> = [];
  for (const [fs, fl] of featureRanges) {
    const feature = parseFeature(buf, fs, fl, keys, valuesClass);
    if (feature == null) continue;
    if (feature.polygonRings.length > 0) {
      polygons.push(feature.polygonRings);
      classes.push(feature.klass);
    }
  }
  return { extent, polygons, classes };
}

/** 解码 `bytes` 中的 `water` 图层；无该图层 / 解析失败返回 null。 */
export function decodeWaterLayer(bytes: Uint8Array): WaterLayer | null {
  try {
    let waterLayer: WaterLayer | null = null;
    const buf = bytes;
    forEachField(buf, 0, buf.length, (fn, wt, valueStart, valueLen) => {
      if (fn === 3 && wt === 2 && waterLayer === null) {
        const parsed = parseLayer(buf, valueStart, valueLen);
        if (parsed !== null) waterLayer = parsed;
      }
    });
    return waterLayer;
  } catch {
    return null;
  }
}

function pointInRingsEvenOdd(rings: number[][], px: number, py: number): boolean {
  let inside = false;
  for (const ring of rings) {
    const n = ring.length / 2;
    let j = n - 1;
    for (let k = 0; k < n; k += 1) {
      const x1 = ring[2 * k];
      const y1 = ring[2 * k + 1];
      const x2 = ring[2 * j];
      const y2 = ring[2 * j + 1];
      const intersect = (y1 > py) !== (y2 > py) && px < ((x2 - x1) * (py - y1)) / (y2 - y1) + x1;
      if (intersect) inside = !inside;
      j = k;
    }
  }
  return inside;
}

/** 点 (px,py)（整数网格坐标）是否落在水体内；命中返回 WaterHit（含 class），否则 null。 */
export function hitAt(layer: WaterLayer, px: number, py: number): WaterHit | null {
  for (let i = 0; i < layer.polygons.length; i += 1) {
    if (pointInRingsEvenOdd(layer.polygons[i], px, py)) {
      return { klass: layer.classes[i] ?? null };
    }
  }
  return null;
}
