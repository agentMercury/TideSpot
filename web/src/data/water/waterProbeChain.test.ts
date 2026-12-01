import { describe, expect, it } from 'vitest';
import type { WaterBodyType } from '../../domain/types';
import { WaterProbeChain } from './waterProbeChain';
import type { WaterProbe } from './waterProbe';

function fixed(value: WaterBodyType | null, calls?: { n: number }): WaterProbe {
  return {
    async probe() {
      if (calls) calls.n += 1;
      return value;
    },
  };
}

describe('WaterProbeChain（只补不提）', () => {
  it('primary=OCEAN 不查 validator', async () => {
    const calls = { n: 0 };
    const chain = new WaterProbeChain(fixed('OCEAN'), fixed('INLAND_WATER', calls));
    expect(await chain.probe(0, 0)).toBe('OCEAN');
    expect(calls.n).toBe(0);
  });

  it('primary=LAND 且 validator=INLAND → INLAND', async () => {
    const chain = new WaterProbeChain(fixed('LAND'), fixed('INLAND_WATER'));
    expect(await chain.probe(0, 0)).toBe('INLAND_WATER');
  });

  it('primary=LAND 且 validator=null → LAND', async () => {
    const chain = new WaterProbeChain(fixed('LAND'), fixed(null));
    expect(await chain.probe(0, 0)).toBe('LAND');
  });

  it('primary=null 且 validator=INLAND → INLAND', async () => {
    const chain = new WaterProbeChain(fixed(null), fixed('INLAND_WATER'));
    expect(await chain.probe(0, 0)).toBe('INLAND_WATER');
  });

  it('primary=null 且 validator=null → null', async () => {
    const chain = new WaterProbeChain(fixed(null), fixed(null));
    expect(await chain.probe(0, 0)).toBeNull();
  });

  it('primary=INLAND_WATER 保留（不降级）', async () => {
    const chain = new WaterProbeChain(fixed('INLAND_WATER'), fixed('LAND'));
    expect(await chain.probe(0, 0)).toBe('INLAND_WATER');
  });

  it('primary=UNKNOWN 且 validator=INLAND → INLAND', async () => {
    const chain = new WaterProbeChain(fixed('UNKNOWN'), fixed('INLAND_WATER'));
    expect(await chain.probe(0, 0)).toBe('INLAND_WATER');
  });

  it('无 validator 时直接返回 primary', async () => {
    const chain = new WaterProbeChain(fixed('LAND'));
    expect(await chain.probe(0, 0)).toBe('LAND');
  });
});
