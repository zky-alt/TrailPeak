# 山野轨迹 (TrailPeak) — 户外徒步登山安卓地图 v1.0

一款专为国内户外徒步、登山、穿越场景从零搭建的轻量级开源安卓地图 App，基于 Kotlin 与 [osmdroid](https://github.com/osmdroid/osmdroid) 构建，自带 GitHub Actions 云端自动打包 APK 配置。

## 核心功能（v1.0 MVP）

- **国内友好多图源（WGS-84 / CGCS2000 零偏移）**：
  - 内置 **Esri 卫星影像**、**Esri 地形图**、**OpenTopoMap 等高线**、**OpenStreetMap**。
  - 原生预留 **天地图卫星影像 / 地形晕渲** 入口（在 App 设置中填入自己免费申请的天地图 Token 即可使用）。
  - 支持 **自定义 XYZ 图源**，并内置 `CoordTransform.kt`（WGS-84 / GCJ-02 互转工具）方便后续扩展高德/腾讯等图源。
- **后台 GPS 轨迹录制与实时仪表盘**：
  - 前台服务保活（适配 Android 14），息屏装兜也能持续记录；自动过滤漂移点。
  - 顶部实时显示：海拔、徒步里程、累计爬升、用时、GPS 精度与速度。
- **GPX 轨迹导入与导出**：
  - 可直接导入两步路、六只脚等平台下载的标准 `.gpx` 路线叠加在地图上作参考。
  - 结束记录后自动生成标准 GPX 1.1 文件（含轨迹点与已标记航点），一键分享保存。
- **离线区域下载**：
  - 进山前在 Wi-Fi 下框选当前屏幕山区范围，自动缓存 Z10–Z16 级瓦片到本地，断网可用。
- **户外航点标记**：
  - 一键标记水源、营地、岔路口、垭口、危险点，本地持久化保存。

---

## 如何用 GitHub 云端免费打包 APK（无需安装 Android Studio）

### 方式 A：电脑端操作（最省事，3 分钟出包）
1. 将本压缩包解压得到 `TrailPeak` 文件夹。
2. 登录 [GitHub](https://github.com)，新建一个仓库（例如 `TrailPeak`，公开或私有均可）。
3. 将解压后的所有文件（**注意包含隐藏文件夹 `.github/workflows/build-apk.yml`**）上传或 `git push` 到仓库的 `main` 分支：
   ```bash
   cd TrailPeak
   git init
   git add .
   git commit -m "Initial TrailPeak v1.0"
   git branch -M main
   git remote add origin https://github.com/<你的用户名>/TrailPeak.git
   git push -u origin main
   ```
4. 推送完成后，在 GitHub 仓库顶部点击 **Actions**，等待约 2～3 分钟绿色对勾出现。
5. 点击该次构建记录，拉到页面底部 **Artifacts**，下载 `TrailPeak-APK`，解压即可得到 `TrailPeak-v1.0-debug.apk` 安装到手机。

### 方式 B：电脑本地 Android Studio 打包
1. 打开 Android Studio，选择 **Open** 并选中解压后的 `TrailPeak` 文件夹。
2. 等待 Gradle 自动同步依赖完成。
3. 点击顶部菜单 **Build > Build Bundle(s) / APK(s) > Build APK(s)** 即可生成安装包。

---

## 如何免费开启国内高清「天地图」图源
1. 前往国家地理信息公共服务平台 [天地图开发者控制台](https://console.tianditu.gov.cn/) 注册并创建一个免费的“浏览器端/移动端”应用，获取 `tk`（Token）。
2. 打开「山野轨迹」App，点击右侧 **设置** 图标，粘贴 `tk` 保存。
3. 点击 **图层切换**，选择「天地图 卫星影像」或「天地图 地形晕渲」即可。
