import type { WaterBodyType } from '../../domain/types';
import { JRC_GSW_TILES_BASE, JRC_MAX_ZOOM, jrcSurfaceWaterTile, waterTilePixel } from '../urls';
import { blueAt } from './png';
import type { FetchFn } from './osmWaterProbe';
import type { WaterProbe } from './waterProbe';

export interface JrcWaterProbeOptions {
  fetchFn?: FetchFn;
  tilesBase?: string;
  zoom?: number;
  occurrenceThreshold?: number;
}

/**
 * 基于 JRC Global Surface Water 2021 出现频率瓦片的校验探针（CHG-93）。
 * 与 Android `core/data/water/JrcWaterProbe.kt` 等价。
 *
 * occurrence 图层把「该像素被卫星观测为水的频率(%)」编码进 PNG 蓝通道：
 * 蓝通道 >= 阈值（默认 50%）→ INLAND_WATER，否则 null（不下 LAND 结论，只做「补判」）。
 */
export class JrcWaterProbe implements WaterProbe {
  static readonly LAYER_OCCURRENCE = 'occurrence';
  static readonly DEFAULT_OCCURRENCE_THRESHOLD = 50;

  private readonly fetchFn: FetchFn;
  private readonly tilesBase: string;
  private readonly zoom: number;
  private readonly occurrenceThreshold: number;

  constructor(options: JrcWaterProbeOptions = {}) {
    this.fetchFn = options.fetchFn ?? (fetch as FetchFn);
    this.tilesBase = options.tilesBase ?? JRC_GSW_TILES_BASE;
    this.zoom = options.zoom ?? JRC_MAX_ZOOM;
    this.occurrenceThreshold = options.occurrenceThreshold ?? JrcWaterProbe.DEFAULT_OCCURRENCE_THRESHOLD;
  }

  async probe(lat: number, lon: number): Promise<WaterBodyType | null> {
    try {
      const tp = waterTilePixel(lat, lon, this.zoom);
      const url = jrcSurfaceWaterTile(this.tilesBase, JrcWaterProbe.LAYER_OCCURRENCE, tp.zoom, tp.x, tp.y);
      const response = await this.fetchFn(url);
      if (!response.ok) return null;
      const buf = new Uint8Array(await response.arrayBuffer());
      const px = Math.trunc(tp.fracX * 256);
      const py = Math.trunc(tp.fracY * 256);
      const blue = await blueAt(buf, px, py);
      if (blue == null) return null;
      return blue >= this.occurrenceThreshold ? 'INLAND_WATER' : null;
    } catch {
      return null;
    }
  }
}
