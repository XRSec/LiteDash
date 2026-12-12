# 轻舟 LiteDash

> **Lightweight Android Web & Homelab Container**  
> 面向自托管服务、Homelab 控制台、路由器管理后台与现代 Web App 的轻量级 Android 原生容器（API 24–36 / Capacitor 8 / Java）。

轻舟基于 Capacitor 8 与原生 Android（Java）构建，主打 **多站点 WebView 保活秒切、标准 HTTP 智能缓存与离线回退、长按悬浮球左右快切手势、Android 15/16 Edge-to-Edge 安全区精准控制**，以及克制的 **Obsidian Glass** 原生交互面板。

---

## 核心特性

### 1. 多站点 WebView 保活池与长按左右快切
- **LRU 多页保活（`WebTabPoolManager`）**：默认同时保活 5 个活跃站点（可在设置中调整为 3 / 5 / 8），切换站点采用带方向感的原生过渡动画，保留滚动位置、表单草稿、WebSocket / SSE 长连接及已登录子路径（如 OpenWrt LuCI 认证会话），无需重新加载。
- **悬浮球手势交互（`FloatingBallController`）**：
  - **单击**：半隐藏态唤醒，正常态展开/收起弧形快捷菜单（刷新 / 长按强刷、后退、前进、桌面/移动 UA 切换、主页、控制台、设置）。
  - **短按拖动**：自由拖拽并智能吸附左右边缘，记忆纵向位置，3.5 秒无操作自动贴边半隐藏；软键盘（IME）弹出时自动上移避让底部输入区。
  - **长按左右滑动**：长按约 280ms 触发震动反馈并呼出顶部毛玻璃切页 HUD（显示上一站 / 当前站 / 下一站与保活状态），手指不松开向左/右滑动即可连续步进预览，松手零重载切入目标站点。

### 2. 标准 HTTP 智能缓存与离线回退
- **遵循站点缓存策略 + 有更新即更新（`OfflineCacheManager` + `HttpCachePolicy`）**：
  - 解析并持久化 `Cache-Control`、`Expires`、`ETag`、`Last-Modified` 元数据。
  - 联网时新鲜缓存零延迟命中；缓存过期、带 `no-cache` / `must-revalidate` 或主文档请求时自动发条件请求（`If-None-Match` / `If-Modified-Since`），命中 `304 Not Modified` 直接复用副本，返回 `200 OK` 即时原子更新快照。
  - 断网、超时、DNS 失败或遇到 `502 / 503 / 504` 时自动降级展示本地历史快照，并在顶部展示可一键重试的轻提示胶囊。
- **严格鉴权与内网后台保护**：
  - 关闭拦截器自动重定向跟随，遇 `3xx`、`401/403`、`/api/`、`/cgi-bin/`、SSE、含 `Authorization` 请求头以及带 `Set-Cookie` / `no-store` / `private` 的响应直接交还 WebView 原生网络栈且不落盘缓存，彻底避免路由器或自托管后台重定向丢 Cookie 与反复要求重新登录。
  - 支持站点级缓存模式切换：**智能跟随 + 离线回退** / **纯原生直通** / **离线优先**。

### 3. Android 15/16（`targetSdk 36`）Edge-to-Edge 安全区与真 Alpha 采色
- **三种站点级顶栏模式（`SafeAreaController`）**：
  - **智能安全顶栏（默认）**：原生容器垫出精确的 `statusBars` / `displayCutout` 顶部安全区与底部导航/软键盘高度，并向子级 WebView 清零透传 Insets，杜绝原生 + 网页双重留白。
  - **纯沉浸透传**：原生 0 顶部内边距，原样透传安全区 Insets 并注入 `dp` 级 CSS 变量，适配自带 `viewport-fit=cover` 的现代 Web App。
  - **极简全屏**：隐藏系统栏并向 WebView 消费 `systemBars` 与 `displayCutout`，让 `viewport-fit=cover` 站点也能真正顶格全屏。
