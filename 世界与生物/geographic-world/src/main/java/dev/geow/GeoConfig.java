package dev.geow;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import dev.geow.geo.GeoConstants;

/** 舒适度与默认配置（Step 1 会再加入开档参数页与 NBT 锁定）。 */
public final class GeoConfig {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path FILE = Path.of("config", "geographic_world.json");
    private static GeoConfig INSTANCE = new GeoConfig();

    public double cycleL = 240000.0;
    public double spawnLatDeg = GeoConstants.SPAWN_LAT_DEG;
    public double yearDays = GeoConstants.YEAR_DAYS;
    public double obliquityDeg = GeoConstants.OBLIQUITY_DEG;
    public double lonCycleL = GeoConstants.DEFAULT_LON_CYCLE;

    /** Y 顶 448/512/576/640 四档，默认 576 */
    public int worldHeightTop = 576;
    public double plateStrength = 1.35;
    public double landFraction = 0.45;

    public boolean oreGeoEnabled = false;
    public boolean physicalWindEnabled = true;
    public int hudPresetPos = 0;
    public boolean hudOpaqueBackground = true;
    public boolean uiAnimationsEnabled = true;
    public boolean hudAutoAvoid = true;
    public boolean hudDebugMode = false;
    public boolean geoWeatherEnabled = true;
    public boolean foliageSeasonColorsEnabled = true;
    public boolean defaultToGeoWorldPreset = true;

    public double zOffset() {
        return (cycleL / (2.0 * Math.PI)) * Math.asin(Math.max(-1.0, Math.min(1.0, spawnLatDeg / 90.0)));
    }

    public static GeoConfig get() { return INSTANCE; }

    public static void loadOrCreate() {
        try {
            if (Files.exists(FILE)) {
                INSTANCE = GSON.fromJson(Files.readString(FILE, StandardCharsets.UTF_8), GeoConfig.class);
                if (INSTANCE == null) INSTANCE = new GeoConfig();
                if (INSTANCE.spawnLatDeg == 23.5) INSTANCE.spawnLatDeg = GeoConstants.SPAWN_LAT_DEG;
            } else {
                INSTANCE = new GeoConfig();
                INSTANCE.save();
            }
        } catch (Exception e) {
            GeographicWorld.LOGGER.warn("[GeographicWorld] 配置读取失败，使用默认配置", e);
            INSTANCE = new GeoConfig();
        }
    }

    public void save() {
        try {
            Files.createDirectories(FILE.getParent());
            Files.writeString(FILE, GSON.toJson(this), StandardCharsets.UTF_8);
        } catch (IOException e) {
            GeographicWorld.LOGGER.warn("[GeographicWorld] 配置保存失败", e);
        }
    }
}
