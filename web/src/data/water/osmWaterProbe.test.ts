import { describe, expect, it } from 'vitest';
import { readFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { OsmWaterProbe } from './osmWaterProbe';

const here = dirname(fileURLToPath(import.meta.url));
const fixture = (name: string) => new Uint8Array(readFileSync(join(here, '__fixtures__', name)));

function fetchReturning(bytes: Uint8Array, ok = true) {
  return async () => new Response(bytes as unknown as BodyInit, { status: ok ? 200 : 500 });
}

describe('OsmWaterProbe', () => {
  it('西湖水面 → INLAND_WATER', async () => {
    const probe = new OsmWaterProbe({ fetchFn: fetchReturning(fixture('vector_water_xihu_z14.pbf')) });
    expect(await probe.probe(30.245, 120.148)).toBe('INLAND_WATER');
  });

  it('广州天河陆地 → LAND', async () => {
    const probe = new OsmWaterProbe({ fetchFn: fetchReturning(fixture('vector_land_tianhe_z14.pbf')) });
    expect(await probe.probe(23.131, 113.322)).toBe('LAND');
  });

  it('HTTP 失败 → null', async () => {
    const probe = new OsmWaterProbe({ fetchFn: fetchReturning(new Uint8Array(0), false) });
    expect(await probe.probe(30.245, 120.148)).toBeNull();
  });

  it('fetch 抛异常 → null', async () => {
    const probe = new OsmWaterProbe({ fetchFn: async () => { throw new Error('net'); } });
    expect(await probe.probe(30.245, 120.148)).toBeNull();
  });
});
