import type { WaterBodyType } from '../../domain/types';
import { OPENFREEMAP_PLANET_URL, WATER_VECTOR_MAX_ZOOM, openFreeMapPlanetTile, waterTilePixel } from '../urls';
import { decodeWaterLayer, hitAt, type WaterLayer } from './mvt';
import type { WaterProbe } from './waterProbe';

export type FetchFn = (input: string) => Promise<Response>;

export interface OsmWaterProbeOptions {
  fetchFn?: FetchFn;
  planetBase?: string;
  zoom?: number;
}

/**
 * 基于 OpenFreeMap 行星矢量瓦片的 `water` 图层判定水体（CHG-93 主探针）。
 * 与 Android `core/data/water/OsmWaterProbe.kt` 等价。
 *
 * - 取 z14 瓦片 → 解 `water` 图层 → 点命中：class=='ocean'→OCEAN，否则 INLAND_WATER；
 * - 点在瓦片但不在任何水体多边形内 → LAND；
 * - 无 `water` 图层 / 请求失败 / 解析失败 → null（无结论，交由上层回落/校验）。
 */
export class OsmWaterProbe implements WaterProbe {
  private readonly fetchFn: FetchFn;
  private readonly planetBase: string;
  private readonly zoom: number;

  constructor(options: OsmWaterProbeOptions = {}) {
    this.fetchFn = options.fetchFn ?? (fetch as FetchFn);
    this.planetBase = options.planetBase ?? OPENFREEMAP_PLANET_URL;
    this.zoom = options.zoom ?? WATER_VECTOR_MAX_ZOOM;
  }

  async probe(lat: number, lon: number): Promise<WaterBodyType | null> {
    try {
      const tp = waterTilePixel(lat, lon, this.zoom);
      const url = openFreeMapPlanetTile(this.planetBase, tp.zoom, tp.x, tp.y);
      const response = await this.fetchFn(url);
      if (!response.ok) return null;
      const buf = new Uint8Array(await response.arrayBuffer());
      const layer = decodeWaterLayer(buf);
      return classifyPoint(layer, tp.fracX, tp.fracY);
    } catch {
      return null;
    }
  }
}

function classifyPoint(layer: WaterLayer | null, fracX: number, fracY: number): WaterBodyType | null {
  if (layer == null) return null;
  const px = fracX * layer.extent;
  const py = fracY * layer.extent;
  const hit = hitAt(layer, px, py);
  if (hit == null) return 'LAND';
  return (hit.klass ?? '').toLowerCase() === 'ocean' ? 'OCEAN' : 'INLAND_WATER';
}
