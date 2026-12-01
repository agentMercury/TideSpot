import type { WaterBodyType } from '../../domain/types';

/**
 * 水体探针接口（CHG-93）—— 与 Android `core/data/water/WaterProbe.kt` 对称。
 *
 * 语义：给定坐标，返回 OCEAN / INLAND_WATER / LAND；无法判定（网络/解析/瓦片缺失）返回 null。
 * 实现必须在任何失败时返回 null，绝不向上抛异常。
 */
export interface WaterProbe {
  probe(lat: number, lon: number): Promise<WaterBodyType | null>;
}
