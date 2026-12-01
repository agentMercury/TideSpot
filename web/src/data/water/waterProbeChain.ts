import type { WaterBodyType } from '../../domain/types';
import type { WaterProbe } from './waterProbe';

/**
 * 探针链：矢量为主 + JRC 校验（CHG-93）。与 Android `core/data/water/WaterProbeChain.kt` 等价。
 *
 * 规则「只补不提」——矢量结论不改判，只用 JRC 把「矢量判为陆地 / 判不出」的情况补成内陆水域：
 * - primary 得到明确结论（非 null/UNKNOWN）：
 *     · 若为 LAND 且 validator 判为 INLAND_WATER → INLAND_WATER（城市里能看见水但底图没画到的湖/塘）；
 *     · 否则沿用 primary；
 * - primary 为 null/UNKNOWN：validator 判为 INLAND_WATER → INLAND_WATER，否则沿用 primary。
 * 不会把 OCEAN/INLAND_WATER 降级，也不会把 LAND 提升成 OCEAN。
 */
export class WaterProbeChain implements WaterProbe {
  private readonly primary: WaterProbe;
  private readonly validator: WaterProbe | null;

  constructor(primary: WaterProbe, validator?: WaterProbe | null) {
    this.primary = primary;
    this.validator = validator ?? null;
  }

  async probe(lat: number, lon: number): Promise<WaterBodyType | null> {
    const p = await this.primary.probe(lat, lon);
    if (p != null && p !== 'UNKNOWN') {
      if (p === 'LAND' && this.validator != null) {
        const v = await this.validator.probe(lat, lon);
        if (v === 'INLAND_WATER') return 'INLAND_WATER';
      }
      return p;
    }
    if (this.validator != null) {
      const v = await this.validator.probe(lat, lon);
      if (v === 'INLAND_WATER') return 'INLAND_WATER';
    }
    return p;
  }
}
