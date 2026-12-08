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
- 电视系统启动窗口改由主题资源决定：`values-television/themes.xml` 的 `windowBackground=@drawable/tv_start`，`values-television-v31/themes.xml` 再补 `windowSplashScreenBackground` / `windowSplashScreenAnimatedIcon`。进程冷启动的首帧之前显示品牌图，不再是 `#111317` 近黑屏。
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
返回 ←→ [发现] ←→ [我的收藏] ←→ [最近播放] ←→ 刷新（仅「发现」）
                          ↓
                    榜单行（仅「发现」，整行一个焦点目标，左右换榜、确认/下键进曲目）
                          ↓
                      曲目列表（上下移动，首行「上」回榜单行或页签）
                          ↓
                      迷你播放条（上键回页签；左右在按钮间移动）
```

- 迷你播放条：`上一首 · 播放/暂停 · 下一首 · 收藏`，四个独立请求器，左右显式连接。
- 所有节点使用共享的 `tvFocusHighlight()` + `tvRemoteClick()`；不得自造焦点环或确认键。
- 方向规则写在 `focusProperties` 且排在焦点节点（`tvRemoteClick` / `focusable`）之前。
- 每个 `FocusRequester` 只绑一个节点；页签与榜单行请求器提到页面级 `remember`，避免条件分支回收后重建导致目标漂移。
- 页签 / 榜单切换后由 `focusListOnce` 一次性把焦点落到内容首行；首次进入页面不抢焦点。

#### 8.18.5 数据来源现状（P1）

- 「发现」：`MusicProviderHub.fetchCharts(store.enabledOnlineSources, store.cookieMap())`，仅来自已安装且启用的 `type: "music"` 插件（以及 MusicFree 脚本源的 `topLists`）；未装音乐插件时显示空态提示，不内置任何平台。
- 「我的收藏」/「最近播放」：`musicStore.favorites` / `musicStore.recents`（本地持久化，已接入 WebDAV 同步元数据）。
- 封面统一走 `AdaptivePosterImage`（按设备档位采样、离开组合自动取消请求）；禁止直接用 `AsyncImage` 绕开采样策略。
- 音乐类插件不出现在通用插件管理中（`PluginStore.musicPlugins()` 单独枚举），与「小说 / 漫画 / 音乐订阅不在 TV 插件管理里显示」的既有规则一致。

#### 8.18.6 音频仲裁

```
音乐播放 → AppAudioArbiter.claim(MUSIC) → videoHooks.pauseForMusicTakeover() → GlobalPlayer.pauseForOtherAudio()
视频起播 → claim(VIDEO) → musicHooks.fadeOutAndPause()（≤180ms）
视频退出 → fadeInAndResume() 续播音乐
```

- 唯一音频 ExoPlayer 由 `MusicPlayerController` 持有，界面不持有播放器实例。
- 耳机拔出（`ACTION_AUDIO_BECOMING_NOISY`）立即暂停，不做外放续播。

#### 8.18.7 契约测试

- `TvMusicScreenContractTest`（7 条）：共享焦点组件、方向规则顺序、请求器唯一性、首焦点落在首页签、返回回首页、音乐对象惰性、封面走 `AdaptivePosterImage`。
- `TvLayoutContractTest.tvMusicTabIsInTabRoutesAndNavItemsInSameOrder`：钉住 `tabRoutes` 字符串顺序、`RootRoutes` 含 `music`、`composable("music")` 注册、手机分支不变。
- 当前基线：`testDebugUnitTest` **141 tests / 0 failed**。

#### 8.18.8 P1 之后（待做，尚未实现）

1. **P2-A 扫码登录**：网易云 / QQ / 酷狗 / 汽水四平台，复用 `LocalQrCode.kt` 与既有 TV 扫码组件。
2. **P2-B 音乐设置页**：音源开关、`type: "music"` 订阅管理、启动自动更新。
3. **P2-C 推荐与音效**：每日推荐 / 私人 FM（`fetchDailyRecommendations` / `fetchPersonalFM` 已就绪）、均衡器、睡眠定时。
4. **P3（可选）**：MusicFree / LX 脚本源 UI（运行时代码已移植，界面未接）。

#### 8.18.9 构建与出包

```powershell
cd F:\data\iduanjutv\iDuanJuTV\android
.\gradlew.bat :app:compileDebugKotlin -q
.\gradlew.bat :app:testDebugUnitTest -q
.\gradlew.bat :app:assembleDebug -q
Copy-Item app\build\outputs\apk\debug\app-debug.apk ..\test-builds\app-debug-p1-music-tv.apk -Force
```

- P0 包：`test-builds\app-debug-p0-music-data.apk`（38.0 MB，仅数据层）。
- P1 包：`test-builds\app-debug-p1-music-tv.apk`（40.6 MB，含 TV 音乐页）。
- 出测试包默认**不提交、不推送、不发布**；发布走 `v<major>.<minor>.<patch>-android` tag + `docs/releases/<tag>.md`。
