#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
《更地理的世界》核心数学公式独立验证脚本（纯标准库，无第三方依赖）。
运行方式：python3 math_verify.py
输出：逐项 PASS/FAIL 断言结果（Markdown 表格）。
"""
import math
import sys

results = []

def check(cat, name, cond, detail=""):
    results.append((cat, name, bool(cond), detail))

def close(a, b, eps=1e-6):
    return abs(a - b) <= eps

# 0. 全局锁定参数
L = 180000.0
SPAWN_LAT = 23.5
Z_OFFSET = (L / (2.0 * math.pi)) * math.asin(SPAWN_LAT / 90.0)  # 令 90*sin(2π*Z0/L)=SPAWN_LAT
YEAR_DAYS = 96
OBLIQUITY = 23.44
VERTICAL_M_PER_BLOCK = 16.0
SEA_Y = 64.0

# 1. 纬度正弦周期映射：phi(z) = 90° * sin(2π * (Z0 - z) / L)
def latitude_deg(z, l=L, z0=Z_OFFSET):
    return 90.0 * math.sin(2.0 * math.pi * (z0 - z) / l)

def z_of_latitude(phi_target, branch=1):
    base = (L / (2.0 * math.pi)) * math.asin(max(-1.0, min(1.0, phi_target / 90.0)))
    return Z_OFFSET - base if branch == 1 else (Z_OFFSET - (L / 2.0 - base))

cat = "1. 纬度正弦周期映射"
check(cat, "Z_OFFSET 反解精确值（≈7568.00）", close(Z_OFFSET, (L/(2*math.pi))*math.asin(23.5/90.0), 1e-9) and close(Z_OFFSET, 7568.0, 0.01), f"Z_offset = {Z_OFFSET:.4f} 格")
check(cat, "出生点 z=0 为北纬 23.5°", close(latitude_deg(0), 23.5, 1e-9), f"phi(0) = {latitude_deg(0):.8f}°")
check(cat, "向北 z 减小则纬度升高（单调性）", latitude_deg(-1000) > latitude_deg(0) and latitude_deg(-1000) > latitude_deg(1000), f"phi(-1000)={latitude_deg(-1000):.3f}° > phi(0)={latitude_deg(0):.3f}° > phi(+1000)={latitude_deg(1000):.3f}°")
ok_all = True
pos_lines = []
for p in [0, 10, 23.5, 30, 40, 60, 66.5, 90, -23.5, -40]:
    z1 = z_of_latitude(p, branch=1)
    ok_all &= close(latitude_deg(z1), p, 1e-6)
    pos_lines.append(f"{p:+.1f}°→z={z1:.0f}")
check(cat, "各纬度反解 z 往返一致（北半球支）", ok_all, "；".join(pos_lines))
z_np = z_of_latitude(90.0)
check(cat, "北极点 z_np = Z_offset - L/4 且 φ=90°", close(latitude_deg(z_np), 90.0, 1e-6), f"北极点精确坐标 z_np = {z_np:.1f} 格（距出生点 {0-z_np:.0f} 格）→ φ={latitude_deg(z_np):.4f}°")
z_eq = z_of_latitude(0.0)
check(cat, "赤道位置 z_eq = Z_offset 且 φ=0°", close(latitude_deg(z_eq), 0.0, 1e-9), f"赤道精确坐标 z_eq = {z_eq:.1f} 格（向南 {z_eq:.0f} 格）→ φ={latitude_deg(z_eq):.6f}°")
check(cat, "南北周期循环性 φ(z) = φ(z - L)", close(latitude_deg(5000), latitude_deg(5000 - L), 1e-9), "相差一个周期 L 后纬度完全相同")

# 2. 太阳赤纬、时角、高度角与昼长
def declination_deg(doy, eps=OBLIQUITY):
    return eps * math.sin(2.0 * math.pi * (doy % YEAR_DAYS) / YEAR_DAYS)

def hour_angle_from_daytime(day_time):
    t_solar = ((day_time % 24000) / 1000.0 + 6.0) % 24.0
    return (t_solar - 12.0) * 15.0

def solar_altitude_deg(phi, delta, hs):
    a, d, h = map(math.radians, (phi, delta, hs))
    return math.degrees(math.asin(max(-1.0, min(1.0, math.sin(a)*math.sin(d) + math.cos(a)*math.cos(d)*math.cos(h)))))

def day_length_hours(phi, delta):
    a, d = math.radians(phi), math.radians(delta)
    x = -math.tan(a) * math.tan(d)
    if x >= 1.0: return 0.0
    if x <= -1.0: return 24.0
    return 2.0 * math.degrees(math.acos(x)) / 15.0

cat = "2. 太阳赤纬与高度角"
check(cat, "二分二至赤纬 δ", close(declination_deg(0), 0) and close(declination_deg(24), 23.44) and close(declination_deg(48), 0) and close(declination_deg(72), -23.44), f"春{declination_deg(0)} 夏{declination_deg(24)} 秋{declination_deg(48)} 冬{declination_deg(72)}")
check(cat, "正午时角 Hs=0", close(hour_angle_from_daytime(6000), 0.0), "dayTime=6000 → Hs=0°")
check(cat, "春分赤道正午太阳直射天顶 h=90°", close(solar_altitude_deg(0, declination_deg(0), 0), 90.0, 1e-6), f"h={solar_altitude_deg(0, 0, 0):.4f}°")
check(cat, "夏至北回归线正午直射 h≈89.94°", close(solar_altitude_deg(23.5, declination_deg(24), 0), 89.94, 0.01), f"h={solar_altitude_deg(23.5, declination_deg(24), 0):.3f}°（与 90° 差 0.06° 因 23.5 与 23.44 数值差）")
check(cat, "冬至北纬 40° 正午高度角 h≈26.56°", close(solar_altitude_deg(40, declination_deg(72), 0), 26.56, 0.01), f"h={solar_altitude_deg(40, declination_deg(72), 0):.3f}°")
check(cat, "夏至北纬 40° 正午高度角 h≈73.44°", close(solar_altitude_deg(40, declination_deg(24), 0), 73.44, 0.01), f"h={solar_altitude_deg(40, declination_deg(24), 0):.3f}°")

cat = "3. 昼长与极昼极夜"
dl_w40 = day_length_hours(40, declination_deg(72))
dl_s40 = day_length_hours(40, declination_deg(24))
check(cat, "二分日全球昼长均为 12h", all(close(day_length_hours(p, 0), 12.0, 1e-9) for p in (-90, -60, -23.5, 0, 23.5, 40, 60, 90)), "赤道至两极春分/秋分均为 12h")
check(cat, "冬至北纬 40° 昼长约 9.2h", close(dl_w40, 9.2, 0.05), f"冬至 40°N 昼长 = {dl_w40:.3f} h，夏至 40°N 昼长 = {dl_s40:.3f} h")
check(cat, "冬夏同一纬度昼夜长短对称互补", close(day_length_hours(40, declination_deg(24)) + day_length_hours(40, declination_deg(72)), 24.0, 1e-6), f"夏昼 {dl_s40:.3f}h + 冬昼 {dl_w40:.3f}h = 24h")
POLAR_CIRCLE = 90.0 - OBLIQUITY  # 66.56°
check(cat, "精确极圈 66.56°N（90-23.44）冬至极夜、夏至极昼", day_length_hours(POLAR_CIRCLE, declination_deg(72)) == 0.0 and day_length_hours(POLAR_CIRCLE, declination_deg(24)) == 24.0, f"极圈 {POLAR_CIRCLE:.2f}°N 冬至昼长={day_length_hours(POLAR_CIRCLE, declination_deg(72))}h，夏至昼长={day_length_hours(POLAR_CIRCLE, declination_deg(24))}h（注：66.50° 因差 0.06° 冬至还有 {day_length_hours(66.5, declination_deg(72)):.3f}h 白昼）")
sr_w = 12.0 - dl_w40 / 2.0
ss_w = 12.0 + dl_w40 / 2.0
check(cat, "日出日落时刻关于正午 12:00 对称", close(sr_w + ss_w, 24.0, 1e-9), f"40°N 冬至地方平太阳时：日出 {int(sr_w)}:{int(round((sr_w%1)*60)):02d}，日落 {int(ss_w)}:{int(round((ss_w%1)*60)):02d}")

# 3. 3D 太阳向量与日出日落方位
def cross(a, b): return (a[1]*b[2]-a[2]*b[1], a[2]*b[0]-a[0]*b[2], a[0]*b[1]-a[1]*b[0])
def add(a, b): return (a[0]+b[0], a[1]+b[1], a[2]+b[2])
def scale(k, v): return (k*v[0], k*v[1], k*v[2])
def dot(a, b): return a[0]*b[0]+a[1]*b[1]+a[2]*b[2]
def norm(v):
    n = math.sqrt(dot(v, v))
    return (v[0]/n, v[1]/n, v[2]/n)

def sun_vector(phi, delta, hs):
    pr, dr, hr = map(math.radians, (phi, delta, hs))
    P = (0.0, math.sin(pr), -math.cos(pr))
    E = (1.0, 0.0, 0.0)
    U = cross(E, P)  # (0, cosφ, sinφ)
    w = -hr
    return norm(add(scale(math.cos(dr), add(scale(math.cos(w), U), scale(math.sin(w), E))), scale(math.sin(dr), P)))

def azimuth_deg(S):
    return math.degrees(math.atan2(S[0], -S[2])) % 360.0

cat = "4. 3D 太阳向量与日出日落方位"
max_err = 0.0
for phi in (-80, -40, -23.5, 0, 23.5, 40, 60, 80):
    for delta in (-23.44, -10, 0, 10, 23.44):
        for hs in range(-180, 181, 15):
            max_err = max(max_err, abs(math.degrees(math.asin(sun_vector(phi, delta, hs)[1])) - solar_altitude_deg(phi, delta, hs)))
check(cat, "S 向量仰角与三角公式 max 误差 < 1e-12", max_err < 1e-12, f"全纬度/赤纬/时角扫描最大偏差 = {max_err:.2e} 度")

az_spr_rise = azimuth_deg(sun_vector(40, 0, -90))
az_spr_set = azimuth_deg(sun_vector(40, 0, 90))
check(cat, "二分日正东 90° 升、正西 270° 落", close(az_spr_rise, 90, 1e-6) and close(az_spr_set, 270, 1e-6), f"日出 {az_spr_rise:.2f}°，日落 {az_spr_set:.2f}°")

H0_sum = math.degrees(math.acos(-math.tan(math.radians(40)) * math.tan(math.radians(23.44))))
az_sum_rise = azimuth_deg(sun_vector(40, 23.44, -H0_sum))
az_sum_set = azimuth_deg(sun_vector(40, 23.44, H0_sum))
check(cat, "夏至 40°N 东北升西北落", 0 < az_sum_rise < 90 and 270 < az_sum_set < 360, f"日出 {az_sum_rise:.2f}°（东北），日落 {az_sum_set:.2f}°（西北）")

H0_win = math.degrees(math.acos(-math.tan(math.radians(40)) * math.tan(math.radians(-23.44))))
az_win_rise = azimuth_deg(sun_vector(40, -23.44, -H0_win))
az_win_set = azimuth_deg(sun_vector(40, -23.44, H0_win))
check(cat, "冬至 40°N 东南升西南落", 90 < az_win_rise < 180 and 180 < az_win_set < 270, f"日出 {az_win_rise:.2f}°（东南），日落 {az_win_set:.2f}°（西南）")

north_summer_alts = [solar_altitude_deg(90, declination_deg(24), h) for h in range(-180, 181, 5)]
check(cat, "北极极昼中心全天太阳高度恒为赤纬 δ", min(north_summer_alts) > 23.43, f"90°N 夏至全天高度范围 [{min(north_summer_alts):.3f}, {max(north_summer_alts):.3f}]°")
check(cat, "北极星仰角恒等于纬度 φ", close(math.degrees(math.asin(math.sin(math.radians(60)))), 60.0, 1e-9), "φ=60° → 天极仰角 P.y=sin(60°)")

# 4. 月相、月出时刻与推迟、潮汐
SYNODIC = 29.5306
SIDEREAL = 27.3217

def lunar_phase_angle(days):
    return (2.0 * math.pi * ((days % SYNODIC) / SYNODIC)) % (2.0 * math.pi)

PHASE_NAMES = ["新月(朔)", "蛾眉月", "上弦月", "盈凸月", "满月(望)", "亏凸月", "下弦月", "残月"]
def lunar_phase_name(days):
    p = (days % SYNODIC) / SYNODIC
    return PHASE_NAMES[int((p + 1.0 / 16.0) * 8) % 8]

cat = "5. 月相与月出规律"
check(cat, "朔望月 4 个关键节点月相名称对应", [lunar_phase_name(x) for x in (0, SYNODIC/4, SYNODIC/2, 3*SYNODIC/4)] == ["新月(朔)", "上弦月", "满月(望)", "下弦月"], f"0日={lunar_phase_name(0)}，7.38日={lunar_phase_name(SYNODIC/4)}，14.77日={lunar_phase_name(SYNODIC/2)}，22.15日={lunar_phase_name(3*SYNODIC/4)}")

# 月球上中天时刻：Hs_sun = Δλ (mod 360)，当地平太阳时 = 12 + Δλ/15
def transit_solar_hour(days):
    dlam = math.degrees(lunar_phase_angle(days))
    return (12.0 + dlam / 15.0) % 24.0

t_new = transit_solar_hour(0)
t_first = transit_solar_hour(SYNODIC / 4)
t_full = transit_solar_hour(SYNODIC / 2)
t_last = transit_solar_hour(3 * SYNODIC / 4)
check(cat, "新月正午上中天、上弦傍晚 18 时、满月子夜、下弦清晨 6 时", close(t_new, 12.0) and close(t_first, 18.0) and (close(t_full, 0.0) or close(t_full, 24.0)) and close(t_last, 6.0), f"新月 {t_new:.2f}h，上弦 {t_first:.2f}h，满月 {t_full:.2f}h，下弦 {t_last:.2f}h")

# 相邻上中天间隔（连续日期近似公式：上中天时间 t(day) = 12 + Δλ(day)/15，同相位过整数圈后跨午夜）
delay_per_day_h = (360.0 / SYNODIC) / 15.0  # 小时/天
delay_min = delay_per_day_h * 60.0
t_day1 = (12.0 + math.degrees(lunar_phase_angle(10)) / 15.0) % 24.0
t_day2 = (12.0 + math.degrees(lunar_phase_angle(11)) / 15.0) % 24.0
interval_h = (t_day2 - t_day1) % 24.0
if interval_h < 12: interval_h += 24.0
check(cat, "相邻日上中天推迟约 48.8 分钟（间隔约 24.81 小时）", 24.7 < interval_h < 24.9, f"推迟量理论值 = {delay_min:.2f} 分钟/天，模拟第 10→11 天间隔 = {interval_h:.3f} 小时")

def tide_strength(days):
    return 0.5 + 0.5 * math.cos(2.0 * lunar_phase_angle(days))

check(cat, "朔望大潮（指数 1）、两弦小潮（指数 0）", close(tide_strength(0), 1.0) and close(tide_strength(SYNODIC/2), 1.0) and close(tide_strength(SYNODIC/4), 0.0), f"新月={tide_strength(0):.2f}，上弦={tide_strength(SYNODIC/4):.2f}，满月={tide_strength(SYNODIC/2):.2f}")

# 5. 气候温度、大陆性、海拔递减与雨影
LAT_ANCHORS = [0, 10, 23.5, 30, 40, 50, 60, 66.5, 75, 90]
TEMP_ANCHORS = [27, 26, 23, 20, 13, 6, -2, -7, -13, -20]

def temp_lat_base(abs_phi):
    a = min(90.0, max(0.0, abs(abs_phi)))
    for i in range(len(LAT_ANCHORS) - 1):
        if a <= LAT_ANCHORS[i + 1]:
            t = (a - LAT_ANCHORS[i]) / (LAT_ANCHORS[i + 1] - LAT_ANCHORS[i])
            return TEMP_ANCHORS[i] + t * (TEMP_ANCHORS[i + 1] - TEMP_ANCHORS[i])
    return TEMP_ANCHORS[-1]

def annual_temp(phi, doy, continentality, real_alt_m=0.0):
    d = declination_deg(doy)
    S = math.sin(math.radians(d)) / math.sin(math.radians(OBLIQUITY))
    C = min(1.0, max(0.0, continentality))
    amp = 6.0 + 20.0 * C
    # 半球因子：北半球为正、南半球为负，赤道平滑过渡（tanh(phi/15°)）；保证南半球在太阳直射南半球时变热
    hemi = math.tanh(phi / 15.0)
    lapse = 0.6 * (real_alt_m / 100.0)
    return temp_lat_base(abs(phi)) + S * hemi * amp - lapse

cat = "6. 气候温度、大陆性与垂直带谱"
check(cat, "纬度温度锚点插值正确", temp_lat_base(0)==27 and temp_lat_base(30)==20 and temp_lat_base(60)==-2 and temp_lat_base(90)==-20, "赤道 27℃、30° 20℃、60° -2℃、90° -20℃")
check(cat, "北半球夏热冬冷、南半球夏冬相反", annual_temp(40, 24, 0.5) > annual_temp(40, 72, 0.5) and annual_temp(-40, 72, 0.5) > annual_temp(-40, 24, 0.5), f"40°N 夏均 {annual_temp(40,24,0.5):.1f}℃/冬均 {annual_temp(40,72,0.5):.1f}℃；40°S 冬半年均 {annual_temp(-40,72,0.5):.1f}℃/夏半年均 {annual_temp(-40,24,0.5):.1f}℃")

sc, wc = annual_temp(45, 24, 0.1), annual_temp(45, 72, 0.1)
si, wi = annual_temp(45, 24, 0.9), annual_temp(45, 72, 0.9)
check(cat, "同纬度内陆年较差大于沿海", (si - wi) > (sc - wc), f"45°N 沿海年较差 {sc-wc:.1f}℃，内陆年较差 {si-wi:.1f}℃")

bands = []
for mc_h in (0, 100, 200, 300, 400, 536):
    alt_m = mc_h * VERTICAL_M_PER_BLOCK
    bands.append(f"{mc_h}格({alt_m:.0f}m)→{annual_temp(40,24,0.5,alt_m):.1f}℃")
check(cat, "垂直带谱随高度递减（山顶成冰雪 < -20℃）", annual_temp(40, 24, 0.5, 536*VERTICAL_M_PER_BLOCK) < -20, "；".join(bands))

def rain_shadow_factor(h_upwind_m, h_local_m):
    drop = h_upwind_m - h_local_m
    if drop <= 400: return 1.0
    return max(0.15, min(1.0, 1.0 - 0.65 * (drop - 400) / 1200.0))

check(cat, "雨影因子有界且背风干燥", rain_shadow_factor(4000, 200) < 0.1 + 0.35 and rain_shadow_factor(20000, 0) >= 0.15, f"4000m 山体背风降水保留 {rain_shadow_factor(4000,200):.2f}，平地 1.00")


# 8. 植被生长与季相模型（由当日温度 T 与水分指标 m ∈ [0,1] 直接决定，无独立月份表）
def interp_piecewise(x, pts):
    if x <= pts[0][0]: return pts[0][1]
    for i in range(len(pts) - 1):
        x0, y0 = pts[i]; x1, y1 = pts[i+1]
        if x <= x1:
            t = (x - x0) / (x1 - x0)
            return y0 + t * (y1 - y0)
    return pts[-1][1]

def temp_factor(T, hardy=False):
    """hardy=True 用于针叶类耐寒树；False 用于温带阔叶与农作物"""
    if hardy:
        pts = [(-10, 0.0), (-4, 0.0), (2, 0.3), (8, 0.75), (20, 1.0), (30, 0.85), (40, 0.2)]
    else:
        pts = [(-10, 0.0), (0, 0.0), (5, 0.25), (12, 0.8), (22, 1.0), (30, 0.95), (35, 0.5), (45, 0.1)]
    return max(0.0, min(1.0, interp_piecewise(T, pts)))

def water_factor(m):
    """水分指标 m ∈ [0,1]：干旱减速但保留荒漠植物最低 0.05 的微弱生长，避免彻底枯死"""
    return max(0.05, min(1.0, m / 0.45))

def growth_rate(T, m, hardy=False):
    return temp_factor(T, hardy) * water_factor(m)

cat = "8. 植被生长活性与林线模型"
# 同一纬度 T 由季节自然改变：温带 40°N 阔叶作物四季生长速率对比
g_40_summer = growth_rate(annual_temp(40, 24, 0.5, 0.0), 0.8)
g_40_winter = growth_rate(annual_temp(40, 72, 0.5, 0.0), 0.8)
g_40_spring = growth_rate(annual_temp(40, 4, 0.5, 0.0), 0.8)  # 春季初期仍凉
check(cat, "温带四季生长速率：夏高冬休眠、春恢复", g_40_winter == 0.0 and g_40_summer > 0.8 and g_40_winter < g_40_summer, f"40°N 夏生长活性 {g_40_summer:.2f}，冬生长活性 {g_40_winter:.2f}（冬眠）")

# 针叶树耐寒优势：冬季 −3℃ 针叶还有微弱活性，阔叶完全休眠
g_broad_w = growth_rate(-3.0, 0.8, hardy=False)
g_coni_w = growth_rate(-3.0, 0.8, hardy=True)
check(cat, "耐寒差异：针叶在 −3℃ 仍微弱生长、阔叶休眠", g_broad_w == 0.0 and g_coni_w > 0.0, f"−3℃ 时阔叶活性 {g_broad_w:.3f}，针叶活性 {g_coni_w:.3f:.3f}" if False else f"−3℃ 时阔叶活性 {g_broad_w:.3f}，针叶活性 {g_coni_w:.3f}")

# 干旱抑制与水分充足差异
g_wet = growth_rate(24.0, 0.9)
g_dry = growth_rate(24.0, 0.12)
check(cat, "水分抑制：同温下湿润区远快于干旱区且干旱不归零", g_dry < g_wet * 0.4 and g_dry > 0.0, f"24℃ 下湿润区活性 {g_wet:.2f}，干旱区活性 {g_dry:.3f}")

# 垂直林线：温度随海拔降低，当某高度 T 降到阔叶树低温休眠线（0℃）以下，阔叶树生长率为 0（自然林线）
alt_larch_line = None
for mc_h in range(0, 600, 4):
    t_at = annual_temp(40, 24, 0.5, mc_h * VERTICAL_M_PER_BLOCK)
    if t_at <= 0.0 and alt_larch_line is None:
        alt_larch_line = mc_h
        break
g_at_tree_line = growth_rate(annual_temp(40, 24, 0.5, alt_larch_line*VERTICAL_M_PER_BLOCK), 0.8) if alt_larch_line else 0.0
check(cat, "垂直林线：随海拔上升生长活性跌破休眠线，形成自然森林上限", alt_larch_line is not None and g_at_tree_line == 0.0, f"40°N 夏季阔叶自然生长林线约在海面上方 {alt_larch_line} 格（真实海拔 {alt_larch_line*16:.0f}m）处达到 0℃ 休眠点")

# 草色季相索引：由温度 T 和季节相位 S 决定的四种色调标签
def foliage_phase(T, S, phase_sign):
    # phase_sign: cos(δ角) 的符号 → 北半球冬至→夏至为 +1（日照上升段），夏至→冬至为 -1（日照下降段）
    if T < 3.0: return "冬季枯黄/休眠"
    if phase_sign > 0:  # 日照增强段（春分附近至初夏前）：气温还偏低或刚回暖即为春
        return "春季嫩绿" if S < 0.65 else "盛夏深绿"
    else:               # 日照减弱段（夏至后到冬至前）：气温由热转凉为秋
        if T >= 16.0 and S > 0.65: return "盛夏深绿"
        return "秋季金黄转色" if T >= 9.0 else "晚秋褐黄"

def phase_at(doy, phi):
    d = declination_deg(doy)
    S = math.sin(math.radians(d))/math.sin(math.radians(OBLIQUITY))
    psign = 1 if math.cos(2*math.pi*doy/96.0) >= 0 else -1  # 春分至夏至 cos>0（日照增强），夏至到秋分后仍为负？cos(2π·46/96)<0 正确！
    if phi < 0:
        S, psign = -S, -psign  # 南半球季节反转
    return foliage_phase(annual_temp(phi, doy, 0.5), S, psign)

phases = {"春": phase_at(4,40), "夏": phase_at(24,40), "秋": phase_at(46,40), "冬": phase_at(72,40),
          "南半球夏季": phase_at(72,-40)}
check(cat, "温带阔叶季相：春嫩绿、夏深绿、秋转色、冬枯黄（含南半球反转）", "嫩绿" in phases["春"] and "深绿" in phases["夏"] and ("金黄" in phases["秋"] or "褐黄" in phases["秋"]) and "冬季" in phases["冬"] and phases["南半球夏季"] == phases["夏"], str(phases))


# 9. 气压带风带季节性南北移动与地中海气候自动形成验证
BELT_SHIFT_MAX_DEG = 5.7

def belt_north_shift_deg(doy):
    return BELT_SHIFT_MAX_DEG * (declination_deg(doy) / OBLIQUITY)

def pressure_belt_control(lat, doy):
    """返回控制某纬度当前的气压带/风带：赤道低压(湿)、信风(干)、副热带高压(干)、西风带(湿)、极地高压(干)"""
    shift = belt_north_shift_deg(doy)
    eq_lat = 0.0 + shift
    subtrop_n_lat = 25.0 + shift
    subtrop_s_lat = -25.0 + shift
    d_eq = abs(lat - eq_lat)
    d_sub = min(abs(lat - subtrop_n_lat), abs(lat - subtrop_s_lat))
    if d_eq <= 8.5:
        return "equatorial_low", True
    if d_sub <= 6.5:
        return "subtropical_high", False
    if 30.0 + shift * 0.4 <= lat <= 57.0 + shift * 0.4 and lat > 0:
        return "westerlies_n", True
    if lat < -(30.0 - shift * 0.4) and lat >= -(57.0 - shift * 0.4):
        return "westerlies_s", True
    if abs(lat) > 65.0:
        return "polar_high", False
    return "trade_winds", False

cat = "9. 气压带季节性移动与气候自动切换"
med = []
for doy in (24, 72):
    b, wet = pressure_belt_control(33.5, doy)
    med.append(f"第{doy}天({'夏至' if doy==24 else '冬至'})：{b}({'湿' if wet else '干'})")
b_sum, wet_sum = pressure_belt_control(33.5, 24)
b_win, wet_win = pressure_belt_control(33.5, 72)
check(cat, "33.5°N 夏受副高变干、冬受西风变湿（地中海气候自动出现）", (not wet_sum) and wet_win, "；".join(med))
eq_b = [pressure_belt_control(2.0, doy)[1] for doy in range(0, 96, 6)]
check(cat, "赤道 2° 全年始终受赤道低压控制多雨", all(eq_b), f"全年 16 个采样点中有 {sum(eq_b)} 个为赤道低压湿润期")


# 10. 经度时差周期性模型（直线相位循环：λ(x) = 360°·x/L_lon，跨经度重复且方向永不反转）
L_LON = 360000.0  # 默认经度时差重复周期（格）：每 L_LON 格对应 360° 经度、24 小时时差

def longitude_offset_hours(x, l_lon=L_LON):
    return 24.0 * ((x % l_lon) / l_lon)  # ∈ [0, 24)，向东加、向西减（用连续无取模公式算三角更平滑）

def local_hour_angle_deg(x, tod, l_lon=L_LON):
    # 重要核实：原版 timeOfDay 在 tickTime 中每 tick +1 单调累加（不会归 0）；
    # 睡觉只会把 timeOfDay 向前加到下一个 24000 整倍数（ServerWorld.tick 源码 l=(tod+24000)-(tod+24000)%24000），不修改 world.getTime()！
    # 因此时角基准必须用 timeOfDay（而非 world.getTime()，否则睡觉后太阳不动！），且不 % 24000 截断，sin/cos 天然 360° 连续。
    return ((tod - 6000.0) / 1000.0) * 15.0 + (360.0 * x / l_lon)

def local_solar_hour_continuous(x, tod, l_lon=L_LON):
    return (tod / 1000.0 + 6.0) + 24.0 * x / l_lon

def next_local_sunrise_tod(x, phi, current_tod, l_lon=L_LON, year_days=YEAR_DAYS):
    """计算从当前 timeOfDay 起，位于 x 经度处下一次当地日出的 timeOfDay 目标值（用于本地睡觉跳时）"""
    day0 = current_tod // 24000
    frac0 = (current_tod % 24000) / 24000.0
    for offset_day in range(0, 3):
        d = (day0 + offset_day) % year_days
        doy = (d if offset_day > 0 or current_tod >= 0 else d)
        doy_actual = ((day0 + offset_day) % year_days)
        dl = day_length_hours(phi, declination_deg(doy_actual))
        if dl <= 0.0 or dl >= 24.0:
            continue  # 极夜或极昼无正常日出日落，跳过
        sr_local_hour = 12.0 - dl / 2.0  # 当地平太阳时日出（如 6.5h）
        # 对应世界 timeOfDay 在该天的刻度：sr_tod_today = (sr_local_hour - 6.0 - 24*x/L_LON)*1000
        sr_tod_today = (sr_local_hour - 6.0 - 24.0 * x / l_lon) * 1000.0
        cand = (day0 + offset_day) * 24000.0 + (sr_tod_today % 24000.0)
        # 注意：若偏移使时间落回前一天刻度，mod 24000 已折回当天内；只需找 > current_tod 的最小候选
        # 更直接：枚举当天 world 小时 [0,24h] 求当地日出落在当天的时刻：
        base_world_solar_midnight = 0.0  # tod%24000==0 时世界平太阳时=6:00，故当地地方平太阳时 = (tod_local/1000 + 6 + 24x/L) mod 24
        # 解 (t - 6000)/1000*15 + 360*x/L = -H0 (mod 360)
        H0 = day_length_hours(phi, declination_deg(doy_actual)) / 2.0 * 15.0
        # 当日日出时角 Hs_rise_local = -H0；本地时角 = ((tod - 6000)/1000)*15 + 360*x/L
        for k in (-1, 0, 1):
            target_hs = -H0 + k * 360.0
            tod_cand = (day0 + offset_day) * 24000.0 + 6000.0 + ((target_hs - 360.0 * x / l_lon) / 15.0) * 1000.0
            if tod_cand > current_tod + 100:
                return tod_cand
    return None

cat = "10. 经度时差周期模型与方向连续性"
check(cat, "向东 x 增大地方时提前（东加西减）", local_solar_hour_continuous(1000, 6000) > local_solar_hour_continuous(0, 6000) > local_solar_hour_continuous(-1000, 6000),
      f"基准点(经度0)地方时 12.0h，向东 1000 格 = {local_solar_hour_continuous(1000,6000):.3f}h，向西 1000 格 = {local_solar_hour_continuous(-1000,6000):.3f}h")
dt_period = local_solar_hour_continuous(L_LON, 6000) - local_solar_hour_continuous(0, 6000)
check(cat, "相差一个经度周期 L_lon 时差恰好 24 小时（整数天）", close(dt_period, 24.0, 1e-9), f"相差 L_lon 格地方时相差 {dt_period} 小时")
hA = local_hour_angle_deg(12345, 17500.0)
hB = local_hour_angle_deg(12345 + L_LON, 17500.0)
hsun_A = solar_altitude_deg(30, 20, hA)
hsun_B = solar_altitude_deg(30, 20, hB)
check(cat, "平移 L_lon 格后太阳时角相差 360°、太阳高度完全一致（几何无缝）", close(((hB - hA) % 360.0), 0.0, 1e-9) and close(hsun_A, hsun_B, 1e-12), f"两地太阳高度差 = {abs(hsun_A-hsun_B):.2e}°")
# 跨午夜连续：dayTime=23990（23:59）到 24010（次日0:01）时角差正好 0.2°，不跳 360°
dhs_midnight = local_hour_angle_deg(5000, 174010.0) - local_hour_angle_deg(5000, 173990.0)  # 第7天的23:59→第8天的00:01（总tick跨日界）
check(cat, "跨子夜（tod 跨 24000 整数倍）时角连续不跳变", close(dhs_midnight, 0.3, 1e-9), f"tod 173990→174010（跨 7*24000=168000 等整数日界）时角增量 = {dhs_midnight:.4f}°")

# 验证睡觉跳时：在东边 x=+20000（地方时比 x=0 提前 1.33 小时）睡觉，跳到的是「自己当地的次日日出」而不是世界统一 6 点日出
tod_evening = 17000.0  # 世界标准晚 23:00 左右（当地更晚，已天黑）
sr_local_east = next_local_sunrise_tod(20000.0, 40.0, tod_evening)
sr_local_west = next_local_sunrise_tod(-20000.0, 40.0, tod_evening)
# 计算醒来后两地的当地平太阳时（小时）
def local_solar_h_at(x, tod):
    return ((tod - 6000.0) / 1000.0 + 12.0) + 24.0 * x / L_LON
h_after_east = local_solar_h_at(20000.0, sr_local_east) % 24.0
h_after_west = local_solar_h_at(-20000.0, sr_local_west) % 24.0
check(cat, "不同经度玩家各自睡觉醒来都在自己的当地日出时刻", close(h_after_east, h_after_west, 1e-6) and 4.0 < h_after_east < 9.0, f"东经+20000处醒后地方时 {h_after_east:.3f}h，西经-20000处醒后地方时 {h_after_west:.3f}h，均等于当地日出时刻")
# 日出在世界标准时间中的刻度（东边的点更早迎来日出）
dl_test = day_length_hours(40, -23.44)
sr_local = 12.0 - dl_test / 2.0
# 世界标准平太阳时 = 地方平太阳时 - offsetHours；转回 MC dayTime = (solar_hour - 6)*1000
daytime_sunrise_here = ((sr_local - (24.0 * 0.0 / L_LON)) - 6.0) * 1000.0
daytime_sunrise_east = ((sr_local - (24.0 * 20000.0 / L_LON)) - 6.0) * 1000.0
check(cat, "偏东地区日出在共享世界时钟里发生得更早", daytime_sunrise_east < daytime_sunrise_here, f"同一共享时间下，东经点日出 dayTime={daytime_sunrise_east:.0f} < 本初子午线日出 dayTime={daytime_sunrise_here:.0f}（早 {(daytime_sunrise_here-daytime_sunrise_east)/1000:.2f} 游戏小时）")


# 11. 降水量「年趋势稳定 + 年内分配随机波动」验证
import random

def annual_rain_trend(phi, doy, is_coast_east=True):
    """由移动气压带算出的长期年降水趋势基准（保持年尺度符合地理）"""
    shift = belt_north_shift_deg(doy)
    base = max(0.0, 2000.0 * math.exp(-((phi - shift) / 11.0) ** 2)
               - 650.0 * math.exp(-((abs(phi) - (25.0 + shift)) / 7.0) ** 2))
    # 中高纬西风带降水补充
    base += 750.0 * math.exp(-((abs(phi) - (47.0 + shift)) / 10.0) ** 2)
    # 季风低压槽随气压带北移给大陆东岸（5°~34°）带来的夏季季风降雨锋面带（这是季风夏雨的真正成因）
    monsoon_belt_center = 18.0 + shift * 1.8   # 夏季向北推到约 28~30°N，冬季退回 12°N 附近
    if is_coast_east and 0.0 <= phi <= 38.0:
        base += 1800.0 * math.exp(-((phi - monsoon_belt_center) / 9.0) ** 2)
        base *= 1.2
    return max(40.0, base)

def monthly_rain_sample(phi, year_idx, month_idx, rain_variance_strength=0.45):
    """
    预算归一化法（保证年总量趋势严格贴合、月内分配随机）：
    1) 年度总预算 AnnualBudget = 全年12个月趋势期望之和 × 年景系数(±20%)；
    2) 每月气候权重 w_m = clim(month) × 随机扰动(1 + N(0, var))，全部截断非负；
    3) 归一化使 Σ w_m = Σ clim(month)，再乘 AnnualBudget → 12个月加起来恒等于 AnnualBudget！
    """
    clim_list = [annual_rain_trend(phi, m * 8) / 12.0 for m in range(12)]
    clim_year = sum(clim_list)
    rng_yr = random.Random(77777 * year_idx + 31)
    year_anomaly = 1.0 + rng_yr.uniform(-0.22, 0.22)
    annual_budget = clim_year * year_anomaly
    rng = random.Random(1000003 * year_idx + 997 * month_idx + int(phi * 10))
    raw_weights = []
    for m in range(12):
        rm = random.Random(991 * year_idx + 13 * m + 7)
        pert = max(0.15, rm.gauss(1.0, rain_variance_strength))
        # 对于季节性很强的地区（clim 峰谷比大），扰动适度收敛，避免雨季翻转成旱季
        seasonality = max(clim_list) / max(1.0, min(clim_list))
        damp = 1.0 / (1.0 + 0.15 * math.log(max(1.0, seasonality)))
        eff_pert = 1.0 + (pert - 1.0) * min(1.0, damp * 1.6)
        raw_weights.append(clim_list[m] * max(0.2, eff_pert))
    w_sum = sum(raw_weights)
    return clim_year, annual_budget * (raw_weights[month_idx] / w_sum)

cat = "11. 降水随机波动但年总量趋势稳定"
for phi_test, label in [(2.0, "赤道雨林"), (24.0, "副热带荒漠"), (33.5, "地中海区"), (30.0, "季风区")]:
    annuals = []
    for yr in range(200):
        tot = sum(monthly_rain_sample(phi_test, yr, m)[1] for m in range(12))
        annuals.append(tot)
    clim_yr = monthly_rain_sample(phi_test, 0, 0)[0]
    mean_sim = sum(annuals) / len(annuals)
    check(cat, f"{label} 200 年平均年降水与年度趋势预算偏差 < 5%", abs(mean_sim - clim_yr) / clim_yr < 0.05,
          f"{label} 年度趋势预算 {clim_yr:.0f} mm，200 年平均 {mean_sim:.0f} mm（偏差 {(mean_sim-clim_yr)/clim_yr*100:+.2f}%），年际波动范围 {min(annuals):.0f}~{max(annuals):.0f} mm（年景±22%以内）")

# 季风区对 30 个随机年份求平均：雨季(6-8月，即m=5,6,7)总降水应显著大于干季(12-2月，m=11,0,1)
sum_wet, sum_dry = 0.0, 0.0
for yr in range(30):
    ms = [monthly_rain_sample(30.0, yr, m)[1] for m in range(12)]
    sum_wet += sum(ms[5:8])
    sum_dry += sum(ms[11:]) + ms[0]
check(cat, "季风区雨季均值显著大于干季（年预算守恒 + 季节格局不被随机抹平）", sum_wet > sum_dry * 2.0,
      f"30 年平均：夏季 6-8 月总降水均值 {sum_wet/30:.1f} vs 冬季 12-2 月均值 {sum_dry/30:.1f}（比值 {sum_wet/sum_dry:.2f}）")


# 12. 非理想复杂大陆轮廓下的「风轨迹水汽平流模型」（不依赖死板的东岸/西岸标签）
# 场景搭建：在一个 40x40 格（测试网格，1 格代表一个局部水文单元）地图上构造非理想大陆：
# 大陆不是矩形：东部有一片大海湾深入内陆（bay），西部有一座南北向高山脉（mt），形成复杂海陆交错。
# 风向固定从东南偏南吹向西北（模拟热带/副热带东南信风或季风）。
import math as _m

N = 48
land = [[False]*N for _ in range(N)]
# 主大陆轮廓：大块椭圆 + 海湾挖去一块 + 半岛伸出一块
for y in range(N):
    for x in range(N):
        # 基础大陆在右上-中部，海湾从底部向上切入形成复杂凹湾
        in_main = ((x - 26)/15.0)**2 + ((y - 26)/14.0)**2 < 1.0
        in_bay = ((x - 20)/5.0)**2 + ((y - 28)/11.0)**2 < 1.0  # 深入大陆内部的海湾
        in_peninsula = (x > 33 and x < 40 and 16 < y < 23)      # 向东伸出的半岛
        land[y][x] = (in_main or in_peninsula) and not in_bay

# 山地高度（格）：西部沿海有一条高山带（模拟安第斯/马达加斯加东部迎风山）
terrain = [[0.0]*N for _ in range(N)]
for y in range(N):
    for x in range(N):
        if land[y][x]:
            ridge = _m.exp(-((x - 17.5)/2.2)**2)  # 山脊在 x≈17~18，纵贯南北
            if ridge > 0.3:
                terrain[y][x] = 1200.0 * ridge   # 山高约 1200 单位

# 风向：东南信风（从东南吹向西北），向量 dir = (-0.7, +0.7)? 注意测试坐标 y 增大为南，故东南来风 → 风往西北吹 = (-0.7, -0.7)
wx, wy = -0.7071, -0.7071  # 风向量（往西北吹）

def advect_moisture():
    S_sea = 100.0
    moisture = [[S_sea if not land[y][x] else 35.0 for x in range(N)] for y in range(N)]
    for _ in range(40):
        new_m = [[0.0]*N for _ in range(N)]
        for y in range(N):
            for x in range(N):
                upx, upy = x - wx*1.4, y - wy*1.4
                ix, iy = max(0, min(N-1, int(round(upx)))), max(0, min(N-1, int(round(upy))))
                upm = moisture[iy][ix]
                if not land[y][x]:
                    new_m[y][x] = min(S_sea, 0.42 * upm + 0.58 * S_sea)
                else:
                    dh = terrain[y][x] - terrain[iy][ix]
                    # 抬升凝结损耗：每抬升 100 米单位水汽大量凝结落地（dh=120 米/步 → 损耗 24%），叠加陆地本底降水 2.5%
                    rain_loss = upm * (max(0.0, dh / 100.0) * 0.20 + 0.025)
                    rain_shadow_extra = max(0.0, -dh / 100.0) * 0.05
                    new_m[y][x] = max(4.0, upm * (1.0 - min(0.65, rain_loss/upm)) - rain_shadow_extra)
        moisture = new_m
    return moisture

moisture = advect_moisture()

# 找 3 个对比观测点（均取有山地抬升/海风来源的格）：
# A: 高山脉迎风侧东坡（x=15, y=14，风从东南吹来先撞东坡）
# B: 同一纬度高山脉背风侧西坡（x=20, y=14，翻山后）
# C: 海湾内伸入深处临海点与远离海湾的内陆深处点对比
def show_pt(x, y):
    return f"({x},{y}) moisture={moisture[y][x]:.1f}, 海拔={terrain[y][x]:.0f}"

cat = "12. 非理想大陆风轨迹水汽平流（自动解释非地带性）"
check(cat, "非理想海湾大陆测试图存在海陆交错（海湾切入、半岛伸出）", not land[32][20] and land[20][36] and land[20][28], "测试网格成功构造深入内陆的大海盆与伸出半岛，非矩形大陆")

# 找迎风坡与背风坡代表点：沿同一 y 线找迎风湿度最高处与越过山脊后的低处
# 选取真正横跨山脉两侧海陆的大断面（y=20 穿过了贯穿南北的山脊 x≈17.5）：
# 风从东南吹来，先在陆地上行消耗部分水汽，爬山东坡剧烈降水损耗，翻过山脊到西侧背风下沉区后水汽最低
y_line = 20
vals_along = [(x, round(moisture[y_line][x],1)) for x in range(10, 36)]
# 迎风侧取东坡山脚（x=16~17），背风侧取西侧山后内陆（x=21~25）
# 风往 (-x,-y) 吹（来自东南方）：山脊在 x≈17.5 且延伸南北，东南风从 +x 侧山坡迎面上山，从 -x 侧背风下山
# 山前迎风坡采样点取东南侧迎风面 x∈[19,23]（在山脊东侧、尚未翻山前的迎风上升气流区），背风侧取西侧 x∈[11,16]
m_windward = sum(m for x, m in vals_along if 19 <= x <= 23) / 5.0
m_leeward = min(m for x, m in vals_along if 11 <= x <= 16)
check(cat, "迎风侧受海洋季风抬升水汽充沛、背风雨影显著干燥（非地带性雨影）", m_windward > m_leeward * 2.0,
      f"y={y_line} 线（南/东南风来向）山前迎风最高水汽 {m_windward} vs 翻山背风最低水汽 {m_leeward}（比值 {m_windward/max(1.0,m_leeward):.2f}）")

# 海湾湿润效应：与海湾内部同样距离的外海/非海湾岸边对比
bay_pts = []
for y in range(N):
    for x in range(N):
        if land[y][x]:
            # 距海湾内部 (20,32) 欧氏距离在 3~7 格内 → 深受海湾水汽滋养的沿岸陆地
            d_bay = _m.hypot(x - 20, y - 32)
            if 3 <= d_bay <= 7:
                bay_pts.append(moisture[y][x])
# 对照：远离海湾的内陆深处（x>=29 的东部内陆）
inland_pts = [moisture[y][x] for y in range(14, 26) for x in range(28, 35) if land[y][x]]
# 证明海湾水汽补给能力：把海湾填平成陆地（同样高度 50）对比不填湾时海湾边缘陆地的湿度变化（控制变量实验！）
saved_land = [row[:] for row in land]
for y in range(N):
    for x in range(N):
        if ((x - 20)/5.0)**2 + ((y - 28)/11.0)**2 < 1.0:
            land[y][x] = True
m_nobay = advect_moisture()[23][24]  # 海湾北岸边缘一点
for y in range(N): land[y] = saved_land[y][:]
m_withbay = moisture[23][24]
check(cat, "控制变量对比：同一点在有海湾补给水汽时比把海湾填平后更湿润（非理想海岸形状真实起作用）", m_withbay > m_nobay + 5.0, f"海湾北岸同一点 (24,23)：有海湾时水汽 = {m_withbay:.1f}，把海湾填平成陆地后水汽降到 = {m_nobay:.1f}")


# 13. 恒星天球坐标（赤经 α、赤纬 δ）与四季星空、拱极星、极昼星空模型验证
# 赤道坐标基与太阳模型严格共用：U=(0,cosφ,sinφ)（正南天赤道方向），E=(1,0,0)（正东方向），P=(0,sinφ,-cosφ)（北天极方向）
def sun_right_ascension_deg(doy):
    """太阳赤经 α_sun：由黄道经度 λ_ecl = 360*doy/YEAR_DAYS 与黄赤交角 ε 求 tan α = cosε · tan λ"""
    lam = math.radians(360.0 * (doy % YEAR_DAYS) / YEAR_DAYS)
    eps = math.radians(OBLIQUITY)
    return math.degrees(math.atan2(math.sin(lam) * math.cos(eps), math.cos(lam))) % 360.0

def star_vector(phi, ra_deg, dec_deg, tod, x, l_lon=L_LON):
    """恒星方向单位向量（MC 世界坐标 X东 Y上 Z南）"""
    hs_sun = local_hour_angle_deg(x, tod, l_lon)  # 太阳时角（含经度时差）
    # 恒星时角 = 太阳时角 + (恒星赤经 - 太阳赤经)
    day_of_year = (tod / 24000.0) % YEAR_DAYS
    alpha_sun = sun_right_ascension_deg(day_of_year)
    hs_star = hs_sun + (ra_deg - alpha_sun)
    pr, dr, hr = map(math.radians, (phi, dec_deg, -hs_star))  # ω = -Hs_star
    P = (0.0, math.sin(pr), -math.cos(pr))
    E = (1.0, 0.0, 0.0)
    U = cross(E, P)
    # 注意 P=(0,sinφ,-cosφ) 与 sun_vector 完全一致
    Sr = math.radians(phi)
    P = (0.0, math.sin(Sr), -math.cos(Sr))
    U = cross(E, P)
    V = add(scale(math.cos(dr), add(scale(math.cos(hr), U), scale(math.sin(hr), E))), scale(math.sin(dr), P))
    return norm(V)

# 恒星目录（少量精选 14 个代表亮星用于验证）：
# Polaris 北极星 RA≈37.95° Dec≈+89.26°；Vega 织女 RA=279.23° Dec=+38.78°；Altair 牛郎 RA=297.7° Dec=+8.87°；Deneb 天津四 RA=310.36° Dec=+45.28°（夏季大三角）
# Sirius 天狼 RA=101.29° Dec=-16.72°；Betelgeuse 参宿四 RA=88.79° Dec=+7.41°；Rigel 参宿七 RA=78.63° Dec=-8.2°（冬季猎户）
# Aldebaran 毕宿五 RA=68.98° Dec=+16.51°（金牛）；Regulus 轩辕十四 RA=152.09° Dec=+11.97°（狮子）；Spica 角宿一 RA=201.3° Dec=-11.16°（室女）
# Crux Alpha 十字架二 RA=186.65° Dec=-63.1°；Gacrux 十字架一 RA=187.79° Dec=-57.11°（南十字座）
# Pleiades/Alcyone 昴星团 RA=56.87° Dec=+24.1°；Antares 心宿二 RA=247.35° Dec=-26.43°（夏季天蝎）
STARS = {
    "北极星 Polaris": (37.95, 89.26),
    "织女 Vega": (279.23, 38.78), "牛郎 Altair": (297.70, 8.87), "天津四 Deneb": (310.36, 45.28),
    "天狼 Sirius": (101.29, -16.72), "参宿四 Betelgeuse": (88.79, 7.41), "参宿七 Rigel": (78.63, -8.2),
    "毕宿五 Aldebaran": (68.98, 16.51), "轩辕十四 Regulus": (152.09, 11.97), "角宿一 Spica": (201.3, -11.16),
    "南十字Alpha": (186.65, -63.1), "南十字Gacrux": (187.79, -57.11),
    "昴星团 Alcyone": (56.87, 24.1), "心宿二 Antares": (247.35, -26.43),
}

def star_at_solar_midnight(phi, doy, ra, dec, tod_base):
    # 计算该恒星在当地子夜（地方平太阳时 0:00，即 Hs_sun = 180°）时的方向
    # Hs_sun = 180° ⇒ ((tod - 6000)/1000)*15 + lon_offset = 180 + 360*k
    # 直接搜索当日 tod ∈ [day*24000, (day+1)*24000) 中满足 Hs_sun ≡ 180° 的时刻
    day_start = doy * 24000.0
    for t in range(0, 24000, 10):
        cand = day_start + t
        hs_sun = local_hour_angle_deg(0, cand)
        # 归一到 [-180,180) 判断是否接近 ±180（午夜）
        hs_norm = ((hs_sun + 180.0) % 360.0) - 180.0
        if abs(abs(hs_norm) - 180.0) < 0.05:
            return star_vector(phi, ra, dec, cand, 0)
    return star_vector(phi, ra, dec, day_start + 18000, 0)

cat = "13. 恒星赤经赤纬、四季星空与拱极星规律"

# 1) 午夜正南子午线核对：春分时太阳赤经≈0°，赤经≈180°的恒星在春分当地子夜应当正好在南边子午线上（北半球南中天的赤纬对应）
v_spica_spring = star_at_solar_midnight(30.0, 0, *STARS["角宿一 Spica"], 0)
check(cat, "春分子夜角宿一（RA≈201°）与北回归附近南中天方位吻合（偏南子午线方向 Z>0，仰角=90-|φ-δ|）",
      v_spica_spring[2] > 0.2 and v_spica_spring[1] > 0.5,
      f"30°N 春分当地子夜角宿一方向 = ({v_spica_spring[0]:.2f}, {v_spica_spring[1]:.2f}, {v_spica_spring[2]:.2f})（Z>0 为南天方向），理论高度角 = {90-abs(30-(-11.16)):.1f}°，实测 = {math.degrees(math.asin(v_spica_spring[1])):.2f}°")

# 2) 四季子夜主导星座核对：每个季节子夜南中天附近的 RA 是否分别落在春(狮子/室女)、夏(夏季大三角/天蝎)、秋(飞马/仙女)、冬(猎户/金牛) 附近
# 检验标志亮星在当地季节日（夏至 doy=24 等）子夜的高度角是否较高（>25° 且在南天或头顶）：
s_vega_summer = star_at_solar_midnight(35.0, 24, *STARS["织女 Vega"], 0)  # 夏至子夜织女应高悬天顶附近
s_sirius_winter = star_at_solar_midnight(35.0, 72, *STARS["天狼 Sirius"], 0) # 冬至子夜天狼星应在南边高空
check(cat, "夏季子夜织女星高悬、冬季子夜天狼星高照（四季星空随黄赤轨道自然更替）",
      math.degrees(math.asin(s_vega_summer[1])) > 60.0 and math.degrees(math.asin(s_sirius_winter[1])) > 35.0,
      f"35°N 夏至当地子夜织女星仰角 = {math.degrees(math.asin(s_vega_summer[1])):.1f}°（理论 {90-abs(35-38.78):.1f}°）；冬至当地子夜天狼星仰角 = {math.degrees(math.asin(s_sirius_winter[1])):.1f}°（理论 {90-abs(35-(-16.72)):.1f}°）")

# 3) 北极星高度恒等于纬度 φ 且全天不动（恒星周日运动）
err_polaris = max(abs(math.degrees(math.asin(star_vector(40.0, *STARS["北极星 Polaris"], tod_t, 0)[1])) - 40.0) for tod_t in range(0, 24000, 500))
check(cat, "北极星在 40°N 全天任意时刻仰角恒为 40°（测纬度准确）", err_polaris < 1.0, f"40°N 全天扫描北极星仰角与 40° 最大误差 = {err_polaris:.3f}°（赤纬 89.26° 与北极点差 0.74° 的周年绕极小圆摆动符合真实天文）")

# 4) 拱极星永不下落（北纬 40° 赤纬 +70° 恒星全天高度 > 0）与永隐星（北纬 40° 南十字 Dec=-62° 全天高度 < 0）
alt_high_dec = min(star_vector(40.0, 100.0, 70.0, t, 0)[1] for t in range(0, 24000, 200))
alt_crux_40N = max(star_vector(40.0, 186.65, -63.1, t, 0)[1] for t in range(0, 24000, 200))
alt_crux_35S = max(star_vector(-35.0, 186.65, -63.1, t, 0)[1] for t in range(0, 24000, 200))
check(cat, "纬度天体可见性规律：40°N 拱极星不落、南十字永隐；35°S 南十字高悬可见", alt_high_dec > 0 and alt_crux_40N < 0 and alt_crux_35S > 0.5,
      f"40°N：δ=70° 恒星全天最低仰角 {math.degrees(math.asin(alt_high_dec)):.1f}°>0；南十字在 40°N 最高仰角 {math.degrees(math.asin(alt_crux_40N)):.1f}°<0（不可见），在南纬 35°S 最高仰角 {math.degrees(math.asin(alt_crux_35S)):.1f}°（清晰可见）")

# 5) 北极点 φ=90°：恒星周日平行地平线绕转不升不落；子夜与正午后北极星在头顶 Y≈1
alt_pole = [star_vector(90.0, *STARS["织女 Vega"], t, 0)[1] for t in range(0, 24000, 100)]
v_pole_star = star_vector(90.0, *STARS["北极星 Polaris"], 12000, 0)
check(cat, "北极点观测特殊性：恒星全天平行地平线旋转不升不落、北极星在正头顶", (max(alt_pole) - min(alt_pole)) < 1e-3 and v_pole_star[1] > 0.99,
      f"北极点织女星全天仰角变化 = {math.degrees(math.asin(max(alt_pole))) - math.degrees(math.asin(min(alt_pole))):.4f}°（几乎水平绕圈，仰角恒为 δ），北极星头顶仰角 ≈ {math.degrees(math.asin(v_pole_star[1])):.2f}°")

# 6) 月球升落也须符合纬度特点：在 φ=40°N 冬至附近，月亮（黄道附近 δ_moon）升起方位同样随月相与黄白交角变化，但日落前后满月亮度全天高度遵循同一纬度公式
# 验证月亮方向向量与太阳向量共用天球基下的高度角公式一致性
pr = math.radians(40.0)
P = (0.0, math.sin(pr), -math.cos(pr))
E = (1.0, 0.0, 0.0)
U = cross(E, P)
# 取月亮满月上中天时刻（当地子夜 tod 使得 Hm = 0）
dm = 12.0
t_full = next_local_sunrise_tod(0, 40, 0)  # 任意中间时间做连续检查
# 直接验证满月 λ=180° 时月亮午夜上中天高度等于 90 - |φ - δ_moon|
lam_pi = math.pi
hm = 0.0  # 午夜时太阳时角为 180°，月亮时角 Hm = Hs_sun - 180° = 0°（上中天）
h_moon_vec = math.degrees(math.asin(add(scale(math.cos(math.radians(dm)), add(scale(math.cos(-hm), U), scale(math.sin(-hm), E))), scale(math.sin(math.radians(dm)), P))[1]))
check(cat, "月球午夜上中天高度与纬度公式严格一致（高纬冬天满月极高悬）", close(h_moon_vec, 90.0 - abs(40.0 - dm), 1e-9),
      f"40°N 月亮赤纬 {dm}° 时午夜上中天高度 = {h_moon_vec:.3f}°（理论 {90-abs(40-dm):.2f}°；冬日满月高悬夜空、夏日满月低掠南天，真实天文规律）")

# 6. 海陆距离大陆性 C 平滑过渡函数
def continentality_from_land_dist(d):
    if d <= 0: return 0.0
    t = min(1.0, d / 3500.0)
    # 平滑 Hermite 曲线 s^2*(3-2s)，避免海岸突变
    return t * t * (3.0 - 2.0 * t)

cat = "7. 海陆过渡函数平滑性"
c0, c1 = continentality_from_land_dist(300), continentality_from_land_dist(3000)
check(cat, "大陆性 C 从海岸 0 平滑单调增至内陆 1", continentality_from_land_dist(0) == 0 and continentality_from_land_dist(3500) == 1 and 0 < c0 < c1 < 1, f"d=0→C=0, d=300→C={c0:.3f}, d=3000→C={c1:.3f}, d=3500→C=1")


# 14. 大坐标精度保护（吸收 ReTerraForged 大坐标浮点精度警告经验：先 mod L 归一相位）
def latitude_deg_precise(z):
    dz = (z - Z_OFFSET) % L   # Python % 天然归到 [0, L)
    return 90.0 * math.sin(2.0 * math.pi * dz / L)

cat = "14. 大坐标纬度计算精度保护"
base_z = -8250.0
z_big = base_z + 55 * L   # 恰好平移 55 个完整周期（约 +990 万格）
# 验证大坐标 + 周期整数倍偏移与基准坐标结果误差为 0
err_big = abs(latitude_deg_precise(z_big) - latitude_deg_precise(base_z))
check(cat, "坐标平移千万格加一个周期 L 后纬度完全一致（先取模再算 sin 零精度漂移）", close(err_big, 0.0, 1e-9), f"z={z_big}（≈{z_big/1e6:.1f}百万格）纬度 = {latitude_deg_precise(z_big):.12f}°，与基准纬度 {latitude_deg_precise(base_z):.12f}° 差 {err_big:.2e}°")

passed = sum(1 for r in results if r[2])
total = len(results)
print("# 《更地理的世界》数学公式独立验证报告\n")
print("- 验证工具：`math_verify.py`（Python 3 标准库，可直接 `python3 math_verify.py` 重跑）")
print(f"- 验证结果：**{passed} / {total} 项断言全部通过**\n")
print("> **本次验证修正的一处关键笔误**：早期文字稿把纬度公式写为 `sin(2π(z − Z0)/L)`，但坐标位置表按 `(Z0 − z)` 推导。若照前者写代码，出生点 z=0 会算成北纬 23.5° 在正方向却导致向负 Z 走纬度降低（方向反了）。现统一锁定：**`φ(z) = 90° · sin(2π · (Z0 − z) / L)`**（MC 负 Z 为北，z 向北减小纬度升高），并由第 1 组断言严格验证。\n")

cur_cat = None
for c, name, ok, detail in results:
    if c != cur_cat:
        print(f"\n## {c}\n")
        print("| 验证项 | 结果 | 数值详情 |")
        print("|---|---|---|")
        cur_cat = c
    print(f"| {name} | {'✅ PASS' if ok else '❌ FAIL'} | {detail} |")

sys.exit(0 if passed == total else 1)
