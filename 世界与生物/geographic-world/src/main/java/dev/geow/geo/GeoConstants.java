package dev.geow.geo;

public final class GeoConstants {
    private GeoConstants() {}
    public static final double DEFAULT_CYCLE_L = 180000.0;
    public static final double SPAWN_LAT_DEG = 23.5;
    public static final double DEFAULT_Z_OFFSET = (DEFAULT_CYCLE_L / (2.0 * Math.PI)) * Math.asin(SPAWN_LAT_DEG / 90.0);
    public static final double YEAR_DAYS = 96.0;
    public static final double OBLIQUITY_DEG = 23.44;
    public static final double POLAR_CIRCLE_LAT = 90.0 - OBLIQUITY_DEG;
    public static final double SEA_LEVEL_Y = 64.0;
    public static final double METERS_PER_BLOCK = 16.0;
    public static final double DEFAULT_LON_CYCLE = 360000.0;
    public static final double SYNODIC_DAYS = 29.5306;
    public static final double SIDEREAL_MONTH_DAYS = 27.3217;
    public static final double BELT_SHIFT_MAX_DEG = 5.7;
    public static final int SEA_MIN_Y = -64;
    public static final int TRENCH_MIN_Y_GUARD = 4;
    public static final String[] MOON_PHASE_NAMES = {"新月", "蛾眉月", "上弦月", "盈凸月", "满月", "亏凸月", "下弦月", "残月"};
}