- **顶部背景自动吸取与状态栏反色**：基于 `document.elementsFromPoint()` 执行 Porter-Duff Source-Over Alpha 混色计算，并自动跳过全屏半透明遮罩层（`scrim` / `backdrop`），防止侧边栏遮罩将状态栏误染为纯黑或将半透明提示横幅误染为纯红，同时自动切换状态栏深浅图标。

### 4. 面向 Homelab 与自托管控制台的实用工具
- **内外网双地址自动路由**：为站点同时配置 LAN 与 WAN 地址，内网探测不可达时自动切换公网通道。
- **网络与安全**：支持全局代理及单站独立代理、内网自签名 SSL 证书一键信任、局域网组播锁（MulticastLock）。
- **交互与防误触**：`SafeSwipeRefreshLayout` 仅在屏幕顶部边缘允许下拉刷新，避免干扰复杂 SPA 列表与表格滚动；支持长按保存图片/复制链接、Data URI / Blob 文件导出至系统下载目录、WebRTC 相机/麦克风/定位权限按站记忆、自定义 UA、单站/全局缩放、JSON 配置导入导出以及 Eruda 移动端调试面板。

---

## 模块架构

```text
LiteDash/
├── capacitor.config.json                    # Capacitor 配置（已禁用内置 SystemBars Insets 冲突）
├── www/index.html                           # 内置引导页 / 站点入口
└── android/app/src/
    ├── main/java/com/example/zashcontainer/
    │   ├── MainActivity.java                # 顶层编排器、生命周期、返回栈与下载/权限桥接
    │   ├── WebTabPoolManager.java           # 多站点 WebView LRU 保活池与过渡动画
    │   ├── FloatingBallController.java      # 44dp 悬浮球、弧形菜单与长按左右快切 HUD
    │   ├── SafeAreaController.java          # Edge-to-Edge WindowInsets、三模式切换与 Alpha 采色
    │   ├── OfflineCacheManager.java         # 本地磁盘缓存、304 条件校验与离线快照降级
    │   ├── HttpCachePolicy.java             # 纯 Java HTTP 缓存头与安全透传判定规则
    │   ├── SiteManager.java                 # 站点持久化、延迟双探与配置导入导出
    │   ├── SiteItem.java                    # 站点模型（安全区/缓存模式/lastUrl/代理/权限）
    │   ├── SiteUrlHelper.java               # 同源校验、URL 归一化与 lastUrl 安全恢复
    │   ├── PwaManifestManager.java          # W3C Web App Manifest 探测
    │   ├── FaviconManager.java              # 内存 + 磁盘双级 Favicon 缓存
    │   ├── SafeSwipeRefreshLayout.java      # 顶部边缘防误触下拉刷新容器
    │   ├── PanelDialogs.java                # 控制台、站点编辑、系统设置与快速直达弹窗
    │   ├── UiKit.java / LiteDashTheme.java  # Obsidian Glass 视觉体系与原生 UI 组件
    │   ├── ErrorPageRenderer.java           # 离线 / 连接失败极简错误页
    │   └── AppBridgePlugin.java             # Capacitor 原生桥接插件
    └── test/java/com/example/zashcontainer/
        ├── HttpCachePolicyTest.java         # HTTP 缓存策略与 3xx/鉴权透传单测
        ├── SafeAreaColorTest.java           # CSS Alpha 混色与明暗亮度判定单测
        └── SiteUrlHelperTest.java           # 同源比对与 lastUrl 恢复单测
```

---

## 环境要求与构建

- **Node.js** >= 18
- **JDK** 17 或 21（Gradle 8.14.3；若系统默认 JDK 版本更高，请通过 `JAVA_HOME` 指定 JDK 17/21）
- **Android SDK**（`compileSdk = 36`，`targetSdk = 36`，`minSdk = 24`）

### 安装依赖与构建 Debug APK

```bash
# 1. 安装 Capacitor 依赖
npm ci

# 2. 运行单元测试并编译 Debug APK
cd android
./gradlew testDebugUnitTest assembleDebug --no-daemon
```

产物路径：`android/app/build/outputs/apk/debug/app-debug.apk`

### 推送到真机调试

```bash
adb install -r android/app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n com.example.zashcontainer/.MainActivity
```

---

## License

ISC
