# 山野轨迹 (TrailPeak) v3.0 Pro — iOS 液态玻璃风全功能户外徒步地图

在 v2.0 基础上一次性集成专业户外核心引擎，兼顾轻量单包与 GitHub Actions 稳定云端出包。

## v3.0 Pro 新增硬核能力
1. **BRouter 离线/在线自动算路**：内置官方 `IBRouterService.aidl` 接口（本机安装 BRouter App 时完全离线算路；无离线服务时自动回退 BRouter 云端接口），支持徒步/爬山/山地车/骑行 4 种画像，并内置 **5°×5° 九宫格 `.rd5` 区块断点续传下载器**。
2. **Mapsforge 离线矢量地图 (`.map`)**：集成 `osmdroid-mapsforge:6.1.20`，点击右侧导入即可直接加载几十 MB 级的省级离线矢量地图。
3. **本地 SRTM `.hgt` 离线 DEM 高程与坡度引擎**：导入 `.hgt` 后支持离线查询任意点海拔、计算地形坡度（显示在坐标芯片与添加路点框中）并自动补全路线高程。
4. **Garmin / Coros `.fit` 二进制轨迹解析**：纯 Kotlin 原生解码 `.fit` 文件（经纬度、增强海拔、速度、时间戳）。
5. **iOS 液态玻璃地图气泡聚合**：路点与地理照片在地图拉远时自动聚合成半透明数字气泡，点击平滑放大展开。
6. **地图随航向旋转**：支持双指旋转手势，长按右下定位按钮一键切换“行进方向朝上 / 正北朝上”。

## GitHub 云端自动出包
将解压后的 `TrailPeak-v3.0-Pro` 全部文件（含 `.github/workflows/build-apk.yml`）推送到 GitHub 仓库 `main` 分支，等待约 2～3 分钟即可在 **Actions → TrailPeak-v3.0-Pro-APK** 下载安装包。
