# iDuanJuTV 仓库工作手册（AGENTS.md）

> 本文件是给在本仓库内工作的 AI/人类协作者的上下文索引：仓库是什么、代码怎么分层、改哪里、怎么构建与验证。
> 事实以当前 `HEAD` 为准，改动后请同步更新本文件。

## 1. 项目一句话

`i短剧 TV`（包名 `app.iduanju`）是一个面向 **Android TV 8.0+** 的**通用播放框架**，本身不内置任何片源 / 插件 / 频道。
功能全部由用户导入的内容驱动：`.idjplugin` 插件（idj1 规范）、TVBox 配置（单仓/多仓）、Telegram 公开频道、M3U 列表。

- 许可证：**GPL-3.0**（衍生作品必须同样开源）。
- 目标形态：遥控器 D-pad 焦点导航 + 10-foot UI，Jetpack Compose 实现。
- 上游关系：RSS/音视频模块移植自 [legado-E](https://github.com/Luoyacheng/legado-E)（对比 SHA 固定，见 `UPSTREAM-PORT.md`）。

## 2. 仓库总览

```
.
├── README.md                 产品说明、能力清单、免责声明
├── UPSTREAM-PORT.md          legado-E 移植审计：逐文件来源、许可证、依赖处理
├── THIRD_PARTY_NOTICES.md    第三方组件许可全文
├── android/                  唯一的应用实现（Kotlin）
│   ├── app/                  UI + Android 侧运行时（Compose）
│   ├── core/                 纯 Kotlin/JVM 逻辑层（可单测，无 Android 依赖）
│   ├── licensing/            FFmpeg LGPL / HGCurrentPlayer Apache-2.0 文本
│   ├── test-assets/          TVBox 测试用 python_stub、样例
│   ├── docs/                 Android 侧设计稿（截图 + HTML mock）
│   ├── PLAN_ZH.md            路线图
│   └── PROGRESS.md           进度记录
├── shared/
│   ├── tvbox/js/             JS(drpy) 站点运行时 + 内置 lib + bootstrap.js
│   ├── tvbox/py/             Python 站点运行时（base/spider.py、idj_runner.py、ios_site/）
│   └── legado-port/          跨平台共享 fixture 与旧模块资产
├── docs/                     功能/插件/播放器文档与各版本 changelog
├── configs/ examples/ scripts/  示例配置与辅助脚本（source-compat 等）
└── .github/                  CI 与 issue 模板
```

代码体量参考：Kotlin ~204 个文件、Python ~117（大部分是 `shared/tvbox/py/ios_site` 里 vendored 依赖）、JSON 48、Markdown 47。

## 3. 构建与运行

构建脚本位于 `android/`（Gradle KTS + `gradlew` / `gradlew.bat`）。

| 项 | 值 |
|---|---|
| applicationId / namespace | `app.iduanju` |
| minSdk / targetSdk / compileSdk | 26 / 35 / 35 |
| versionCode / versionName | 1655 / `1.6.55-android` |
| Java / Kotlin JVM target | app 17；core 用 `jvmToolchain(21)` |

### 两种 flavor（同一 source set 二选一）

```bash
# 默认：不带内嵌 Python，TVBox Py 站点不可用
./gradlew :app:assembleDebug

# 带 Chaquopy Python（构建时下载 wheel，每个 ABI 约 +17MB）
./gradlew :app:assembleDebug -Pidj.python=true
./gradlew :app:assembleDebug -Pidj.python=true -Pidj.abis=arm64-v8a,armeabi-v7a,x86_64   # 模拟器
```

- `-Pidj.python=true` 时 `src/python/java` 参与编译（`PyRuntime.kt`、`_idj_host.py`）；否则用 `src/nopython/java` 的桩实现。
- 签名：Release 读取环境变量 `ANDROID_KEYSTORE_PATH` / `ANDROID_KEYSTORE_PASSWORD` / `ANDROID_KEYSTORE_ALIAS`，未设置则退回 debug 签名。
- 调试并行安装：`-PidjIsolatedQa=true`（后缀 `.idjqa`）或 `-PidjIsolatedQa=mac`（`.idjqamac`），**不要覆盖用户已装 App**。
- TVBox 脚本在构建期从 `shared/tvbox/js`、`shared/tvbox/py` Sync 到 `build/generated/idj-assets/`。
- `android/test-assets/` 只作为 debug/androidTest assets，**绝不能进 Release**。

### 测试

`android/core` 是主力单测位置：

```bash
./gradlew :core:test                 # JVM 单测
./gradlew :core:test -Plive          # 打开真实网络用例（默认关闭）
./gradlew :app:connectedDebugAndroidTest
```

- JS 运行时用 GraalVM polyglot 在 JVM 上跑（仅 test scope）；Android 真机用 QuickJS。
- 共享 fixture 在 `shared/tvbox/cases.json`、`shared/legado-port/rss-cases.json`。

## 4. 架构分层（改代码先看这里）

```
Compose UI (app/ui, app/tvbox, app/manga, app/plugin, app/tg)
        │
   ViewModel / Screen 状态
        │
core 抽象层  ──  PluginEngine / Spider / ScriptHost / TVBoxEngine
        │
   OkHttp + Jsoup + org.json (+ QuickJS / Chaquopy / JAR)
        │
   shared/tvbox/js|py  脚本站点实现（drpy / CatVod / HOST_ABI）
```

### 4.1 插件系统（idj1）— `android/core/.../core/plugin/`

| 文件 | 职责 |
|---|---|
| `PluginManifest.kt` | manifest 解析与校验（schema=1、type、permissions、capabilities、integrity） |
| `PluginRuntime.kt` | `PluginEngine` 接口 + `PluginGlue`（JS prelude、`export default` 转全局、`__idjCall` 调度） |
| `PluginHost.kt` | 宿主能力：http / storage / login / cloudflare / error |
| `PluginVideo.kt` / `PluginComic.kt` | 视频/短剧 与 漫画 的能力适配 |
| `PluginSubscription.kt` | 订阅列表导入/更新 |
| `M3UImport.kt` | M3U → live 插件条目 |

关键约束（改动时必须保持）：

- 插件是**单文件 JS**，不允许 `import`；入口必须 `export default {…}`。
- prelude 会删除 `globalThis.eval`、冻结 `Function.prototype.constructor`，不要为了兼容性放开。
- 插件不碰播放器：只返回 `streams/subtitles/danmaku/skip/proxy`，解密与代理由原生执行。
- 所有 host 调用走 `__hostRaw(name, argsJSON) -> string`，错误通过 `\u0001E` 前缀的错误信封传递。
- 类型定义在 `docs/plugins/idj-plugin.d.ts`，规范在 `docs/plugins/SPEC_ZH.md`，示例 `docs/plugins/manga18fx/`。

### 4.2 TVBox 引擎 — `android/core/.../core/tvbox/`

| 文件 | 职责 |
|---|---|
| `TVBoxEngine.kt` | 站点调度总入口：初始化、选中站点、统一调用 |
| `Spider.kt` / `SpiderSession.kt` | 统一 Spider 契约与“一站一线程一解释器”的会话封装 |
| `ScriptSpiders.kt` | JS / Python 脚本站点的桥接实现 |
| `ScriptHost.kt` | HOST_ABI 的原生半边（http、html、加解密、压缩、存储、代理） |
| `ParseChain.kt` | 播放解析链（直链/解析器/嗅探） |
| `LiveParser.kt` / `Epg.kt` / `Catchup.kt` | 直播、EPG、回看 |
| `LocalServer.kt` | 本地 HTTP 代理（给播放器/图片用） |
| `HtmlQuery.kt` / `LenientJson.kt` / `TVBoxText.kt` | Jsoup 查询、宽松 JSON、文本清洗 |
| `TVBoxConfig.kt` / `TVBoxState.kt` / `TVBoxCache.kt` / `TVBoxNet.kt` | 配置解析（单仓/多仓）、状态、缓存、网络 |
| `VodModels.kt` | 点播数据模型 |

### 4.3 脚本 ABI（JS 与 Python 共用）

唯一原生入口：

- JS：`globalThis.__tv(name, argsJson) -> json`
- Python：`_idj_host.call(name, args_json) -> json`

返回 `{"v": value}` 或 `{"e": "message"}`；二进制走 Base64；调用阻塞在站点自己的线程。
完整方法表（`http`、`html.*`、`pdfh/pdfa/pd/pdfl`、`hash`、`cipher`、`rsa`、`gbk`、`inflate`、`json5`、`s2t/t2s`、`proxyUrl`、`local.*`）
见 **`shared/tvbox/HOST_ABI.md`**，改 ABI 必须同步 Kotlin 实现、JS bootstrap、Python 桥接与测试。
- Python 站点可声明 `getDependence()`；Runner 会在 `init` 前调用 `loadModule(name)`，相对名解析为站点脚本旁的 `<name>.py` 并按 URL 缓存。
Chaquopy pip 清单见 `android/app/build.gradle.kts`。

### 4.4 app 侧运行时

- `app/src/python/java/app/iduanju/tvbox/runtime/PyRuntime.kt`：Chaquopy 解释器封装；`py/_idj_host.py` 通过 `jclass` 回调 `PyHost.call`。
- `app/src/nopython/java/...`：无 Python 时的降级桩。
- `app/tvbox/*.kt`：TVBox 页（Hub、Config、Store、二维码导入、图片加载）。
- `app/player/*`、`core/cenc`、`core/hls`：Media3 播放与 CENC/HLS 处理。
- `app/tg`、`core/tg`：Telegram 频道抓取（公开频道）。

## 5. 关键文件速查

| 想改什么 | 去哪 |
|---|---|
| 首页/详情/播放器 UI | `android/app/src/main/java/app/iduanju/ui/{home,detail,player,library,search,profile}` |
| 设计 token / 主题 | `app/.../ui/theme`、`app/.../ui/components` |
| 插件安装、权限弹窗 | `app/.../plugin` + `core/.../plugin/PluginManifest.kt` |
| TVBox 配置导入/多仓 | `app/.../tvbox/TVBoxConfigScreen.kt`、`TVBoxStore.kt`、`core/.../tvbox/TVBoxConfig.kt` |
| JS 站点兼容（drpy） | `shared/tvbox/js/bootstrap.js` + `core/.../tvbox/ScriptHost.kt` |
| Python 站点兼容 | `shared/tvbox/py/base/spider.py`、`idj_runner.py` |
| 播放解析/嗅探 | `core/.../tvbox/ParseChain.kt`、`app/.../tvbox/WebSniffer.kt` |
| 版本号 | `android/app/build.gradle.kts` 的 `versionCode/versionName` |
| 变更记录 | `docs/v1.6bXX-*.md`（按版本一文件，新增改动请加新文件） |

## 6. 代码约定与坑

1. **core 必须保持纯 JVM**：不要引入 Android API；需要平台能力时通过接口注入（参考 `PluginEngine`、`ScriptStorage`）。
2. **脚本执行严格单线程**：一个 SpiderSession 一个线程一个解释器，跨线程调用会破坏 QuickJS/Chaquopy 状态。
3. **HTML 节点生命周期**：`html.load` 节点只在本次 spider 调用内有效，调用结束即释放；不要缓存 nodeId 到下一次调用。
4. **`local.*` 按站点命名空间隔离**：键要带站点语义，避免不同站点串数据。
5. **代理地址只在原生拼**：脚本拿 `proxyUrl` 返回的完整前缀自己接 `&k=v`，不要在脚本里硬编码端口。
6. **GBK/编码**：文本解码顺序是 charset → content-type → meta，`ScriptHost` 已内置，不要在外层重复解码。
7. **宽松 JSON**：TVBox 站点常返回 JSON5/带注释/单引号，用 `LenientJson` 或 `json5` host 方法，不要直接 `JSONObject`。
8. **Release 不打包 test-assets / 调试样例**；`debug` source set 才有。
9. **权限模型不能放宽**：插件域名白名单禁止 `*`、IP、端口；升级时权限增加必须二次确认。
10. **GPL-3.0**：任何分发/衍生都必须开源；新增第三方代码要在 `THIRD_PARTY_NOTICES.md` 登记并保留原始许可。
11. **内容红线**：仓库不提交任何片源、插件成品、私有站点导出；示例只用公开/自建 fixture。
12. 提交前跑 `:core:test`；涉及脚本 ABI 的改动要同时更新 `HOST_ABI.md` 与 `shared/tvbox/cases.json`。

## 7. 已知边界

- iOS 侧（原 `STV/Novel/`）已从仓库移除，`UPSTREAM-PORT.md` 中相关路径是历史记录。
- `ios_site/` 只在 iOS 端使用，Android 构建会排除；不要把它当 Android 依赖。
- JAR 站点在 Android 本机运行；跨设备（iOS↔Android）靠局域网桥接，见 `docs/unified-player-tvbox.md`。
- `QuickJsTvEngine.kt` / `JarRuntime.kt` 位于 flavor source set（`src/python` 或 `src/nopython`），不在 `app/.../tvbox/` 主目录里。

## 8. 电视端交互约定（2026-12 修复后）

### 8.1 首页频道切换

- TV 模式下 `HorizontalPager` 不组合，频道栏不能调用 `pager.animateScrollToPage()`。
- 当前页由 `HomeScreen.kt` 的 `tvPage`（`rememberSaveable`）单独驱动；频道栏、频道面板、`HomeJump` 都必须写 `tvPage`。
- 插件启停会改变频道数量，`LaunchedEffect(pages.size)` 负责把 `tvPage` 夹回 `0..lastIndex`。
- 不要改回用 `pager.currentPage` 作为 TV 选中态：部分电视固件上它不会随动画稳定更新，表现为「点了频道没反应」。

### 8.2 遥控器焦点

- 硬规定：不引入新的焦点引擎，不整体替换 Compose 默认焦点搜索；只修「某控件不可聚焦 / 初始焦点到不了」的缺陷。
- `ProfileScreen` 在 TV 下把「扩展与插件」组放在标题后的首屏，并把首焦点请求到「插件」行；手机/平板顺序不变。
- `PluginsScreen` 的已安装插件行、推荐插件行必须是**整行可聚焦**（OK 启停 / 安装），开关本身在 TV 下只做状态显示。
- `focusProperties` 的 `up/down` 只在**同一个 LazyColumn item 内**串联（同组所有行一定同时组合）。跨分组不要显式指向 `FocusRequester`：目标未组合时焦点会卡死；跨组交给默认空间搜索。
- `返回` 键的 `up` 必须为 `null`，`down` 指向首屏第一个可操作行。

### 8.3 插件状态线程模型

- `PluginStore` 的 `plugins` / `subscriptions` 是 Compose `SnapshotStateList`，**只能在主线程读写**。
- `install()` / `remove()` / `setEnabled()` / `addSubscription()` / `reloadFromDisk()` 内部通过 `onMain {}` 切主线程；网络、文件写入、QuickJS 探测仍留在调用线程（通常是 IO）。
- 启动自动更新：`scheduleAutoUpdateOnStart()` 按设备档位延迟（LOW 45s / MEDIUM 30s / HIGH 20s，见 8.15），在 daemon + `MIN_PRIORITY` 线程执行；先并行拉订阅、比较版本，再回主线程更新订阅列表，最后逐个 `install()`。
- 自动更新只更新「已安装」且订阅版本更高的插件，不自动安装新插件；失败保留旧版本。
- 不要在后台线程直接 `plugins.add/remove` 或改 `subscriptions[i]`。

### 8.4 订阅类型过滤

- `PluginStore.HIDDEN_SUBSCRIPTION_TYPES` 目前屏蔽 `novel / music / comic / book / audio / rss`。
- `PluginStore` 在 TV 初始化时以 `tvMode = true` 构造；UI 与自动更新统一调用 `store.entryVisible(...)`（内部按 `tvMode` 门控），手机 / 平板保持原有安装入口。
- 订阅条目、推荐插件安装入口、`订阅` 的「全部安装」都必须调用 `store.entryVisible(...)`，避免隐藏类型仍被安装。
- 没有显式 `type` 的老订阅用名称 / id 关键字兜底（小说 / 听书 / 音乐 / 漫画 / novel / music / comic / manga 等）；显式 `type` 优先，避免误杀名字里带「漫画」的短剧站。
- 已安装列表保留隐藏类型（便于停用 / 删除），不要按类型过滤 `plugins`。

### 8.5 扫码输入搜索

- `QrSearch.kt` 复用 `LocalServer` 与一次性 token，端口 `9990..9999`，仅对话框打开期间监听，关闭即 `stop()`。
- 电视端搜索栏的二维码按钮只在 `LocalTvMode` 下出现；手机端保持原输入方式。

### 8.6 构建环境

- 本机默认 Java 25 与 Gradle 8.11.1 不兼容；构建请设置 `JAVA_HOME` 到 JDK 21。
- `android/local.properties` 的 `sdk.dir` 指向本机 Android SDK，属于本地文件，不要提交。
- `:app:testDebugUnitTest` 为 TV 交互契约测试，当前全部通过。
- 若本机 `local.id.seewo.com` 解析到内网地址，`:core:test` 的 TVBox 网络用例会被 NetGuard 拦截并失败；这是本机 DNS / 测试夹具环境问题，不是代码回归。

### 8.6.1 Python 运行时：默认必须带（硬性约束）

**从本条起，所有构建 / 测试包 / 发布包默认都带 Python 解释器，除非任务里明确声明「不带 Python」。**

- 开关位置：`android/app/build.gradle.kts` 的 `withPython = providers.gradleProperty("idj.python").orNull == "true"`。
- 默认构建命令（**日常只用这一条**）：

  ```powershell
  cd F:\data\iduanjutv\iDuanJuTV\android
  .\gradlew.bat :app:assembleDebug -Pidj.python=true -Pidj.abis=arm64-v8a,armeabi-v7a
  ```

- 不带 Python 的对照命令（仅调试用）：`.\gradlew.bat :app:assembleDebug -q`。
- Python 版本 3.11（Chaquopy），pip 依赖：`requests`、`lxml`、`pycryptodome`、`pyquery`、`cssselect<1.6`、`beautifulsoup4`、`soupsieve<2.8`、`cachetools`、`fake_useragent<2`、`m3u8`、`websocket-client`、`js2py`、`html5lib==1.1`、`lxml_html_clean`、`chardet`、`json5`、`simplejson`、`demjson3`、`PyExecJS`、`rsa`、`pyDes`、`base58`、`parsel`、`httpx`、`Pillow`、`qrcode`（py 依赖全部加上，2026-12-22）。
- ABI：默认只打 `arm64-v8a,armeabi-v7a`（每个 ABI 约 +17 MB）；要覆盖模拟器再加 `-Pidj.abis=arm64-v8a,armeabi-v7a,x86_64`。
- 源码集切换：`sourceSets["main"].java.srcDir(if (withPython) "src/python/java" else "src/nopython/java")`；`src/nopython` 下的 `QuickJsTvEngine.kt` / `JarRuntime.kt` 桩在带 Python 时不参与编译。
- 出包后必须核验 APK 内含 `lib/arm64-v8a/libpython3.11.so` 与 `assets/chaquopy/` 条目，否则视为「没带 Python」作废重出：

  ```powershell
  Add-Type -AssemblyName System.IO.Compression.FileSystem
  $z=[System.IO.Compression.ZipFile]::OpenRead("app\build\outputs\apk\debug\app-debug.apk")
  $z.Entries | Where-Object { $_.FullName -match 'libpython|chaquopy' } | Select-Object -First 10 FullName
  $z.Dispose()
  ```

### 8.7 详情页选集初始焦点（遥控）

- 进详情页（`ui/detail/DetailScreen.kt`）时，遥控焦点直接落在选集网格：有观看历史就落在 `resume.episodeIndex`，否则落在第一集。手机 / 平板不请求焦点，行为不变。
- 实现只在 `LocalTvMode` 下生效：`episodeFocus = remember(seriesId) { FocusRequester() }` + `LaunchedEffect(isTvDetail, d, eps.size, picker.group, focusEpisodeIndex)`，等两帧布局后 `bringIntoView()` 再 `requestFocus()`，只请求一次（`episodeFocusClaimed`）。
- `EpisodeRows`（`ui/components/EpisodeGrid.kt`）新增可选参数 `focusRequester / focusIndex / bringIntoView`，`focusRequester` 必须排在 `pressClick`（内部是 `focusable`）之前，且只挂到目标格，不能给整个网格加焦点容器。
- 直播列表（`ChannelSection`）同样处理；历史频道不在当前分组时，焦点退回该分组第一项。

### 8.8 扫码导入：推送即执行

- TVBox 配置页与插件页的所有扫码入口（`QrImportDialog`）都是「手机点推送 → 电视自动关闭扫码窗口 → 自动执行导入」，不再要求用户回到遥控器按确认。
- 插件页的三种来源：网址 / 订阅 → 直接 `store.interpret(value)`；采集站 → `cms.add(host, value, false)`（名称取 URL host）。
- 只在推送内容为空时留在对话框里提示「内容为空」；`onDismiss`（用户主动关闭）仍回到原输入对话框。

### 8.9 TVBox 配置页的粘贴入口

- TVBox 配置页的「粘贴内容」按钮与粘贴对话框只在非 TV 环境渲染（`if (!isTv)` / `if (pasting && !isTv)`）；电视遥控无法调出系统输入法，保留入口只会造成死路。
- `TVBoxStore.importPasted` 等底层能力保留，手机 / 平板入口不变。

### 8.9.1 TV 版清除「刷新」入口（P3）

TV 版不需要「页面刷新」按钮：遥控端没有下拉手势，重新进入 / 切换分类 / 重新导入同一地址就等价于刷新。

已删除的入口：

| 位置 | 原内容 | 处理 |
|---|---|---|
| `ui/music/MusicTvScreen.kt` 顶部栏 | `Icons.Filled.Refresh`「刷新榜单」 | 删除按钮、`refreshFocus` 请求器一并去掉；顶部栏焦点链改为 `返回 ↔ 设置` |
| `ui/music/MusicTvScreen.kt` 设置页 | 订阅更新两行的 `Icons.Filled.Refresh` | 图标换成 `Icons.Filled.SystemUpdate`，功能保留 |
| `tvbox/TVBoxHubScreen.kt` 推荐区 | `MoreLink("刷新", Icons.Rounded.Refresh)` | 删除，保留加载中 spinner |
| `tvbox/TVBoxConfigScreen.kt` 配置菜单 | `TvRow("刷新", …)` → `store.refresh(id)` | 删除菜单行；`TVBoxStore.refresh()` 底层函数保留（重新导入同一地址即覆盖） |
| `ui/profile/SettingsKit.kt` | `ProfileIcons.reset = Icons.Outlined.Refresh` | 常量删除，插件页「重载插件运行时」改用 `ProfileIcons.update` |
| `ui/profile/PluginLoginDialog.kt` | 「刷新二维码」/「刷新」按钮 | 文案改「重新获取二维码」/「重新获取」，功能保留（二维码过期必须能重取） |

**保留的非刷新图标**（语义不同，不要误删）：

- `ui/search/SearchScreen.kt`「换一批」热搜词（`Icons.Rounded.Sync`）。
- `ui/player/PlayerNextDrama.kt`「换一部」（原 `Icons.Filled.Refresh`，已改成 `Icons.Filled.Autorenew`，语义是换推荐剧集）。
- `ui/profile/WebDAVSyncScreen.kt`「自动多端同步」/「立即双向同步」（`Icons.Outlined.Sync`）。
- `ui/profile/PluginsScreen.kt`「检查更新」（`ProfileIcons.sync`）。
- `MainActivity.kt` 启动超时的「重新加载」按钮（启动失败兜底）。

**焦点链影响**：删除顶部栏刷新后，音乐页顶部栏只剩「返回 ↔ 设置」；页签「上」、搜索框「上」、清除键「上」、扫码键「上」统一落到 `settingsFocus`（原先 Discover 页签落到刷新键）。其余焦点规则未变。

### 8.10 电视启动与 TVBox 性能

- `IdjApp.tvbox` 是可判空访问器：`tvboxOrNull` 只读已创建实例，`tvbox` 才创建。**任何只读场景（封面策略、页签判断）都不许调用 `tvbox`**，否则会把 LocalServer、缓存索引、脚本运行时拉进首帧。
- `TVBoxPictureGuard` 的 LAN 判断改用 `tvboxOrNull`；之前每张海报的 DNS/拦截器都会触发 TVBox 引擎创建。
- `RootScreen` 的 TV 分支用 `TVBoxStore.peekHasConfigs(ctx)`（只读 `tvbox_store_v2.json` / `v1`）决定是否显示 TVBox 页签；有配置时延迟 2s 再在 IO 线程创建引擎，从插件/配置页导入后回到根路由会用同一函数刷新页签。
- `TVBoxStore.boot()` 里的 `engine.preload()` 与 `trimCaches()` 延迟 2.5s，避开首页封面解码与首屏请求。
- `PluginStore.mediaPolicy()` 只解析 `bundle.idjplugin` 的 manifest（`manifestOf()` + 并发缓存），不再为了图片域名白名单创建 QuickJS 实例；安装/删除/重载时清缓存。
- 启动自动更新按档位延迟（见 8.3 / 8.15），避免和首屏抢带宽 / CPU。

### 8.11 片源插件账号（扫码登录 / 云端同步）

电视端账号模型与手机版一致：任何已安装且声明 `permissions.login: true` 的 idj1 插件都可登录。

- core 能力：
  - `PluginManifest` 支持 `loginUrl`、`cookieShare`，并做域名白名单校验；`cookieShare` 必须同时声明 `login`。
  - `PluginHost` 把会话 Cookie 持久化到 `files/plugins/<id>/cookies.json`（仅登录插件持久化），提供 `cookie.get` / `cookie.set` 宿主方法，`host.has` 暴露 `cookie` / `cookieShare` / `http.cookies`。
  - `PluginVideo.callRaw(fn, arg, timeout)` 是账号/扫码协议的通用入口。
- 账号协议（插件实现，宿主只透传）：
  - `authQrStart` → `{token, qrImage(base64), qrUrl, expiresIn, extra}`；
  - `authQrPoll({token, extra})` → `status = waiting|scanned|confirmed|expired`；
  - `accountProfile` / `accountHistory` / `accountFavorites` / `accountReportProgress` / `accountSetFavorite` / `accountLogout`。
- `PluginAccountManager`（`app/plugin/PluginAccountManager.kt`）：
  - 资料与 `lastSyncNote` 只允许主线程写；网络调用固定走 IO。
  - 拉取节流 120s、上报节流 30s；云端历史 / 收藏合并进 `LibraryStore`，同一 `seriesId` 取 `updatedAt` 更新者。
  - 登录态只存于该插件独立容器（`cookies.json` + `storage.json`），卸载插件时一并清理。
- UI：
  - 「我的」页新增「片源账号（扫码登录）」组，每个插件一整行 `LinkRow`（未登录=登录，已登录=退出），不新增焦点容器。
  - 账号组与订阅入口用同一套 TV 过滤（`loginPlugins()` + `subscriptionEntryVisible`），小说 / 音乐 / 漫画插件不出现在电视账号列表。
  - `PluginLoginDialog` 电视端只显示二维码 + 刷新 / 关闭，`focusProperties` 只在对话框内部串联；网页登录仅在非 TV 渲染。
  - 播放器 `PlayerSession.recordProgress()` 对 `plugin:` 剧集调用 `reportProgressAsync`；收藏走 `LibraryStore.toggleFavorite → syncFavoriteAsync`。
- 性能：`PluginStore.hasCapability()` 只读 `bundle.idjplugin` + 入口源码正则，**不创建 QuickJS**；`pluginAccounts` 为 `IdjApp` 懒加载属性。

### 8.12 数据备份与迁移

备份格式与手机版互通：`"IDJB" + 0x01` + RFC1951 raw deflate(JSON)，magic `idjbackup-v1`，扩展名 `.idjbackup`。

- `data/AppBackup.kt`（TV 裁剪版）导出 / 合并：
  - `portable`：观看历史、收藏、搜索历史、采集站、插件订阅、插件包（bundle 文本 + storage + cookies）、插件账号资料；
  - `pluginFiles`：`files/plugins/<id>/` 下 bundle / storage / cookies 原样打包；
  - `tvboxFiles`：`tvbox_store_v2.json` + `tvbox/repos/*` + `tvbox/local/*`；
  - `androidPrefsBase64`：仅 `idj` / `library` 的白名单标量，`*.updatedAt` 取最大值，插件索引 / 订阅 / 采集站等结构化键由各自模块合并。
- 收藏导出必须写真实 `updatedAtMs`（`favorites` 的 `Triple(title, cover, at)` 第三项），写成 `0` 会让恢复时被本机旧记录压制。
- 恢复一律合并，不整包覆盖：插件按目录重建索引并保留本机 `enabled`；TVBox repo 按 id 合并；历史 / 收藏按时间取新；恢复结束调用 `library.reloadFromPrefs()`、`plugins.reloadFromDisk()`、`tvboxOrNull.reloadForBackup()`，无需重启。
- `我的 → 数据备份与迁移` 的用户入口只保留 `WebDAV 多端同步`；不显示局域网扫码、SAF 导出或文件恢复，底层 `AppBackup` 格式仍作为 WebDAV 同步载荷使用。
- WebDAV 页面进入后遥控首焦点落在「扫码填写服务器配置」行（`serverFocus`）；返回键使用独立 `backFocus`，禁止同一个 `FocusRequester` 同时绑定返回键和配置行。手机 / 平板仍渲染四个 `GlassTextField`（地址 / 账号 / 密码 / 目录）。
- WebDAV 页面局部遥控判定为 `LocalTvMode || navigation == NAVIGATION_DPAD || isTelevision(context)`，只通过本页 `CompositionLocalProvider` 生效；用于兼容没有正确上报 `uiMode/LEANBACK` 的盒子，不改变其他页面的遥控模式和焦点。
- TV 无软键盘，四个输入框不参与焦点链：地址 / 账号 / 密码 / 目录合并为一次扫码导入（`QrImportServer(title = "WebDAV 配置", hint = ..., textPlaceholder = "服务器地址|账号|密码|远程目录")`），与 TVBox 配置、idj1 插件订阅导入共用 `QrImportServer` / `QrImportDialog`。
- 扫码推送内容按 `|` 分割为 `服务器地址|账号|密码|远程目录`（第 4 段可空）；三段以上且前三段非空才写入，随后 `saveConfig()` 并立即关闭扫码窗口，电视端不再要求二次确认；格式不符保留窗口并在电视端提示，手机可直接重推。
- 删除「常用服务快捷填充」整组（坚果云 / Alist / OpenList / NAS）；WebDAV 页面只有一个服务器配置入口，所有服务统一扫码填写完整 `服务器地址|账号|密码|远程目录`。
- 遥控焦点链：返回 → 扫码填写服务器配置 → 自动多端同步 → 立即同步 → 测试 / 仅上传 / 仅拉取 → 清除配置（仅已配置时组合）。扫码弹窗关闭或推送成功后，`LaunchedEffect(remoteWebDav, qr)` 将焦点恢复到服务器配置行。
- 预填通过二维码 URL 的 `prefill` 参数传给手机页（`QrImportServer.start(prefill)` → `/qr?token=…&prefill=…`），页面同时回填地址框与 textarea 并做 HTML 转义。
- TV 次要动作（测试并保存 / 仅上传 / 仅拉取）合成一条横向焦点带：整条一个焦点目标（`testFocus`），左右键在组内切换、确认键执行、上下键回「立即同步」或去「清除配置」；这是为了避免焦点掉进 `GlassButton` 内部节点。
- 焦点节点约束（踩过的坑）：`tvFocusHighlight()` 只观察并绘制高亮，禁止创建 `focusTarget()` / `focusable()`；真正的焦点节点只能由交互控件创建一次，否则会出现不可见的双焦点节点。
- 方向规则必须写在焦点节点之前：`focusProperties { up/down/left/right }` 向下层搜索焦点节点，写在 `clickable` / `focusable` / `toggleable` / `tvRemoteClick` 之后就落空。`rowClick` / `tvRemoteClick` / `GlassButton` / `PlainIconButton` / `GlassSlider` 都改成通过参数接收 `focusUp/focusDown/focusLeft/focusRight`，由组件内部排在焦点节点之前组合；新增控件若需要方向规则，一律走这条路，不要在调用方控件外拼 `focusProperties`。
- `GlassButton` 的焦点参数放在 `shape` 之后、`onClick` 之前且全部具名传；`tone` / `size` / `onClick` 仍保持位置参数兼容，新增参数时不得插到位置参数之前。
- TV 焦点带（如 WebDAV 的测试 / 仅上传 / 仅拉取）：整条 `Row` 是唯一焦点目标（`focusRequester` + `focusProperties` + `clip` + `tvFocusHighlight` + `focusable()`），左右键切换内部索引，确认键执行；子按钮 `focusableInTv = false`，只负责外观与触摸点击。
- `QrImportServer` 的 `title` / `hint` / `textPlaceholder` / `rows` 均有默认值，TVBox 与插件订阅调用点不需要改签名。
- 焦点链只在本页已组合控件之间连接；`清除 WebDAV 配置` 仅在 `sync.isConfigured` 为真时组合，其他按钮不强制向未组合的清除项跳转。
- 新增契约测试：`TvPluginAccountContractTest`、`TvBackupContractTest`（含 TV 扫码填写 WebDAV 配置的断言）；`TvPluginAccountContractTest` 同时钉住「账号行整行可聚焦、登录对话框不跨组抢焦点」。

### 8.14 TV 全局遥控焦点约束

- `tvFocusHighlight()` **只观察并绘制**焦点，不得调用 `focusTarget()` / `focusable()`；创建额外焦点节点会让导航项产生双焦点，表现为「我的」/ TVBox 到不了、焦点不可见或方向键停住。真正的焦点节点只能由 `tvRemoteClick`、`clickable`、`toggleable`、`selectable` 或调用点显式 `focusable()` 创建一次。
- Modifier 顺序固定为：`focusRequester` → `focusProperties` → `tvFocusHighlight` → `focusable/clickable/toggleable`。`GlassTextField` 必须是 `fieldModifier.then(tvFocusHighlight().focusable())`，不得把 `fieldModifier` 放到 `focusable()` 后面。
- TV 左侧主导航 `GlassNavigationRail` 为每个项目创建一个 `FocusRequester`，显式 `up/down` 串起 `首页 → 搜索 → 音乐 → TVBox（有配置时）→ 我的`，确认键统一走 `tvRemoteClick`，不依赖盒子厂商的空间焦点算法。
- 「我的」进入后首焦点仍落在首屏「插件」；扩展与插件组内显式连接 `插件 → TVBox 配置 → 片源管理`。TVBox 配置页进入后首焦点落在「扫码导入」，链为 `返回 ↕ 扫码导入 ↔ 本地文件`；扫码窗口关闭或手机推送自动关闭后，焦点恢复到「扫码导入」。
- TV 可见交互不得直接使用裸 `.clickable`；卡片/行/演员/频道使用 `pressClick`、`rowClick`、`tvRemoteClick` 或已有 TV 组件。纯触摸遮罩用 `pointerInput`，不要创建遥控焦点节点。
- 焦点契约测试：`TvFocusContractTest` 钉住「高亮不创建焦点节点、输入框顺序、主导航显式链」；`TvDetailFocusQrContractTest` 钉住 TVBox 扫码首焦点及关闭后恢复。

#### 8.14.1 焦点环：三层绘制（P0 第 1 批）

- `tvFocusHighlight()` 的环由 `drawTvFocusRing()` 统一绘制三层：外圈暖橙光晕（外扩 2dp）+ 中圈金橙实线（`ringWidth`，默认 2dp）+ 内圈深炭半透明分隔线（`ringWidth × 0.8`）。
- 三层色统一走 `Theme.kt` 的 `focusOuter/focusMid/focusInner` token（深色 `FF7A1A/FFB03A/141414@82%`，浅色 `D95F0E/C77400/211A12@55%`），**去纯白**：白环在浅色海报、白底选中行上会消失；暖橙 / 金橙 / 深炭靠明暗差在深底、浅海报、橙色主按钮上都可辨。播放器压视频的白边（`onMedia` 分支）不在此列，保留。
- 只绘制，不创建焦点节点；R2「全工程只此一处焦点环实现」不变，`TvFocusContractTest.r5_threeLayerRing` 钉住三层结构。

#### 8.14.2 确认键：按下 / 释放配对记账（P0 第 1 批）

- `TvKeyPressGuard`（`TvSupport.kt`）按 `(deviceId, keyCode)` 记录「本节点处理过的那次按下」；KeyUp 配对成功才返回 `true`（吞掉），否则把事件完整交还焦点系统。
- `tvRemoteClick`：KeyDown（`repeatCount == 0`）记账并执行 `onClick`；`repeatCount > 0`（系统长按重复）直接吞掉，不再重复激活；KeyUp 走 `onUp`。
- `tvLongPressOkFavorite`（直播频道 / TVBox 频道行）：短按 OK 播放、长按 OK 收藏的行为不变，KeyUp 同样走配对记账。
- 旧的 280ms 时间窗去重已移除——低端盒子掉帧时时间窗会失效导致重复触发。方向键不进入记账，`KEYCODE_DPAD_*` 永不被拦截。
- 契约测试：`TvFocusContractTest.r6_confirmKeyPressReleasePairing`、`TvLowMemoryPerformanceContractTest.confirmKeyIsDebouncedButDirectionKeysAreNotIntercepted`、`TvPluginRemoteContractTest.tvRemoteActivationUsesTheFocusedTarget`。

#### 8.14.3 炭灰橙光主题与白边口径

- 主题为**炭灰橙光**（取代暖阳国风）：深色炭灰近黑底 `bg #141414` / `surface #1F1F1F` / `elevated #2E2E2E`，暖白字 `text #F7F3EA`、次字 `#CFC8BA`，强调暖橙 `accent #FF7A1A`、金橙 `accentWarm #FFB03A`，`onAccent` 深炭 `#1F1405`（橙底白字对比不足，禁用）；浅色暖纸白 `bg #FAF6EF` + 深橙 `accent #B84A08` 同族变体。色值唯一出处 `ui/theme/Theme.kt`，组件不得再写旧蓝灰 / 冷近白 / 墨棕硬编码。
- **TV 深色优先**：`MainActivity` 以 `IdjTheme(dark = tv || isSystemInDarkTheme())` 恒炭灰底（不跟系统浅色），手机 / 平板跟随系统；TV 字号 `TV_FONT_SCALE = 1.12f`（只动 sp）。
- 白边修复口径：焦点环去纯白（见 8.14.1）；弹层填充走 `elevated/sheet` + 金橙 `cardBorder` 描边；分段滑块走 `thumb` token（深炭暖灰 `#3A342C` / 暖纸白 `#FFFDF8`）；音乐边框走 `cardBorder`、封面 / 黑胶描边走金橙。**播放器压视频白边保留**（`GlassSegments/OptionChip` 的 `onMedia` 分支、`Tone.Overlay`、海报排名 / 角标白字），二维码位图白底保留（扫码需要）。
- 启动图（`tv_start.xml`、各 `themes.xml`）、载入页、扫码页 HTML（`QrImport/QrInputServer/QrSearch`）底色统一炭灰 `#141414`、按钮暖橙 `#FF7A1A`；黑金图标背景 `#111111` 保留，品牌色登记在 `res/values/colors.xml`。
- 契约测试：`TvCharcoalOrangeThemeContractTest`（炭灰橙光 token、焦点环去纯白、白边修复、黑金图标）；`TvFocusContractTest.r5_threeLayerRing`、`TvStartupContractTest` 已同步。

### 8.13 TV 播放控制菜单

- TV 模式使用 `ui/player/PlayerTv.kt` 的 WebHTV 式底部控制区；手机 / 平板继续使用 `PlayerChrome.kt` 原布局。
- 菜单是单一横向遥控焦点域，操作条位于进度条上方并可水平滚动；`MENU` 或控制栏隐藏时按 OK 会显示菜单并将焦点请求到第一个可用操作项。
- 点播操作顺序以 WebHTV 为基准：播放/暂停、下一集、上一集、选集、线路、倍速、画面、音轨字幕、播放器、重置、定时、弹幕、跳过片头；按当前内容能力动态隐藏不适用项。「下一集 / 上一集 / 重置」是立即动作，不绑定面板高亮。
- 直播操作顺序以 WebHTV 为基准：播放/暂停、线路、画面、音轨字幕、节目单、直播源、换源；「换源」是立即动作，不绑定线路面板高亮，避免与「线路」同时高亮。
- 项目没有独立运行时能力的 WebHTV 项（如解码器切换、反转、跨类、循环）不得绑定到画面缩放等无关动作；未实现前不显示。
- TV 不组合手机式右侧竖排菜单，避免产生第二个播放焦点域；锁屏仍保留专用解锁焦点。
- TV 点播不渲染 `CenterTransport`：中央手机式「后退 10 秒 / 播放 / 前进 10 秒」圆钮组只在直播（`if (session.live)`）组合；点播快进快退走遥控左右键与底部菜单，避免电视上出现手机式悬浮按钮。
- 直播保留 `CenterTransport` 的上一台 / 暂停 / 下一台，因为这是直播真实能力。
- 播放解析中的 `解析播放列表…` 提示属于播放状态反馈，不属于手机式控件，TV 保留。

### 8.15 P2-C 启动与首屏调度

目标：只压缩电视端「启动 → 可操作」与首屏抢资源，不改焦点链、不改页面顺序、不扩展功能。

- 首帧门禁仍是 `IdjApp.startTvInitialization()`：设置 / 过滤 / 库 / 站点 / 插件索引四项并行完成后才放行首页；这些是首屏依赖，不能再删或延后。
- `RootScreen` 首屏后的任务全部独立并行，互不等待：
  - 账号初始化（本地 prefs / WebView 依赖）在 IO 线程；
  - App 更新检查在 IO 线程，TV 上额外延迟 6 秒，避免和首页第一屏海报 / 列表抢带宽；
  - 播放器预热仅在非 LOW 档执行；
  - QuickJS 预热只在「首页第一屏确实是插件」时执行（没有任何非 TVBox 采集站且存在 video/shortdrama 插件），并再延迟 3 秒；CMS 站点排在首页时不做，LOW 档始终不做。
- CMS 首页不再单独请求一次分类：`FeedGrid` 打开时本就会拉第 1 页并在 `cat.isEmpty() && page == 1` 分支解析缓存分类。此前两处并发请求会让首个列表慢一个完整 RTT。
- 插件启动自动更新按设备档位延迟：LOW 45 秒 / MEDIUM 30 秒 / HIGH 20 秒，仍是 daemon + `MIN_PRIORITY` 后台线程；TVBox 站点预热与缓存清理继续延迟 2.5 秒。
- 详情页电视端仍不做红果二次 enrich；中高端设备的选集预热由 `EpisodeCache` 的 inflight 去重，与用户立即点击播放共享同一次解析。
- 契约测试已同步：`TvDetailFocusQrContractTest` / `TvPluginMaintenanceContractTest` 断言改为「按档位延迟」而不是固定 20 秒。

#### 8.15.1 第二批（1.6.56 发布批）
- `MainActivity` 载入页→首页 Crossfade：TV 120ms，手机/平板维持 300ms。
- 启动看门狗 `Thread.sleep` 3s → 8s：慢盒子初始化仍在进行时不再被误判超时后重复初始化，超时文案改为「加载较慢，仍在继续；也可按返回重试」。
- `AdaptivePosterImage` 的 `ImageRequest` 改为 `remember(data, posterWidthPx, tier)`，列表滚动重组不再重建请求对象（低端盒子 GC / 掉帧主因之一）。
- 详情页选集预热延迟 TV 1.2s → 2.2s，先让首屏与海报解码占满带宽。
- 以上四项全部由 TV 门控，未触碰焦点链；`TvStartupContractTest` 已同步断言（文案 + `Thread.sleep(8_000)`）。

#### 8.15.2 发布通道
- 发布统一走 tag：`v<major>.<minor>.<patch>-android` 推送到 GitHub 触发 `.github/workflows/release-tv-android.yml`。
- 工作流已改为按 tag 动态推导 `VERSION_NAME` / `VERSION_CODE` / `VERSION_LABEL` / `APK_ASSET`，并与 `android/app/build.gradle.kts` 的 `versionName` 交叉校验；发布说明从 `docs/releases/<tag>.md` 读取，缺失即失败。
- 版本号只在 `android/app/build.gradle.kts` 的 `versionCode` / `versionName` 一处维护；升版必须同时新增 `docs/releases/<tag>.md`，否则流水线拒绝发布。

### 8.16 网盘扫码登录、启动窗口与图标

#### 8.16.1 网盘扫码（夸克 / 百度 / 115 / 123 / 阿里 / 天翼 / 移动）
- 新增 `tvbox/NetdiskAuth.kt`：网盘域名识别、`hasSession(url)`（按 BDUSS/STOKEN/PANWEB/UID/KID 等登录 Cookie 名判断）、`store(url, cookies)` + `CookieManager.flush()` 落盘。Cookie 是进程级共享，扫码一次后续启动仍有效。
- `WebSniffer.sniff()` 在创建隐藏 WebView 之前先判定：命中网盘域名且没有登录态时，走 `SiteVerifyHost` 的**可见**扫码窗口；扫码确认后自动完成（`autoOnNetdiskLogin`，轮询到登录 Cookie 即关闭），把 Cookie 回填并 flush，再用隐藏 WebView 嗅探。用户取消则按匿名继续，不阻断公开分享页。
- `WebSniffer` 与 `SiteVerifyHost` 的 WebView 创建全部改为 `runCatching` 兜底：盒子没有可用 WebView 时抛可读错误/显示提示，不再让进程退出。
- `TVBoxHubModel.action()` 对站点返回的 `http(s)` 登录页（纯文本或 JSON 的 url/loginUrl/qr/qrUrl/config）弹同一个可见窗口，并改为 `catch (Throwable)`，任何站点异常都只显示消息。
- `SiteVerifyHost` 在电视上把初始焦点落在「完成」，只在对话框内部，关闭后回到原页面节点，不改全局焦点链。

#### 8.16.2 启动黑屏
- 电视系统启动窗口改由主题资源决定：`values-television/themes.xml` 的 `windowBackground=@drawable/tv_start`，`values-television-v31/themes.xml` 再补 `windowSplashScreenBackground` / `windowSplashScreenAnimatedIcon`。进程冷启动的首帧之前显示品牌图，底色为炭灰橙光主题同值 `#141414`（旧蓝灰 `#111317` 已清）。
- `MainActivity` 的 `window.setBackgroundDrawableResource(tv_start)` 保留，覆盖「只声明 leanback、uiMode 不是 television」的盒子。
- 载入页补上原版应用图标，与系统启动窗口同图，避免「品牌图 → 纯文字」跳变。
- **启动页图标必须是位图 `@drawable/launch_logo`**：`@mipmap/ic_launcher` 在 API 26+ 解析为 `<adaptive-icon>` XML，Compose 的 `painterResource` 只支持位图与 `<vector>`，加载它会立刻抛异常（表现为启动后几秒进程退出）；`layer-list` 同理不用 adaptive-icon。

#### 8.16.3 图标
- 品牌图标保持原版，不再使用外部 D-monogram 源图。
- 启动窗口 / 载入页使用 `drawable-{xhdpi,xxhdpi}/launch_logo.png`，内容由原版 `mipmap-{xhdpi,xxxhdpi}/ic_launcher.png` 复制生成；自适应图标 XML 不能被 Compose / `layer-list` 直接绘制。
- 契约测试：`TvNetdiskLoginContractTest`（网盘域名、扫码闸门、WebView 兜底、启动窗口品牌图）。

#### 8.16.4 WebView 生命周期（对齐 WebHomeTV `CustomWebView` / `WebDialog`）
- 参考实现要点：`WebViewUtil.support()` 先查 `FEATURE_WEBVIEW` 才创建；`CustomWebView` 只用一个实例，`stop(false) → 稍后 destroy`；`onRenderProcessGone` 返回 true 只让本次解析失败；`WebDialog` 是独立 `AlertDialog` + 同一 View。
- 本项目的落地：`SiteVerifyHost.webViewAvailable(ctx)` 先判断再创建；`show()/requestUserVerificationBlocking()` 用 `AtomicBoolean` 串行，同一时间只有一个网页窗口；组合期 `onDispose` 不直接 destroy，改为主线程下一帧回收；`createPage()` 设置 `LAYER_TYPE_HARDWARE` 与 `RENDERER_PRIORITY_IMPORTANT`；`onRenderProcessGone` 摘掉 client/视图后再完成回调；`WebSniffer` 同样先判断 WebView 可用性，渲染进程回收时先摘视图。
- 原则：网盘「配置」入口本质是**网页登录页**（抢 Cookie），不是扫码协议；手机 / iPad 版把配置页当网页登录，TV 版沿用同一窗口语义，不要为它单独实现网盘 API。

### 8.17 详情首焦点与 TVBox 海报预取（1.6.57 本地测试批）

- 详情页分组初始化与 `EpisodeSection` 的首焦点目标绑定同一条规则：`focusEpisodeIndex` 仍是「有历史用历史集，否则第一集」，历史集所在分组优先；首焦点集被倒序或非首组排除时，进入页一次性切到目标集所在分组，用户手动选组后不再干预。
- `EpisodeSection` 新增 `focusGroupSynced` 只同步一次；`EpisodeRows.focusIndex` 继续只接收当前 `shown` 列表内的全局集索引，禁止改成 shown 内下标，否则历史高亮与首焦点会错位。
- TVBox 海报墙 `PosterCell` 挂 `tvPrefetchDetail(item.sid, delayMs = 600L)`：焦点停留 600ms 才预取详情，比红果源慢一档；LOW / ≤2GB 设备由 `detailPrefetchConcurrency == 0` 继续关闭，避免 TVBox 站点唯一线程被遥控滑动打爆。
- 该 Modifier 是观察型焦点钩子，不创建焦点节点；预取成功后进详情命中 `Catalog` 缓存。契约测试锚点（`TvDetailFocusQrContractTest` / `TvLayoutContractTest` / `TvP0PerformanceContractTest`）不得改动。

### 8.18 音乐模块（P0 数据层 + P1 TV 界面）

参考仓库：`my-name-is-alan/iDuanJu`（手机版，对比基线 `e2097ad` v1.0.18）。本项目只移植**数据层 / 播放层 / 音效**与一套**纯 TV 界面**，不搬手机 UI。

#### 8.18.1 目录与职责（`android/app/src/main/java/app/iduanju/music/`）

| 文件 | 职责 |
|---|---|
| `MusicModels.kt` | `MusicTrack` / `MusicChart` / `MusicPlaylist` / `MusicStore`（收藏、最近、歌单、NAS、音源偏好、同步元数据） |
| `MusicProviders.kt` | `MusicProviderHub`：日推、私人 FM、推荐歌单、榜单、多源搜索、音源解析、歌词 |
| `MusicProviderNetease/QQ/Kugou/Qishui/NasLyrics.kt` | 各上游直连客户端（全部 `Proxy.NO_PROXY`，无中转服务器） |
| `PluginMusic.kt` / `MusicFreeSource.kt` / `MusicLXSource.kt` | `type: "music"` 的 idj1 插件桥、MusicFree 与 LX 脚本源 |
| `MusicPlayerController.kt` | 唯一 ExoPlayer 音频实例、队列、预解析下一首、淡入淡出、睡眠定时 |
| `MusicPlaybackService.kt` | `MediaSessionService` 前台服务（`AndroidManifest.xml` 已注册 `mediaPlayback`） |
| `AppAudioArbiter.kt` | 音频仲裁：音乐与视频互斥抢占，视频起播淡出音乐、视频退出淡入续播 |
| `MusicEffects.kt` / `YimengMusicTheme.kt` / `LocalQrCode.kt` | 均衡器等音效、主题、本地二维码 |

界面层：`android/app/src/main/java/app/iduanju/ui/music/MusicTvScreen.kt`（**只有 TV 实现**）。

#### 8.18.2 惰性与启动约束

- `IdjApp` 中 `musicStore` / `lxMusicStore` / `musicFreeStore` / `musicPlayer` 全部 `by lazy`，`onCreate` 不新增任何音乐相关语句；未进入音乐页时不会创建 `ExoPlayer`，也不会触发任何网络请求。
- `musicStore` 首次创建时才 `AppAudioArbiter.init` 并挂 `videoHooks`；因此不点音乐页 = 音频仲裁零开销。
- 新增音乐代码不得放进启动路径（`startTvInitialization` / `RootScreen` 首帧前逻辑），只能由页面进入时按需构造。

#### 8.18.3 页签与路由

- TV 页签顺序固定为 **首页 → 搜索 → 音乐 → TVBox（导入配置后）→ 我的**。`RootScreen.kt` 的 `tabRoutes` 与 `navItems` 必须同序同长，否则 `onSelectTab(i)` 索引错位、焦点落到错误页面。
- `RootRoutes` 必须包含 `"music"`：它决定 dock 显隐与根页转场（`Motion.tabEnter/tabExit`）。
- 手机壳不挂音乐页签；`MusicTvScreen` 在 `!LocalTvMode.current` 时直接 `onBack()` 返回，不渲染半成品手机界面。
- 音乐页「返回」回首页（`goHome()`），不是退出 App。

#### 8.18.4 音乐页焦点链（硬约束）

进入页面后焦点落在第一个页签；链结构：

```
顶部栏：返回 ←→ 设置（音乐设置）←→ 刷新（仅「发现」）
                          ↓
页签行：[发现] ←→ [我的收藏] ←→ [最近播放] ←→ 搜索框 → 清除键 → 扫码按钮
                          ↓（发现页）
榜单行：[每日推荐] ←→ [私人 FM] ←→ 榜单卡片（逐榜一个焦点目标，LazyRow 横滚跟随，焦点即选中、确认进曲目）
                          ↓
                      曲目列表（上下移动）
                          ↓
                      迷你播放条（左右在按钮间移动）
```

- 迷你播放条：`上一首 · 播放/暂停 · 下一首 · 收藏`，四个独立请求器，左右显式连接。
- 所有节点使用共享的 `tvFocusHighlight()` + `tvRemoteClick()`；不得自造焦点环或确认键。
- 方向规则写在 `focusProperties` 且排在焦点节点（`tvRemoteClick` / `focusable`）之前。
- 每个 `FocusRequester` 只绑一个节点；页签与榜单行请求器提到页面级 `remember`，避免条件分支回收后重建导致目标漂移。
- 页签 / 榜单切换后由 `focusListOnce` 一次性把焦点落到内容首行；首次进入页面不抢焦点。
- 快捷入口请求器 `quickDailyFocus` / `quickFmFocus` 只在「发现」行组合；其余页签下键直接进列表首行，不引用未组合节点。

#### 8.18.5 数据来源现状（P1）

- 「发现」：`MusicProviderHub.fetchCharts(store.enabledOnlineSources, store.cookieMap())`，仅来自已安装且启用的 `type: "music"` 插件（以及 MusicFree 脚本源的 `topLists`）；未装音乐插件时显示空态提示，不内置任何平台。
- 「我的收藏」/「最近播放」：`musicStore.favorites` / `musicStore.recents`（本地持久化，已接入 WebDAV 同步元数据）。
- 封面统一走 `AdaptivePosterImage`（按设备档位采样、离开组合自动取消请求）；禁止直接用 `AsyncImage` 绕开采样策略。
- 音乐类插件不出现在通用插件管理中（`PluginStore.musicPlugins()` 单独枚举），与「小说 / 漫画 / 音乐订阅不在 TV 插件管理里显示」的既有规则一致。

#### 8.18.5b 搜索框位置：页签行行尾（三个页签常驻）

- **搜索框在页签行**，与「发现 / 我的收藏 / 最近播放」同一排、靠右端（对应真机截图红圈位置）：`Spacer(weight(1f))` 把搜索区推到行尾，切页签时位置不变。
- 页签行焦点顺序：`返回 ↔ 发现 ↔ 我的收藏 ↔ 最近播放 ↔ 搜索框 → 清除键 → 扫码`；末页签右键直达 `searchFocus`，不得跳过或停在原地。
- 榜单**另起一行**，只属于「发现」：逐榜卡片（封面+榜名+来源/首数）各一个焦点目标（`chartFocus` map），LazyRow 横向滚动跟随焦点、焦点即选中、确认进曲目，「上」回搜索框、「下」进曲目首行（空列表退迷你条）；卡内左右走默认空间焦点搜索，不写死邻卡请求器（邻卡未组合会卡死），只写首卡左回私人 FM 的边界出口。曲目为双列网格（行高 56dp、一屏约 14 首，榜单语境带名次前三高亮+音质/来源标），列内上下/行内左右走空间搜索，只给首行写上键出口。下键目标一律经 `listOrMiniFocus()/chartOrListFocus()/tabDownFocus()` 兜底到已组合节点，禁止指向未挂节点的请求器（旧 `firstRowFocus` 断链已删）。
- 榜单行行首新增两个快捷入口：`每日推荐`（`fetchDailyRecommendations`，结果进列表）与 `私人 FM`（`fetchPersonalFM`，直接起播并填队列）。
- 发现页内容优先级：**搜索结果 > 每日推荐 > 榜单**。选榜（`selectChart`）会清掉每日推荐占用，避免推荐结果挡住榜单。
- 页签「上」统一回顶部栏的设置键；设置键左右分别接「返回」/「刷新」（刷新只在发现页组合）。
- 搜索区三个独立焦点目标：`searchFocus`（搜索框，OK = 打开扫码输入）、`clearFocus`（有搜索词时才组合，OK = 清空）、`qrFocus`（扫码按钮）。
- 电视上没有软键盘输入路径：搜索词一律经 `QrSearchServer`（与全局搜索同一套协议）由手机推送；**推送后自动关闭窗口并直接出结果**，不需要在电视上再按确认。
- 搜索结果优先于榜单（`searchResults ?: 榜单曲目`）；清空搜索即回到榜单。换搜索词 / 换榜 / 换页签时列表 `scrollToItem(0)`。
- 榜单为空（未装音乐插件）时榜单行不组合 `focusable`，这一行只剩搜索与扫码，方向键不会停在空行上。

#### 8.18.5c 退出 App 必须停音乐

- 根因：`MusicPlaybackService` 是前台 `MediaSessionService`，`MainActivity.onStop` 只暂停视频；电视「按返回退出」后进程仍在后台，音乐继续出声。
- 修复：`MainActivity.onStop/onDestroy` 中 `if (isFinishing && !isChangingConfigurations) stopMusicForExit()`；配置变更（旋转 / 主题）不算退出。
- `MusicPlayerController.shutdown()`：停前台服务 → 停轮询 / 取消加载与淡入淡出 → 释放 `ExoPlayer` → 清空队列与当前曲目 → `AppAudioArbiter.release(MUSIC)`。
- 只读探测：`IdjApp.musicStackInitialized` 基于 `musicStoreDelegate.isInitialized() && musicPlayerDelegate.isInitialized()`；**没进过音乐页的机器不会为退出清理而创建音乐栈**。为此两个 lazy 委托改成私有字段 + `by` 委托属性，公开属性名与类型不变。

#### 8.18.6 音频仲裁

```
音乐播放 → AppAudioArbiter.claim(MUSIC) → videoHooks.pauseForMusicTakeover() → GlobalPlayer.pauseForOtherAudio()
视频起播 → claim(VIDEO) → musicHooks.fadeOutAndPause()（≤180ms）
视频退出 → fadeInAndResume() 续播音乐
```

- 唯一音频 ExoPlayer 由 `MusicPlayerController` 持有，界面不持有播放器实例。
- 耳机拔出（`ACTION_AUDIO_BECOMING_NOISY`）立即暂停，不做外放续播。

#### 8.18.7 契约测试

- `TvMusicScreenContractTest`（12 条）：共享焦点组件、方向规则顺序、请求器唯一性、首焦点落在首页签、返回回首页、音乐对象惰性、封面走 `AdaptivePosterImage`；另钉住「退出 App 收播放会话」「退出探测不构造音乐栈」「搜索行三页签共用」「榜单逐卡焦点+无断链目标+双列名次/音质标」。
- `TvLayoutContractTest.tvMusicTabIsInTabRoutesAndNavItemsInSameOrder`：钉住 `tabRoutes` 字符串顺序、`RootRoutes` 含 `music`、`composable("music")` 注册、手机分支不变。
- 当前基线：`testDebugUnitTest` **152 tests / 0 failed**。

#### 8.18.8 P2（已实现）

入口：音乐页顶部栏「设置」图标 → `MusicTvSettingsDialog`（独立对话框，焦点只在对话框内串联）。

| 区块 | 内容 | 实现要点 |
|---|---|---|
| 订阅更新 | 启动自动检查开关 + 立即检查更新 | `MusicSettings.autoUpdatePlugins`（默认开）；`MusicStore.autoUpdateMusicPluginsOnStart()` 走 IO，进入音乐页才触发一次 |
| 音乐订阅 | 扫码添加订阅、订阅列表（按 OK 移除） | 复用 `QrImportServer` + `QrImportDialog`；手机推送后自动关闭窗口并 `plugins.interpret(url)`，订阅内音乐插件逐个安装 |
| 音乐账号 | 已安装音乐插件列表，按 OK 扫码登录 | 复用 `PluginLoginDialog`（插件需声明 `authQrStart/authQrPoll`） |
| 音效 | 均衡器开关 + 预设 | `player.fxStore.pick(preset)` / `update(...)`；`MusicFXStore` 已接 ExoPlayer AudioProcessor |
| 睡眠定时 | 关闭 / 30 / 60 / 90 分钟 | `player.setSleepTimer(minutes)`，到点 30s 淡出停止 |
| 发现页 | 每日推荐 / 私人 FM | 行首两个胶囊入口：`fetchDailyRecommendations` 结果进列表；`fetchPersonalFM` 直接起播并填队列 |

- 自动更新只在**已安装**插件上升级版本（`PluginStore.autoUpdateMusicPlugins()`），只处理 `type == "music"` 的订阅条目，与视频订阅自动更新共用同一把 `autoUpdating` 锁。
- 设置页不新增任何 `onCreate` 语句，不改变启动路径。
- 未做：`MusicFree` / `LX` 脚本源的独立管理界面（运行时代码已移植，界面仍走通用订阅导入）。

#### 8.18.9 构建与出包

```powershell
cd F:\data\iduanjutv\iDuanJuTV\android
.\gradlew.bat ":app:compileDebugKotlin" "-Pidj.python=true" "-Pidj.abis=arm64-v8a,armeabi-v7a" -q
.\gradlew.bat ":app:testDebugUnitTest" "-Pidj.python=true" "-Pidj.abis=arm64-v8a,armeabi-v7a"
.\gradlew.bat ":app:assembleDebug" "-Pidj.python=true" "-Pidj.abis=arm64-v8a,armeabi-v7a"
Copy-Item app\build\outputs\apk\debug\app-debug.apk ..\test-builds\app-debug-<tag>.apk -Force
```

- Gradle 参数必须整体加引号（`-Pidj.python=true` 单独写会被 Gradle 当成任务名，报 `Task '.python=true' not found`）。
- 本机 Java 25 与 Gradle 8.11.1 不兼容，构建前设 `JAVA_HOME=C:\Tools\jdk-21.0.12.1+1`。
- P0 包：`test-builds\app-debug-p0-music-data.apk`（38.0 MB，仅数据层）。
- P1 包：`test-builds\app-debug-p1-music-tv.apk`（40.6 MB，含 TV 音乐页）。
- P1-r2 包：`test-builds\app-debug-p1-music-tv-r2.apk`（40.6 MB，含退出停播 + 榜单行搜索）。
- P1-r3 包：`test-builds\app-debug-p1-music-tv-r3.apk`（40.6 MB，搜索行改为三页签共用）。
- P2 包：`test-builds\app-debug-p2-music-tv.apk`（38.0 MB，搜索框进页签行 + 音乐设置 / 推荐 / 音效 / 睡眠定时）。
- P3 包：`test-builds\app-debug-p3-python-norefresh.apk`（68.6 MB，**带 Python 3.11**，全量清除刷新入口，SHA256 `87CD1D9472C0361C71848290783AFB81E5CBC2FDF6CC1851835DD63A42862F7F`）。
- 出测试包默认**不提交、不推送、不发布**；发布走 `v<major>.<minor>.<patch>-android` tag + `docs/releases/<tag>.md`。

### 8.19 扫码输入通道 `QrInputServer`（第 2 批）

`android/app/src/main/java/app/iduanju/tvbox/QrInputServer.kt`

| 项 | 约定 |
|---|---|
| 用途 | 「填一个输入框」的通用扫码通道：插件/订阅链接、服务器地址、账号、密码、长文本 |
| 与 `QrImportServer` 的区别 | `QrImportServer` 面向整份配置（JSON / M3U / 订阅列表，端口 9980-9989）；`QrInputServer` 只推一个值（端口 10020-10039） |
| 安全 | 每次弹层生成一次性 12 位 token，`GET /qr`、`POST /qr/push` 都必须带对；token 错一律 404 |
| 推送语义 | `POST /qr/push?token=…&v=…`；`v` / `text` / `url` 三个字段名都接受；`submit=1` 表示「推送并提交」 |
| 入队 | 去首尾空白后进 `Channel<Pair<String, Boolean>>`，空内容不入队 |
| 密码 | `isSecret = true` 时手机页是 `type=password`，**不回填**任何已存密码 |
| 生命周期 | 只在弹层打开期间 `start()`，`DisposableEffect.onDispose` 立即 `stop()`，不新增启动期开销 |

调用范式（推送即执行，电视端不再按确认）：

```kotlin
var qrInput by remember { mutableStateOf<QrInputServer?>(null) }
qrInput?.let { s ->
    QrInputDialog(s,
        onPush = { value, submitNow ->
            qrInput = null                       // 先关窗口
            if (submitNow) run { /* 直接落地 */ }
        },
        onDismiss = { qrInput = null },
    )
}
```

- 已接入：插件管理「从网址添加」（`PluginsScreen`）。
- 保留原通道：插件订阅/采集站、WebDAV 四项合并、TVBox 配置、搜索、音乐订阅继续用 `QrImportServer` / `QrSearchServer`，不重复实现。
- 契约测试：`TvQrInputContractTest`（9 条）。

### 8.20 TV 焦点落点工具（第 3 批 P1）

`android/app/src/main/java/app/iduanju/ui/components/TvFocusLanding.kt`

问题：旧写法是 `repeat(N) { delay(120); requestFocus() }` 盲重试。节点还没组合 / 还没测量时请求静默失败，页面就没有可见焦点环——这正是「载入后不知道焦点落在哪」的直接原因。

| API | 作用 | 约束 |
|---|---|---|
| `Modifier.tvFocusMount(key)` | 只登记「已挂载 / 已卸载」，**不建焦点节点、不加语义** | 必须紧贴 `focusRequester(...)` 之前 |
| `Modifier.tvFocusAnchor(key, requester)` | `tvFocusMount` + `testTag` + 语义 | 焦点节点仍由调用方原有 `focusable/clickable` 提供 |
| `TvFocusLanding.await(key, requester)` | 等 key 挂载（16ms 轮询，默认上限 1.2s）后请求一次 | 失败返回 false，不抛异常、不重试 |
| `TvFocusLanding.land(candidates)` | 先试 `remembered`，再按列表顺序试 | 全部失败返回 false，调用方保持现状 |
| `rememberTvFocusLanding(scopeKey)` | 页面级落点记忆 | Activity 生命周期内有效 |
| `LinkRow/SwitchRow/GlassButton` 的 `anchorKey` | 给自带焦点节点的组件挂 `tvFocusMount` | 只登记挂载，不改焦点链 |

落点顺序（试点页）：

| 页面 | 候选顺序 |
|---|---|
| WebDAV 多端同步 | `webdav:server`（扫码填写服务器配置）→ `webdav:auto`（自动多端同步）→ `webdav:syncNow` |
| 插件管理 | 首个已安装插件行 → 首个推荐插件行 → `plugins:url`（从网址添加） |
| TVBox 配置 | `tvbox:qr`（扫码导入）→ `tvbox:file`（本地文件） |

硬约束：

1. 只加「进入时落点」，**不改**任何 `focusProperties` 的 `up/down/left/right`，既有焦点链顺序与数量保持原样。
2. 手机 / 平板路径 `enabled = false`，零额外协程、零额外组合。
3. 扫码弹层关闭后重新落点（`LaunchedEffect` key 带弹层状态），不依赖固定延时。
- 契约测试：`TvFocusLandingContractTest`（3 条）。

### 8.21 第 4 批：TV 盲落点全量清理

第 3 批只在三页试点。第 4 批把**所有**「固定延时 + 盲请求焦点」的入口换成挂载等待，行为只变「何时请求」，不变「请求谁」。

| 位置 | 旧写法 | 新写法 | 登记 key |
|---|---|---|---|
| `ProfileScreen`（我的） | `repeat(8){delay(120)}` + `requestFocus` | `landing.land(["profile:plugins"])` | `profile:plugins`（`LinkRow.anchorKey`） |
| `SettingsKit.SubPage`（全部设置子页） | `delay(160)` 后请求返回键 | `landing.await(initialKey, initialFocus)` | `settings:back`（返回键） |
| `SiteVerifyHost`（站点验证） | `repeat(8){delay(120)}` | `landing.await("site-verify:done")` | `site-verify:done` |
| `PluginLoginDialog`（插件账号登录） | `repeat(10){delay(120)}` | `landing.await("plugin-login:close")` | `plugin-login:close` |
| `GlassOverlays.DialogActions`（所有确认弹窗） | `delay(120)` 后请求首动作 | `landing.await("dialog:action:N", 800ms)` | `dialog:action:N` |
| `MusicTvScreen` 进入页 | `repeat(6){delay(120)}` | `landing.await("music:tab0")` | `music:tab0` |
| `MusicTvScreen` 换页签/榜单 | `repeat(6){delay(80)}` | `landing.await("music:list", 600ms)` | `music:list`（列表首行） |
| `MusicTvScreen` 设置弹窗 | `repeat(6){delay(100)}` | `landing.await("music-settings:close")` | `music-settings:close` |
| `PlayerScreen` 根节点 | `delay(120)` | `landing.await("player:root", 800ms)` | `player:root` |
| `PlayerScreen` MENU 脉冲 | `delay(120)` | `landing.await("player:menu", 600ms)` | `player:menu`（`LandChip`） |
| `PlayerPanels` 面板首项 | `delay(180)` | `landing.await("player-panel:first", 800ms)` | `player-panel:first` |
| `PlayerPanels` 频道当前行 | `delay(180)` | `landing.await("player-panel:channels", 800ms)` | `player-panel:channels`（`ChannelRow(first)`） |
| `SearchScreen` 搜索输入框 | `delay(80)` + `requestFocus` + 弹软键盘 | `landing.await("search:input", 800ms)` | `search:input` |

保留的固定延时（不属于落点，勿误删）：

- `PlayerScreen` 控制栏 4 秒自动隐藏、`GlassToast` 停留时长；
- 网盘登录态 / 订阅刷新等业务轮询。

约束与验证：

1. 只换等待方式，`focusProperties` 的 `up/down/left/right` 一行未改；播放器「上/下换台、左/右切线路、短按 OK 频道列表、长按 OK 收藏」保持。
2. 每处都保留原 `runCatching` 语义（`await` 内部 `runCatching`），请求失败不抛异常。
3. 超时统一 ≤ 1.2s，最坏情况与旧 `repeat(8)×120ms` 相当，不增加长尾等待。
4. 电视端搜索不再自动拉起软键盘（走遥控 / 扫码输入），手机端行为不变。
5. 契约测试：`TvFocusLandingSweepContractTest`（6 条，逐文件钉住不得回退）。
6. 当前基线：`testDebugUnitTest` **179 tests / 0 failed**。

### 8.22 P0 缺陷修复（焦点注册表 / 面板竞态 / 长按键配对）

第 4 批翻查出的四个必现缺陷，已在同一批修掉：

| # | 缺陷 | 成因 | 修复 |
|---|---|---|---|
| 1 | 旧页面卸载删掉新页面刚登记的 key | `TvFocusRegistry.mounted` 是 `Set<String>`，`unmount` 直接 `remove(key)` | 改 `HashMap<String, MutableSet<FocusRequester>>` 引用计数，集合空了才删 key |
| 2 | key 存在但节点未就绪，`await` 提前返回 true | `await` 只看 key 在不在挂载表 | `await` 必须 `/isMounted(key, requester) && requestFocus() 成功` 双条件 |
| 3 | 播放器面板快速开关后永久跳过落点 | `PlayerPanels` 在 `await` **之后**才写 `wasOpen.value`，等待期内取消会留下 `true` | 先算 `shouldLand` 并立即记账，再 `await` |
| 4 | 长按 OK 收藏吞掉父节点收不到的 KeyUp | `tvLongPressOkFavorite` KeyDown 返回 `false`（不认领），KeyUp 却返回 `onUp()` 结果（吞掉） | KeyUp 显式 `return false` 放行，让外层 `tvRemoteClick` 收到配对释放 |

附带修正：

- `tvFocusMount(key, requester)` 改为接收请求器身份（登记靠身份，不靠字符串）。
- `TvFocusRegistry.await` 改用 `System.nanoTime()` 单调时钟，避免盒子联网校时回拨导致无限轮询。
- `LinkRow` / `SwitchRow` / `GlassButton` 的 `anchorKey` 只在 `focusRequester != null` 时登记，避免留下无请求器的空 key。
- `SettingsKit.SubPage` 的返回键 key 仍在，但不再因其他子页卸载而丢失。

契约测试：`TvFocusP0RegressionContractTest`（4 条）+ `TvFocusLandingContractTest` 新增 2 条（引用计数、跨请求器拒绝）。

## 9. 发布记录

| tag | versionCode | 说明 |
|---|---|---|
| `v1.6.57-android` | 1657 | 网盘扫码登录、启动品牌窗、直播 OK 三段式、纯 TV 清理 |
| `v1.6.58-android` | 1658 | **Python 默认内置**；全量清除刷新入口；音乐模块 P2 收尾 |

### 9.1 发布流程（1.6.58 起）

1. 改 `android/app/build.gradle.kts` 的 `versionCode` / `versionName`（tag 必须与 `versionName` 一致，CI 会校验）。
2. 写 `docs/releases/v<version>-android.md`（缺这个文件 CI 直接失败）。
3. 更新 `THIRD_PARTY_NOTICES.md` 里的依赖清单（Python 依赖变化必须同步）。
4. `git add`（`test-builds/` 已在 `.gitignore`，不会带进提交）→ `git commit` → `git tag v<version>-android`。
5. `git push origin main --follow-tags`，`.github/workflows/release-tv-android.yml` 用 `ANDROID_KEYSTORE_BASE64` / `ANDROID_KEYSTORE_PASSWORD` 两个仓库 Secret 签名，出 `dist/iDuanJu-<version>.apk` + `SHA256SUMS.txt` 并挂到 GitHub Release。
- CI 里 release 构建已经固定 `-Pidj.python=true`，与 §8.6.1 的默认开启一致；`-Pidj.python=false` 只给本地调试用。
