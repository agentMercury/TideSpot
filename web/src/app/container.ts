/**
 * 依赖装配（对应 Android `:app/AppGraph.kt`）。
 * 生产单例；测试用注入替代。
 */
import { OpenMeteoClient } from '../data/client';
import { TideSpotRepository } from '../data/repository';
import { JrcWaterProbe } from '../data/water/jrcWaterProbe';
import { OsmWaterProbe } from '../data/water/osmWaterProbe';
import { WaterProbeChain } from '../data/water/waterProbeChain';

export const client = new OpenMeteoClient();

/** 水体探针：矢量为主（OpenFreeMap water 图层）+ JRC 校验（CHG-93，等价 Android 生产接线）。 */
export const waterProbe = new WaterProbeChain(new OsmWaterProbe(), new JrcWaterProbe());

export const repository = new TideSpotRepository({ client, probe: waterProbe });

/** Web 端独立版本号（与 Android 各自主管；评分内核仍强制逐字段一致） */
export const APP_VERSION = '1.19.0';
