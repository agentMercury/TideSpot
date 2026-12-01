import { describe, expect, it } from 'vitest';
import { TideSpotRepository } from '../repository';
import type { OpenMeteoClient } from '../client';
import { DataError } from '../errors';
import type { WaterBodyType } from '../../domain/types';
import type { WaterProbe } from './waterProbe';

function fakeClient(impl: () => Promise<Array<{ seaLevelHeightMslM: number | null; waveHeightM: number | null }>>) {
  return { fetchMarineHourly: impl } as unknown as OpenMeteoClient;
}

function fixedProbe(value: WaterBodyType | null, calls?: { n: number }): WaterProbe {
  return {
    async probe() {
      if (calls) calls.n += 1;
      return value;
    },
  };
}

describe('TideSpotRepository.classifyWaterBody (CHG-93)', () => {
  it('海况有值 → NEARSHORE，且不触探针', async () => {
    const calls = { n: 0 };
    const repo = new TideSpotRepository({
      client: fakeClient(async () => [{ seaLevelHeightMslM: 0.5, waveHeightM: null }]),
      probe: fixedProbe('LAND', calls),
    });
    expect(await repo.classifyWaterBody(0, 0)).toBe('NEARSHORE');
    expect(calls.n).toBe(0);
  });

  it('海况全空 + 探针 INLAND → INLAND_WATER', async () => {
    const repo = new TideSpotRepository({
      client: fakeClient(async () => [{ seaLevelHeightMslM: null, waveHeightM: null }]),
      probe: fixedProbe('INLAND_WATER'),
    });
    expect(await repo.classifyWaterBody(0, 0)).toBe('INLAND_WATER');
  });

  it('海况全空 + 探针 LAND → LAND', async () => {
    const repo = new TideSpotRepository({
      client: fakeClient(async () => [{ seaLevelHeightMslM: null, waveHeightM: null }]),
      probe: fixedProbe('LAND'),
    });
    expect(await repo.classifyWaterBody(0, 0)).toBe('LAND');
  });

  it('海况参数错误(4xx) → 视为 false 继续探针', async () => {
    const repo = new TideSpotRepository({
      client: fakeClient(async () => {
        throw new DataError('SourceParamError', 'param');
      }),
      probe: fixedProbe('LAND'),
    });
    expect(await repo.classifyWaterBody(0, 0)).toBe('LAND');
  });

  it('海况限流 → null，继续探针', async () => {
    const repo = new TideSpotRepository({
      client: fakeClient(async () => {
        throw new DataError('RateLimited', '429');
      }),
      probe: fixedProbe('OCEAN'),
    });
    expect(await repo.classifyWaterBody(0, 0)).toBe('OCEAN');
  });

  it('无探针 → UNKNOWN', async () => {
    const repo = new TideSpotRepository({
      client: fakeClient(async () => [{ seaLevelHeightMslM: null, waveHeightM: null }]),
    });
    expect(await repo.classifyWaterBody(0, 0)).toBe('UNKNOWN');
  });

  it('探针返回 UNKNOWN → UNKNOWN', async () => {
    const repo = new TideSpotRepository({
      client: fakeClient(async () => [{ seaLevelHeightMslM: null, waveHeightM: null }]),
      probe: fixedProbe(null),
    });
    expect(await repo.classifyWaterBody(0, 0)).toBe('UNKNOWN');
  });
});
