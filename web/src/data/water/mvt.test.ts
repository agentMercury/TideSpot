import { describe, expect, it } from 'vitest';
import { readFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { decodeWaterLayer, hitAt } from './mvt';
import { jrcSurfaceWaterTile, openFreeMapPlanetTile, waterTilePixel } from '../urls';

const here = dirname(fileURLToPath(import.meta.url));
const fixture = (name: string) => new Uint8Array(readFileSync(join(here, '__fixtures__', name)));

describe('waterTilePixel (Web Mercator)', () => {
  it('西湖水面点 z14 落在 13660/6746', () => {
    const tp = waterTilePixel(30.245, 120.148, 14);
    expect([tp.zoom, tp.x, tp.y]).toEqual([14, 13660, 6746]);
    expect(tp.fracX).toBeGreaterThanOrEqual(0);
    expect(tp.fracX).toBeLessThan(1);
    expect(tp.fracY).toBeGreaterThanOrEqual(0);
    expect(tp.fracY).toBeLessThan(1);
  });

  it('广州天河陆地 z14 落在 13349/7109', () => {
    const tp = waterTilePixel(23.131, 113.322, 14);
    expect([tp.x, tp.y]).toEqual([13349, 7109]);
  });

  it('JRC z13 西湖 6830/3373', () => {
    const tp = waterTilePixel(30.245, 120.148, 13);
    expect([tp.x, tp.y]).toEqual([6830, 3373]);
  });

  it('瓦片 URL 构造函数', () => {
    expect(openFreeMapPlanetTile('https://tiles.openfreemap.org', 14, 13660, 6746)).toBe(
      'https://tiles.openfreemap.org/planet/latest/14/13660/6746.pbf',
    );
    expect(jrcSurfaceWaterTile('https://storage.googleapis.com', 'occurrence', 13, 6830, 3373)).toBe(
      'https://storage.googleapis.com/global-surface-water/tiles2021/occurrence/13/6830/3373.png',
    );
  });
});

describe('decodeWaterLayer + hitAt', () => {
  it('西湖 z14 瓦片：水面点命中 class=lake', () => {
    const bytes = fixture('vector_water_xihu_z14.pbf');
    const layer = decodeWaterLayer(bytes);
    expect(layer).not.toBeNull();
    const tp = waterTilePixel(30.245, 120.148, 14);
    const hit = hitAt(layer!, tp.fracX * layer!.extent, tp.fracY * layer!.extent);
    expect(hit).not.toBeNull();
    expect((hit!.klass ?? '').toLowerCase()).toBe('lake');
  });

  it('天河 z14 瓦片：陆地坐标不命中', () => {
    const bytes = fixture('vector_land_tianhe_z14.pbf');
    const layer = decodeWaterLayer(bytes);
    expect(layer).not.toBeNull();
    const tp = waterTilePixel(23.131, 113.322, 14);
    const hit = hitAt(layer!, tp.fracX * layer!.extent, tp.fracY * layer!.extent);
    expect(hit).toBeNull();
  });

  it('空字节 / 脏字节 → null', () => {
    expect(decodeWaterLayer(new Uint8Array(0))).toBeNull();
    expect(decodeWaterLayer(new Uint8Array([0xff, 0xff, 0xff, 0xff]))).toBeNull();
  });
});
