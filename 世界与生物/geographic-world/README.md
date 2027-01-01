# 更地理的世界 (Geographic World)

Minecraft **1.20.1** Fabric 地理模拟 Mod（包名 `dev.geow`，Mod ID `geographic_world`）。

## 当前版本：Step 0（0.0.1）
- 完成工程骨架与纯 Java 地理/天文/气候数学模型移植（`dev.geow.geo` 下 13 个无状态纯计算类）；
- 单元测试接入 `build`/`jar` 门禁（`GeoModelTest`），修改核心公式若破坏已验证规律会直接阻断打包；
- Step 0 不改变原版世界地形生成，仅提供只读纬度 HUD（5 个预设位置不拖动）与 `/geo` 命令，支持 ModMenu + Cloth Config 参数界面。

## 构建
```bash
export GRADLE_USER_HOME=/sdcard/github/cache/gradle-home
/root/gradle-8.10/gradle-8.10/bin/gradle build
```
产出位于 `build/libs/geographic-world-0.0.1.jar`（发布副本在 `releases/`）。

## 模组规则
- 群系 100% 使用原版 Biome Key，地形不加新方块；
- 材质规则：AI 自绘新物品材质前必须先询问用户；
- 与 Sodium 兼容设计（不触碰 Sodium 内部类）；测试环境无特殊要求时可纯 Fabric 运行。
