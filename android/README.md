# Sugar Life · Android App

基于 [sugar-dashboard](https://github.com/UID000000001/sugar-dashboard) 封装与增强的原生 Android 客户端。完整保留原版玻璃质感仪表盘、双主题、本地自定义壁纸与图片自动取色，并补充 Android 原生体验。

## 客户端特性

- **零延迟离线首屏**：Web 静态资源与 `Outfit` 字体完整内置于 APK，通过 `WebViewAssetLoader` 在安全上下文（`https://appassets.androidplatform.net`）中加载，避免国内网络环境下的 Google Fonts 阻塞。
- **实时加密数据 + 离线缓存**：自动拉取 `https://uid000000001.github.io/sugar-dashboard/assets/live.enc.json`（可在客户端设置中修改为自己的部署地址），并在本地缓存最近一次有效的加密数据，断网仍可解密查看。
- **本机加密记住口令**：解锁弹窗支持勾选「记住口令」，使用 `AndroidKeyStore`（AES-256-GCM）加密存储于本机，下次打开自动解锁；可随时在设置中一键「锁定并清除口令」。
- **原生本机电量自动上报（替代 Tasker）**：无需额外权限，通过 Android `BatteryManager` 读取实时电量与充电状态，结合 `WorkManager` 每 30 分钟后台自动通过 GitHub `repository_dispatch`（`event_type: "battery"`）同步到仪表盘；默认自动复用解锁后的 `SETTINGS_SYNC_TOKEN`，也支持填入独立 fine-grained PAT。
- **沉浸式边缘全屏**：透明状态栏与导航栏，自动计算刘海屏/手势条安全区，并随仪表盘深色 / 浅色 / 跟随系统主题实时切换状态栏图标颜色。
- **原生交互体验**：
  - 下拉刷新（智能避让设置抽屉与解锁弹窗，不与滚动冲突）
  - 原生多选图片选择器（支持自定义背景多张导入、压缩与取色）
  - 返回键优先关闭设置抽屉 / 弹窗，主页双击返回退出
  - 外部链接自动调用系统浏览器打开
  - 自适应图标（含 Android 13+ Material You 单色图标）与启动屏

## 项目结构

```text
android/
├── sync-web.mjs                 # 将仓库根目录的 Web 文件同步并注入 Android 桥接钩子
├── web-extras/                  # Android 专用字体、样式与 JS 桥接脚本
├── app/src/main/
│   ├── assets/www/              # 同步生成的内置 Web 资源
│   ├── java/.../sugardashboard/
│   │   ├── MainActivity.kt      # 边缘全屏 WebView 宿主、下拉刷新、图片选择、返回键
│   │   ├── SugarJsBridge.kt     # JS ↔ Kotlin 安全桥接接口
│   │   ├── SecurePrefs.kt       # AndroidKeyStore AES-256-GCM 凭据加密与配置存储
│   │   ├── LiveDataProxy.kt     # 远程 live.enc.json 代理与离线缓存回退
│   │   ├── BatteryReporter.kt   # 本机电量采集与 GitHub Actions dispatch 上报
│   │   └── BatterySyncWorker.kt # WorkManager 30 分钟周期后台电量上报
│   └── res/                     # 自适应图标、启动屏与主题资源
└── build.gradle.kts
```

## 本地构建

```bash
# 1. 如果更新了根目录的网页文件，先同步到 Android assets
node android/sync-web.mjs

# 2. 构建 Debug / Release APK
cd android
./gradlew assembleDebug
./gradlew assembleRelease
```

使用自己的签名密钥构建正式版时，可通过环境变量指定：

```bash
SUGAR_KEYSTORE_PATH=/path/to/release.jks \
SUGAR_KEYSTORE_PASSWORD=xxx \
SUGAR_KEY_ALIAS=sugar \
SUGAR_KEY_PASSWORD=xxx \
./gradlew assembleRelease
```
