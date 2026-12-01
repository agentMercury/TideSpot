import { describe, expect, it } from 'vitest';
import { readFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { JrcWaterProbe } from './jrcWaterProbe';

const here = dirname(fileURLToPath(import.meta.url));
const fixture = (name: string) => new Uint8Array(readFileSync(join(here, '__fixtures__', name)));

function fetchReturning(bytes: Uint8Array, ok = true, onUrl?: (u: string) => void) {
  return async (url: string) => {
    onUrl?.(url);
    return new Response(bytes as unknown as BodyInit, { status: ok ? 200 : 404 });
  };
}

describe('JrcWaterProbe', () => {
  it('西湖高出现频率 → INLAND_WATER，且请求 occurrence/z13 路径', async () => {
    let seen = '';
    const probe = new JrcWaterProbe({
      fetchFn: fetchReturning(fixture('jrc_occurrence_xihu_z13.png'), true, (u) => { seen = u; }),
    });
    expect(await probe.probe(30.245, 120.148)).toBe('INLAND_WATER');
    expect(seen).toContain('/global-surface-water/tiles2021/occurrence/13/6830/3373.png');
  });

  it('阈值拉到 256（不可能达到）→ null', async () => {
    const probe = new JrcWaterProbe({
      fetchFn: fetchReturning(fixture('jrc_occurrence_xihu_z13.png')),
      occurrenceThreshold: 256,
    });
    expect(await probe.probe(30.245, 120.148)).toBeNull();
  });

  it('HTTP 404 → null', async () => {
    const probe = new JrcWaterProbe({ fetchFn: fetchReturning(new Uint8Array(0), false) });
    expect(await probe.probe(30.245, 120.148)).toBeNull();
  });
});
