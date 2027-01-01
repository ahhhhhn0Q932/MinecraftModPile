package dev.geow.world;

import dev.geow.GeoConfig;
import dev.geow.geo.GeoConstants;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.world.PersistentState;

/**
 * 世界生成地理参数（写入存档 data/geographic_world.dat 锁定，联机以服务端存档为准并下发客户端）。
 * Step 1 阶段先锁定纬度/天文/尺度/开关参数，板块地形骨架在 Step 3 接入。
 */
public class GeoWorldParams extends PersistentState {
    public double cycleL = 240000.0;
    public double spawnLatDeg = GeoConstants.SPAWN_LAT_DEG;
    public double yearDays = GeoConstants.YEAR_DAYS;
    public double obliquityDeg = GeoConstants.OBLIQUITY_DEG;
    public double lonCycleL = GeoConstants.DEFAULT_LON_CYCLE;

    public int worldHeightTop = 576;
    public double plateStrength = 1.35;
    public double landFraction = 0.45;
    public boolean physicalWindEnabled = true;
    public boolean oreGeoEnabled = false;

    /** 创建世界时锁定的种子（客户端取 worldCreator.getSeed() 解析，若为空则开服后回填真实世界种子） */
    public long worldSeed = 0L;
    public boolean locked = false;

    public static GeoWorldParams createDefault() { return new GeoWorldParams(); }

    public static GeoWorldParams fromGlobalConfig() {
        GeoConfig c = GeoConfig.get();
        GeoWorldParams p = new GeoWorldParams();
        p.cycleL = c.cycleL;
        p.spawnLatDeg = c.spawnLatDeg;
        p.yearDays = c.yearDays;
        p.obliquityDeg = c.obliquityDeg;
        p.lonCycleL = c.lonCycleL;
        p.worldHeightTop = c.worldHeightTop;
        p.plateStrength = c.plateStrength;
        p.landFraction = c.landFraction;
        p.physicalWindEnabled = c.physicalWindEnabled;
        p.oreGeoEnabled = c.oreGeoEnabled;
        return p;
    }

    public double zOffset() {
        return (cycleL / (2.0 * Math.PI)) * Math.asin(Math.max(-1.0, Math.min(1.0, spawnLatDeg / 90.0)));
    }

    public NbtCompound toNbt() {
        NbtCompound n = new NbtCompound();
        writeNbt(n);
        return n;
    }

    @Override
    public NbtCompound writeNbt(NbtCompound nbt) {
        nbt.putDouble("cycleL", cycleL);
        nbt.putDouble("spawnLatDeg", spawnLatDeg);
        nbt.putDouble("yearDays", yearDays);
        nbt.putDouble("obliquityDeg", obliquityDeg);
        nbt.putDouble("lonCycleL", lonCycleL);
        nbt.putInt("worldHeightTop", worldHeightTop);
        nbt.putDouble("plateStrength", plateStrength);
        nbt.putDouble("landFraction", landFraction);
        nbt.putBoolean("physicalWindEnabled", physicalWindEnabled);
        nbt.putBoolean("oreGeoEnabled", oreGeoEnabled);
        nbt.putLong("worldSeed", worldSeed);
        nbt.putBoolean("locked", locked);
        return nbt;
    }

    public static GeoWorldParams readNbt(NbtCompound nbt) {
        GeoWorldParams p = new GeoWorldParams();
        if (nbt.contains("cycleL")) p.cycleL = nbt.getDouble("cycleL");
        if (nbt.contains("spawnLatDeg")) p.spawnLatDeg = nbt.getDouble("spawnLatDeg");
        if (nbt.contains("yearDays")) p.yearDays = nbt.getDouble("yearDays");
        if (nbt.contains("obliquityDeg")) p.obliquityDeg = nbt.getDouble("obliquityDeg");
        if (nbt.contains("lonCycleL")) p.lonCycleL = nbt.getDouble("lonCycleL");
        if (nbt.contains("worldHeightTop")) p.worldHeightTop = nbt.getInt("worldHeightTop");
        if (nbt.contains("plateStrength")) p.plateStrength = nbt.getDouble("plateStrength");
        if (nbt.contains("landFraction")) p.landFraction = nbt.getDouble("landFraction");
        if (nbt.contains("physicalWindEnabled")) p.physicalWindEnabled = nbt.getBoolean("physicalWindEnabled");
        if (nbt.contains("oreGeoEnabled")) p.oreGeoEnabled = nbt.getBoolean("oreGeoEnabled");
        if (nbt.contains("worldSeed")) p.worldSeed = nbt.getLong("worldSeed");
        p.locked = nbt.getBoolean("locked");
        return p;
    }
}
