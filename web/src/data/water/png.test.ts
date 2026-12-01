import { describe, expect, it } from 'vitest';
import { readFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { blueAt } from './png';

const here = dirname(fileURLToPath(import.meta.url));
const fixture = (name: string) => new Uint8Array(readFileSync(join(here, '__fixtures__', name)));

describe('blueAt (JRC occurrence 蓝通道)', () => {
  it('西湖 z13 瓦片像素 (8,94) 出现频率 >= 200（实测 249）', async () => {
    const blue = await blueAt(fixture('jrc_occurrence_xihu_z13.png'), 8, 94);
    expect(blue).not.toBeNull();
    expect(blue!).toBeGreaterThanOrEqual(200);
  });

  it('越界坐标 → null', async () => {
    const png = fixture('jrc_occurrence_xihu_z13.png');
    expect(await blueAt(png, -1, 0)).toBeNull();
    expect(await blueAt(png, 99999, 99999)).toBeNull();
  });

  it('非 PNG 字节 → null', async () => {
    expect(await blueAt(new Uint8Array([1, 2, 3, 4]), 0, 0)).toBeNull();
  });
});
