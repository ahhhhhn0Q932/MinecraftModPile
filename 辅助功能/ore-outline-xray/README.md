> 最新版本：`0.1.24` —— 修复切换世界数据时 `WorldDataStore.holder()` 在 `ConcurrentHashMap.computeIfAbsent` 内部嵌套调用 `loadInto` 再执行 `stores.put` 引发的 `IllegalStateException: Recursive update` 致命崩溃。

# OreOutline Xray（矿石线框透视）

> 目标版本：**Minecraft 1.20.1** · 加载器：**Fabric** · 渲染兼容：**Sodium 0.5.x（同时兼容无 Sodium 原版渲染）**
> 当前状态：**v0.1.0 已构建出 jar（`build/libs/ore-outline-xray-0.1.21.jar`），未做游戏内实测**

详细方案见 **[docs/方案报告.md](./docs/方案报告.md)**。

## 功能
一键开关（默认 **V** 键），组合快捷键（不占用原版单键、不与其他 Mod 抢键）：默认 **Alt+V** 开关、**Alt+R** 轮换渲染样式、**Alt+G** 轮换搜索模式、**Alt+B** 切换边框/面；可在 ModMenu「⑥ 快捷键」分类里自由把修饰键改成 无（恢复单键 V 等）/Ctrl/Shift，或换主键，三种搜索模式：

1. **传统扫描（SCAN）**：高效扫描客户端已加载区块。调色板预判（整段无目标矿直接跳过）+ 主线程按 tick 预算逐区块扫描，结果按区块缓存。
2. **种子反推（SEED）**：按世界种子还原原版矿脉生成——复刻 `ChunkRandom` 种子派生、放置修饰器链（count / rarity_filter / in_square / height_range / biome）、`OreFeature` 椭球矿脉与 `ScatteredOreFeature`（远古残骸）算法，在虚拟地形上模拟 `UNDERGROUND_ORES` 步骤，预测**尚未加载区块**的矿石。后台单线程低优先级逐区块计算。
3. **混合（HYBRID，默认）**：已加载区块以真实扫描为准，未加载区块用种子预测，挖掉后即时消框 + 墓碑黑名单防回显。

## 种子来源
- **单人 / 局域网主机**：自动读取集成服务端真实种子与生成器（精确）。
- **多人服务器**：客户端拿不到服务端生成器，用 `/oox seed <数字>` 手动输入种子；模组用内置原版默认注册表离线构造默认主世界/下界生成器来近似（仅对原版默认世界类型精确；数据包自定义生成不保证）。

## 渲染
- Fabric `WorldRenderEvents.LAST` 自绘：每方块四棱柱描边 + 低透明填充，**关闭深度测试隔墙可见**。
- 按区块合并 VBO、视锥剔除、远离自动释放显存；只用原版 `position_color` 着色器，不注入 Sodium、不改方块透明度，未装 Sodium 也能跑。

## ModMenu 图形设置
装了 **ModMenu**（建议 ≥7.2.2）后在「模组」列表里找到 OreOutline Xray → **设置**，即可打开图形界面：
- 装了 **Cloth Config**（11.1+）：完整图形设置，分「通用 / 范围 / 渲染 / 种子 / 矿种」五个页签（开关、模式下拉、半径滑条、线宽/不透明度、手动种子输入、10 种矿单独开关），保存即生效并写入 `config/ore_outline_xray.json`。
- 没装 Cloth Config：仍有一个回退小窗口可直接开关，其余设置继续用命令。
- 游戏内输入 `/oox config` 也可直接打开设置界面。

## /seed 自动填充与按世界保存扫描数据（0.1.10+）
- **自动捕获种子**：你在聊天栏输入 `/seed`（或在聊天/命令里发 `/seed`），模组拦截服务器返回的种子数字并自动填入手动种子，立即触发种子预测。输入 `/oox seedquery` 也会自动帮你发一次 `/seed` 再自动回填（多人服没 `/seed` 权限时服务器会拒绝，这是服务器权限限制）。
- **按世界隔离保存扫描数据**：每个存档（单人按存档名）/ 每个服务器（按地址）+ 维度 使用独立缓存，退出后写入 `config/ore_outline_xray/worlds/<世界标识>.json`（15 秒自动保存）。换世界不会串矿位，重进同一世界直接带出上次扫描结果。`/oox clearworld` 可清除当前世界的缓存。
- 两个功能都在 ModMenu「种子」页有开关（默认开启）。

## 命令（/oox）
| 命令 | 作用 |
|---|---|
| `/oox` / `/oox toggle` | 查看状态 / 切换开关 |
| `/oox on` `/oox off` | 开 / 关 |
| `/oox mode scan\|seed\|hybrid` | 切换搜索模式 |
| `/oox seed <数字>` | 手动设置世界种子（多人用）；`/oox seed clearseed` 清除 |
| `/oox radius <1-16>` | 显示半径（区块） |
| `/oox fill <0-100>` | 填充透明度（%） |
| `/oox rescan` | 重新扫描/预测 |
| `/oox hud` | 切换左上角 HUD |
| `/oox config` | 直接打开图形设置界面（需装 ModMenu；Cloth 可选） |

## 已知限制（诚实声明）
- 种子预测**不模拟洞穴雕刻**，故 `discard_on_air_exposure=1` 的矿（埋藏钻石、埋藏青金石等）在洞穴附近与实际可能有出入；远古残骸走 `scattered_ore` 单独模拟。
- 跨区块特征（3×3 范围内可写入相邻区块）已按原版逻辑覆盖，但**结构内嵌矿石、化石钻石**等未模拟。
- 多人模式下若服务器用非默认世界类型，预测不可用（自动回退纯扫描）。
- 未做游戏内实测：mixin 注入点、渲染矩阵、RNG 顺序还原均按 1.20.1 反编译源码核对过，但请先在单人测试世界验证。

## 构建
```bash
GRADLE_USER_HOME=<缓存目录> gradle build
# 产物：build/libs/ore-outline-xray-0.1.21.jar
```
依赖：JDK 17、Fabric Loom 1.7.4、fabric-api（运行时必装）。ModMenu 与 Cloth Config 在 `fabric.mod.json` 中声明为 `suggests`（可选），编译期仅 `modCompileOnly` 引用。

## 安装
直接下载已构建好的 jar（无需自己编译）：[`releases/ore-outline-xray-0.1.21.jar`](./releases/ore-outline-xray-0.1.21.jar)（放在 `.minecraft/mods/` 即可）。
也可以自己编译，把 `build/libs/ore-outline-xray-0.1.21.jar` 放进 `.minecraft/mods/`，需要 Fabric Loader ≥0.15 与 Fabric API。
