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
| versionCode / versionName | 1654 / `1.6.54-android` |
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
- 启动自动更新：`scheduleAutoUpdateOnStart()` 延迟 20s（首帧/首屏请求之后再跑），在 daemon + `MIN_PRIORITY` 线程执行；先并行拉订阅、比较版本，再回主线程更新订阅列表，最后逐个 `install()`。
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
- 启动自动更新延迟 20s（见 8.3），避免和首屏抢带宽 / CPU。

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
- 电视入口优先局域网（`data/BackupTransfer.kt` + `ui/profile/BackupTransferDialog.kt`）：
  - 导入：电视显示二维码，手机网页选择文件后原样 POST；收到即恢复、自动关闭窗口；
  - 导出：手机网页直接下载电视生成的备份；文件流关闭后同样自动关闭电视窗口；
  - 一次性 token、仅对话框打开期间监听、关闭即 `stop()`；局域网正文上限 4MB（与 `LocalServer` 非 loopback 一致），单插件 bundle 2MB。
- `我的 → 数据备份与迁移` 同时保留 SAF「导出到文件 / 从备份文件恢复」，供有文件管理器的设备使用。
- 新增契约测试：`TvPluginAccountContractTest`、`TvBackupContractTest`；`TvPluginAccountContractTest` 同时钉住「账号行整行可聚焦、登录对话框不跨组抢焦点」。
