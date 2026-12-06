# Kazumi Spatial

本工程面向 PICO Space Pro 与 PICO OS 6。原 Flutter 客户端是对照基线，PICO Android Host 独立放在 `pico/`。

## 版本基线

| 项目 | 当前验证版本 |
| --- | --- |
| Kazumi | 2.4.7，`66caffa212ef152f6420c869bca9aaefc17c3b3c` |
| Flutter | 3.50.1，`ae9b586f34a8443573f82ef57c3bf914a908cbf7`，与上游子模块一致 |
| PICO Spatial SDK | 6.3.4，官方 planar 模板，Android API 35，ARM64 |
| Android 构建 | JDK 21，Gradle 8.13，AGP 8.13.2，Kotlin 2.1.20 |
| 播放器 | AndroidX Media3 1.6.1，待兼容性矩阵验证 |
| 调试安装 ID | `com.example.kazumispatial.p66caffa2`，仅作为 PoC 标识 |

原版对照包为 [Kazumi 2.4.7 Android ARM64](https://github.com/Predidit/Kazumi/releases/tag/2.4.7)，对应发行标签 `889555ad44a3082db48d1d8bfc6fa67265f65299`。下载包已通过发布页 SHA-256 校验，位于 `pico/build/baseline/Kazumi_android_2.4.7.apk`。PICO 官方 Spatial Video 对照样例锁定在 `2d46e5f91338965e9d86c8d96e1a67d25287aa4f`。两份源码基线与发行包分别记录，便于区分版本差异。[PICO Spatial Video 样例](https://github.com/Pico-Developer/PICO-Spatial-SDK-Sample-SpatialVideo/tree/2d46e5f91338965e9d86c8d96e1a67d25287aa4f)

原版源码重建遇到 Maven TLS 连接中断，真机对照可先使用已校验的发行包。官方 Spatial Video 样例已在下载 Git LFS 资源后使用 Spatial Editor 6.3.8 构建，并通过 APK 签名验证。样例 APK 位于 `pico/build/baseline/PICO_Spatial_Video_6.3.4_debug.apk`，SHA-256 为 `00dff1819c3e90273be7816f6182c6a79e1c26f9614affae83786e95d082f3dc`。

## 本地验证

配置 Android API 35 和 JDK 21 后，在仓库根目录运行以下命令。

```sh
cd pico
./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug :app:assembleRelease
```

配置 Flutter 3.50.1、CMake 和 Ninja 后，在仓库根目录运行上游规则测试和移植 fixture。

```sh
flutter pub get --enforce-lockfile
flutter test test/api_rule_engine_test.dart test/rule_engine_test.dart \
  test/kazumi_spatial_rule_poc_test.dart test/kazumi_spatial_rule_network_poc_test.dart
```

独立版和启用 Dart 桥接的 ARM64 调试与 release 构建均通过。最新归档的桥接构建通过 93 项 Android 单元测试，Lint 为 0 个错误。另有 70 项上游规则、历史合并和 WebDAV 回归测试通过。

## 番剧目录验证

使用 `-PkazumiSpatialBridge=true` 构建带 Dart 目录的 PICO APK，详见 [桥接构建说明](../spatial_bridge/README.md)。在应用库打开 **Kazumi Spatial**，在 **发现** 查看热门番剧和加载更多，在 **时间表** 按周一到周日切换。可从列表进入详情，然后查看分集或查找播放源。在 **搜索** 检索「星际牛仔」并选择结果，核对中文名、原名、封面与简介。目录和通过 ADB 打开的桥接诊断共用一个 FlutterEngine。未配置镜像签名的全新安装使用 Bangumi 官方接口，已有的路由选择会保留。

Dart 实测搜索、详情和分集请求均返回 HTTP 200。条目 253 返回 31 条分集。目录请求的过期结果、空结果、失败和详情重试已通过 Android 单元测试。PICO 头显中的目录交互及 FlutterEngine 启动仍需真机验证。

热门和每周时间表也使用上游 Bangumi 接口。实测热门列表连续两页各返回 24 条，时间表返回七天的数据。详情可将状态改为在看、想看、搁置、看过、弃番或未收藏，并在 **我的追番** 中筛选。Dart 测试已重开 Hive 存储核对状态和变更日志，追番修改没有发出 HTTP 请求。列表与详情使用 Bangumi 的官方封面。

**发现** 可从最近的未完成观看记录直接续播，并保存最近一次成功获取的首屏热门番剧。在缓存可读时，断网重新打开应用会显示已缓存番剧和重试入口。时间表显示所选日的日期及设备时区。

宽窗口沿用 Kazumi 的侧栏浏览结构，集中放置发现、搜索、时间表和追番。历史、PICO 官方播放器和设置位于侧栏下方。较窄的窗口以横向选项切换栏目。发现页按封面网格展示热门番剧，并在上方保留最近观看与续播时间。选择番剧后打开详情，宽窗口保留列表与详情的并排浏览。

在 **设置 → 应用语言** 选择简体中文、English、日本語或跟随系统。选项由 Android 保存，应用重启后继续生效。番剧标题优先按当前语言选用 Bangumi 已提供的中文名或原名，简介和来自片源的内容依原数据展示。

PICO 6.3.0 模拟器已验证三种语言、跟随系统、日语影院和中文时间表。宽窗口截图保留了选择番剧前后的布局。[英文发现页](build/bridge-enabled/emu-6.3.0-evidence/kazumi-catalog-en.png) · [日文详情](build/bridge-enabled/emu-6.3.0-evidence/kazumi-catalog-ja-detail.png) · [检查记录](build/bridge-enabled/emu-6.3.0-evidence/kazumi-locale-ui-checks.json)

## 规则选源与剧集播放验证

启用桥接的标准签名调试 APK 位于 `pico/build/bridge-enabled/KazumiSpatial-acceptance-themes-debug-ef33bd5eb50f.apk`，SHA-256 为 `ef33bd5eb50ff66ddaac4d6c1decff056f9339a9e784f1139acc1fb98354cd68`。已核对 ARM64、Dart AOT、规则与弹幕桥接、影院主题、字幕资源和验收事件代码，以及两档 Anime4K 模型和随包 MIT 许可证。

在番剧详情选择分集或 **查找播放源** 后，应用以番剧名称自动并行搜索已启用的规则，按来源呈现逐步返回的结果。搜源与分集沿用 Kazumi 的 `Plugin.queryBangumi` 和 `Plugin.queryChapterRoads`。可以修改关键词、停止搜索或单独重试失败的来源。直链交给 Media3。网页取流复用 Kazumi 的 WebView 解析服务，按规则选择解析模式，并把确认的 HLS 格式和规则请求头交给 Media3。若原版解析器未返回媒体，PICO 仍可从主页面的 `video` 和 `source` 元素读取地址。用户可在共享空间与影院之间切换。

本机已验证 Dart 的规则导入、重载、搜索、分集与直链解析，以及本地服务器提供的 MP4、HLS 和动态视频元素样例。PICO 6.3.0 模拟器已从没有视频标签的网页识别出无扩展名 HLS，使用规则请求头读取分片，并由 Media3 出帧。[本地样片验证步骤](../spatial_bridge/README.md#run-the-local-playback-fixture) · [网页取流验证记录](build/bridge-enabled/emu-6.3.0-evidence/upstream-webview-playback.json)

## 观看历史和弹幕验证

通过规则分集打开样片，在进入结尾 5 秒之前暂停并返回目录。打开 **观看历史**，确认刚才的条目和位置。选择记录后，应用会重新读取原规则的分集列表、定位同一个分集，再按保存的位置开始播放。在原来源不可用时，历史条目仍可查看。进度写入沿用 Kazumi 的隐私模式，距片尾 5 秒以内的进度按上游规则归零。

历史按最近观看优先排列，并显示最后观看时间。**移除** 只清除选中的在线历史记录，需确认。配置 WebDAV 时，上游删除事件保存在本机，随下一次手动同步提交。

在 **设置 → 播放样片** 中开启弹幕，验证滚动、顶部和底部三种合成弹幕。暂停时弹幕应停止移动，跳转进度后不应继续展示跳转前的弹幕。在共享空间和影院之间切换，核对弹幕是否仍与画面进度对齐。实际剧集的在线弹幕沿用 Kazumi 的弹弹play 客户端，需要对构建配置授权凭据。[弹弹play 构建说明](../spatial_bridge/README.md#configure-dandanplay-for-an-authorized-deployment)

观看剧集时可从 Bangumi 关联的候选列表 **选择弹弹play分集**，也可按片名搜索后再选择。应用以用户选定的服务端分集 ID 加载弹幕。播放器和弹幕时钟保持当前剧集设置，播放样片仍提供合成弹幕供本地测试。

剧集弹幕菜单支持 **导入弹幕 XML**，读取 Bilibili XML 中的滚动、顶部和底部弹幕。导入内容适用于当前剧集，可随同一播放会话从共享空间带入影院。当前构建没有弹弹play授权配置时仍可使用本地导入。

**设置 → 弹幕显示设置** 可调透明度、字号、密度和覆盖高度。屏内弹幕与环绕空间弹幕共用这些偏好。环绕模式会在基础字号上为不同方向和弹幕应用大小变化。**重置弹幕显示** 只恢复显示偏好。

## 规则管理、观看设置与换集验证

**设置 → 管理规则 → 内置规则** 和播放选源页都能打开内置目录。目录包含上游索引中的 8 条在用规则，所选规则均未开启上游反爬配置。可逐条导入，或选择 **导入全部可用规则**。内置规则随 APK 打包，离线可导入。同名规则会显示为已导入，保留现有版本和用户编辑。[KazumiRules 固定版本](https://github.com/Predidit/KazumiRules/tree/b82dffbee3a06c4e3431a247300fc7057a70284c) · [随包 MIT 许可证](app/src/main/assets/builtin_rules/LICENSE)

在 **设置** 中可导入、启用、禁用或确认删除规则。禁用后，选源页会隐藏该规则，Dart 也会拒绝新的搜索与分集解析请求。重新启用后可正常选源。删除规则时观看历史独立保存。规则开关和观看设置使用上游存储，18 项 Dart 桥接测试涵盖重新加载、独立设置修改、禁用和历史保留。

规则条目显示原格式中的版本和来源站点。**导入规则文件** 和 **导出规则** 通过系统文件选择器使用 Kazumi JSON。备份含启用及禁用规则的定义。新设备恢复时规则默认启用，同机已有规则沿用本机启用状态。Dart 测试验证了 Unicode、API 规则和超过粘贴上限的备份往返。[规则备份格式](../spatial_bridge/README.md#back-up-playback-rules)

在规则条目选择 **编辑** 可修改 JSON。保留原名称以维持观看历史关联。**测试搜索** 使用当前草稿运行一次有时限的查询，并显示可用结果数量、解析提示数量和耗时。**批量编辑** 可启用或停用所选规则。回环测试已验证草稿诊断、批量启停及 JSON 的嵌套扩展字段往返。

选源时可取消加载并留在当前步骤。搜索超时、无匹配、解析失败，以及播放器报告的网络和格式错误有对应提示。

在设置分别切换 **隐私观看**、**从上次位置继续播放** 和 **自动播放下一集**，核对重启后的状态。隐私观看开启后，上游仓库跳过新的历史写入。从回环样例打开一条有相邻分集的线路，分别在共享空间和影院操作 **上一集**、**下一集**。手动换集会重新解析当前线路中编号相邻的分集，并在替换前保存旧集；自动换集受开关控制，且从新一集开头播放。相邻编号中断时应在当前分集停留。

播放时可直接打开 **选集**，查看当前片源的线路和分集。点击目标后再刷新和解析分集，保留明确匹配的续播位置。取消、分集消失或解析失败时，当前视频继续保留。单元测试覆盖签名链接更新、线路重排及无法确认身份时的处理。

## 换源、字幕与诊断验证

回环样例包含同一段视频的两个播放源。暂停后选择 **切换片源**，进入另一条规则并选择相同编号和名称的分集。新媒体有效后才替换旧播放会话，同集保留进度和暂停状态。影院里的换源入口会先返回共享空间的选源页。

在带字幕的 HLS 样例中，**字幕** 菜单可选择自动、关闭或一条可用的文本轨。英文和简体中文 WebVTT 的十个分段均通过本机检查，FFmpeg 合并读取时没有提取两条轨的第一条字幕。菜单会标示不支持的轨道，手动选中的轨道失效时恢复自动并提示。WebVTT 转码和选轨用例已编入 Android 测试包。共享空间和影院中的实际字幕显示、音画同步及切源后的位置仍需 Space Pro 验证。[双语与换源样片](../spatial_bridge/README.md#run-the-local-playback-fixture)

在 **设置 → 关于与诊断** 可查看应用版本、系统信息、输出表面变化、首帧耗时、播放错误码及片源解析的阶段和错误类型。可清空内存记录，也可通过 Android 文件选择器保存文本报告。导出的事件为类型和数值，媒体地址、请求头、账户信息与弹幕内容均不进入报告。

## WebDAV 观看历史

在启用 Dart 桥接的构建中，打开 **设置 → WebDAV 同步**，填写 HTTPS 服务器地址及所需账户信息。**测试连接** 使用编辑中的值读取服务器目录。**保存服务器** 将设置保存在本机。选择 **同步观看历史** 后，应用使用 Kazumi 原有的 WebDAV 格式合并本机与已有远端记录。保存设置或启动应用时无需连接服务器。

重新打开设置或应用，核对已保存的地址、用户名与密码提示。更换地址或用户名时，需要重新填入该账户的密码。清除密码时选择 **清除已保存的密码**，再保存。包含 WebDAV 密码的 Hive 设置文件排除在 Android 云备份和设备迁移之外。

本机使用带认证的 WebDAV 测试服务器验证了双向合并、更换账户后的首次同步，以及后续进度的增量上传。PICO 内的 WebDAV 页面与账号输入仍需设备验证。[回环测试步骤](../spatial_bridge/README.md#verify-webdav-history-with-the-local-fixture)

更新已有历史文件时会核对读取到的强 ETag，并通过 WebDAV MOVE 原子发布。未知格式、缺少强版本标识及并发更新各有提示。回环测试覆盖并发创建、覆盖及检查点清理，验证服务器新版记录可保留并在重试后读回。[WebDAV 条件操作](https://www.rfc-editor.org/rfc/rfc4918.html#section-10.4)

回环专用签名调试 APK 位于 `pico/build/bridge-enabled/KazumiSpatial-acceptance-themes-webdav-fixture-debug-fb46d9d0647a.apk`，SHA-256 为 `fb46d9d0647a4b5e2b553ffee226f76cab7d5123efdcd2031ec87c4eb1cd40e1`。两个 APK 使用不同的应用 ID 和本机数据库。

## Shared Space 与 Full Space 播放验证

共享空间和影院使用同一套进度条和单排播放器工具栏。播放、暂停、快退、快进、选集、弹幕和空间切换直接操作。换源、字幕、音轨、倍速及画面设置统一放在工具栏的三个点菜单中。上一集和下一集位于选集面板，影院主题、曲面和环境光在画面设置里。

共享空间使用测得的视频区域创建网格，将零深度的 SpatialView 对齐到窗口背面，视频面仅增加 2 毫米偏移。模拟器中窗口标题、进度条和播放控件均保持可见。弹幕匹配和选集菜单给可滚动列表指定宽高，避免 PICO 弹出菜单查询列表固有尺寸时退出。[窗口对齐截图](build/bridge-enabled/emu-6.3.0-evidence/shared-video-after-depth-fix.png) · [回归验证](build/bridge-enabled/emu-6.3.0-evidence/shared-depth-hotfix-verification.json)

连接已启用 USB 调试的 PICO Space Pro，安装并启动调试包。

```sh
pico-cli device list
pico-cli app install pico/app/build/outputs/apk/debug/app-debug.apk --replace
pico-cli app launch com.example.kazumispatial.p66caffa2
adb logcat -s KazumiSpatialPoC
```

在头显中注视并捏合 **Play**，观察彩条、画面计时和音频。暂停后选择 **Seek to 5 seconds**，检查画面中的计时，再继续播放。用 **Use HLS sample** 切换到 M02 并重复验证。记录设备型号、OS build、APK SHA-256、首帧日志、画面可见性、16:9 比例与音频。日志记录的是 Media3 的首帧回调时间，实际空间画面可见时间需独立观察。两份样本随包分发，PRD 的局域网性能和认证请求测试需要另行执行。

在共享空间和影院拖动播放进度条，拖动期间预览时间，松开后跳转。展开 **播放设置**，验证应用音量、0.5× 至 2× 的倍速和可用音轨。重开应用后再次播放，检查音量和倍速是否恢复。**片头与片尾** 可手动设置片头结束和片尾开始位置，再从相应区间点击跳过。标记按当前媒体地址的散列保存，使用前同时核对时长。长时播放可使用生成的 61 分钟 1080p MP4 和 HLS 样片，为 60 分钟稳态测量预留启动时间。[性能样片](../spatial_bridge/README.md#run-the-local-playback-fixture)

两个空间的 **银幕布局** 都可设三档尺寸、左右位置或恢复默认，银幕按 Media3 的显示宽高比调整。在共享空间，窗口拖动、缩放和重定心经 PICO 系统操作。真机测试使用 16:9、4:3、竖屏及非方形像素样片，核对字幕、弹幕和控制项随布局更新时保持播放位置。[显示与音轨样片](../spatial_bridge/README.md#run-the-local-playback-fixture)

影院默认使用平面屏幕，可在控制面板选择 **切换曲面屏幕**，再切回平面。曲面以原有画面宽度为弦，水平包角为 26°，边缘向观众靠近约 8.5 厘米。切换使用同一视频表面和播放会话，成功调换网格后保存偏好。真机上需核对播放进度、字幕和弹幕层，并在重新打开影院后核对所选屏幕形状。

**更多 → 影院环境** 提供纯黑、简约幕墙、深蓝画廊和暖色放映厅。新配置默认使用简约幕墙，保留已有的显式主题选择。环境独立于银幕，调整银幕大小和远近时，房间和字幕各自保持正确的位置。

影院工具栏的 **银幕布局** 可切换紧凑、标准和大尺寸，也可按步长调节实际宽度与距离。**对准当前视线** 只采一次头显姿态，使银幕相对当前观看方向居中并保持直立。影院控制栏置于较近的固定交互距离，按钮更大，菜单朝屏幕方向展开。眼动与捏合的识别率需在真机上复测。

PICO 6.3.0 模拟器已验证本地 XML 导入、影院弹幕显示、宽度与距离调节、深蓝与暖色环境切换。[深蓝画廊](build/bridge-enabled/emu-6.3.0-evidence/cinema-comfort-initial.png) · [暖色影院](build/bridge-enabled/emu-6.3.0-evidence/cinema-comfort-amber.png) · [验证记录](build/bridge-enabled/emu-6.3.0-evidence/cinema-comfort-verification.json)

选择有幕墙的主题后可开启 **随画面变化的环境光**。它每 250 毫秒尝试读取已有视频 Surface 的微缩图像，平滑调整虚拟幕墙颜色，取帧失败时恢复主题静态色。Android 测试包涵盖颜色采样、换表面和无效表面的用例，PICO Surface 的实际取帧仍待验证。

开启弹幕后可选择 **环绕空间弹幕**。影院在座位前方 180° 布置六个朝向观众的扇区，分成近、中、远三层。水平距离约为 1.1、1.6、2.4 米。扇区的高度与字号也有变化，每条弹幕只出现一次。各扇区避开平面与曲面银幕，字幕仍显示在画面上。所有扇区共用播放器时钟，暂停时冻结，跳转后从新位置取弹幕。

PICO 6.3.0 模拟器在同一暂停帧验证了正面避让、右转 57° 同时看到三层，以及转向 150° 时背后没有弹幕。头显中的立体距离感与舒适度待 Space Pro 真机验证。[正面](build/bridge-enabled/emu-6.3.0-evidence/danmaku-front-180-front.png) · [右前方](build/bridge-enabled/emu-6.3.0-evidence/danmaku-front-180-right.png) · [视角记录](build/bridge-enabled/emu-6.3.0-evidence/danmaku-front-180-capture.json)

播放期间选择 **Enter cinema**。Full Space 的 Stage 提供独立屏幕和控制面板，沿用同一个 Media3 播放会话。选择 **Return to Shared Space**，确认继续播放位置；再暂停并往返一次，确认保持暂停。通过日志的 `output` 和 `first frame` 记录核对切换前后的位置和解码首帧。如果空间窗口重建超过短暂的播放器保留时间，返回时使用保存在内存中的媒体和位置恢复播放会话。用系统关闭 Stage 的方式重复一次，以核对 Shared Space 窗口恢复。

M01 是自制的 10 秒 H.264 1080p24 / AAC 样本。可用以下命令生成。

```sh
ffmpeg -f lavfi -i testsrc=size=1920x1080:rate=24:decimals=1 \
  -f lavfi -i sine=frequency=440:sample_rate=48000 -t 10 \
  -c:v libx264 -preset fast -crf 23 -pix_fmt yuv420p \
  -c:a aac -b:a 64k -movflags +faststart pico/app/src/main/assets/poc_m01.mp4
```

M02 是自制的 10 秒 H.264 1080p30 / AAC HLS 样本，每个分片约 2 秒。

```sh
mkdir -p pico/app/src/main/assets/poc_m02
ffmpeg -f lavfi -i testsrc=size=1920x1080:rate=30:decimals=1 \
  -f lavfi -i sine=frequency=440:sample_rate=48000 -t 10 \
  -c:v libx264 -preset fast -crf 23 -pix_fmt yuv420p -g 60 -sc_threshold 0 \
  -c:a aac -b:a 64k -f hls -hls_time 2 -hls_list_size 0 \
  -hls_segment_filename 'pico/app/src/main/assets/poc_m02/segment_%02d.ts' \
  pico/app/src/main/assets/poc_m02/stream.m3u8
```

## 技术关卡

| 关卡 | 进度 | 待验证 |
| --- | --- | --- |
| G0 原版及 SDK 基线 | 已校验原版 ARM64 发行包，已构建并校验官方 Spatial Video 样例 APK | 真机运行原版与官方空间样例 |
| G1 空间视频 | Shared Space 与 Full Space 都接入 Media3 和 PICO Surface，提供 M01 MP4 和 M02 HLS | 两个空间的真机首帧、声音、seek 和比例，局域网样本 |
| G2 Dart 桥接 | 25 项桥接测试通过。规则编辑、弹幕匹配、WebDAV、观看历史、设置和追番接入上游能力，发现和时间表已实测官方接口 | PICO Host 的 FlutterEngine 启动、Activity 重建及实际进度恢复 |
| G3 规则解析 | 原规则引擎的回环测试和 Dart 规则到直链测试通过。Android 主页面视频元素解析已打包，DOM 读取脚本已验证 | PICO WebView 的 JS 页面解析及 PRD 样本矩阵 |
| G4 播放器对照 | 实际规则选出的媒体已接入 Media3。回环样例包含 MP4、HLS、双语文本字幕与同集替代源，换源进度和暂停状态有 JVM 测试 | 真机播放、换集、换源和字幕显示，并与原版对照用户授权的实际规则 |
| G5 空间模式切换 | JVM 路由测试通过。PICO 6.3.0 模拟器已观察到 MP4 进入影院及 HLS 返回共享空间时同会话继续出帧 | 真机 20 次往返及两种模式各 60 分钟 |
| G6 弹幕 | 两种空间已接入由同一 Media3 时钟驱动的普通弹幕。4 项 JVM 弹幕测试与 Dart 数据映射测试通过 | Space Pro 上的叠加层可见性、暂停与跳转时序，以及使用授权凭据查询真实弹幕 |

## Anime4K 超分辨率

**设置 → 默认超分辨率** 提供关闭、效率档和质量档。播放中可在 **播放设置 → 超分辨率** 调整当前视频的档位。支持 GLES 3 的设备使用 Kazumi 的两套 Anime4K 滤镜链，每个阶段按片源和输出尺寸决定是否运行。立体转换启用期间会暂停超分，退出立体转换后自动恢复。遇到 HDR、加密视频或渲染失败时，播放器继续使用原始输出。随包分发的 GLSL 保留 Anime4K 的 MIT 许可。

Anime4K 按解码帧的时间间隔和实际出帧开销控制处理负载。开销持续过高时，本次播放会降低处理强度，必要时切到原画，并在超分菜单显示当前状态。

本机 Apple M4 GPU 已运行两档模型。三幅合成图的最终 RGBA8 像素与 CPU 参考最多相差一个量化单位。Android 测试包已构建，涵盖合成帧方向、填满输出与等比例留边，以及暂停帧跨表面保留。PICO 性能检查因无在线设备跳过，专项帧率、功耗、温控、画质和播放连续性待真机比较。[PICO 性能检查记录](build/bridge-enabled/performance-spatial-playback-eadf9e0e5e85/session.json)

## PRD 验收范围

源码与构建检查作为实现证据。设备验收按 PRD v0.1 记录 Space Pro 型号、OS 构建、APK SHA-256、样本编号、网络条件及日志。

调试版提供 `KazumiQa` 本地记录。取证脚本可采集并汇总 NFR-01 冷启动、NFR-02 首帧和 NFR-05 空间切换，报告区分真机结果、模拟器补充证据及证据缺项。[采集与报告说明](tool/README.md)

PICO 6.3.0 模拟器已实际安装并启动标准签名调试 APK。Shared Space 的 M01 MP4 进入 Full Space 时，一次切换记录为 601 毫秒、进度偏差 71 毫秒。退出影院时改用 PICO 的窗口最小化与恢复接口，修复退出后窗口未恢复的问题。修复后 M02 HLS 返回共享空间继续出帧，一次记录为 577 毫秒、进度偏差 66 毫秒。已确认合成弹幕显示在银幕左右。Android 仪器测试在模拟器执行通过 10 项，涵盖字幕、音轨、弹幕设置、PixelCopy 和 Anime4K 输出。[MP4 进入影院记录](build/bridge-enabled/emu-6.3.0-evidence/shared-mp4-cinema-switch.log) · [HLS 返回共享记录](build/bridge-enabled/emu-6.3.0-evidence/cinema-hls-shared-switch.log) · [空间弹幕截图](build/bridge-enabled/emu-6.3.0-evidence/cinema-spatial-danmaku.png) · [仪器测试结果](build/bridge-enabled/emu-6.3.0-evidence/instrumentation.log)

- P0 需完成 FR-101 至 FR-106 的目录与续播、FR-201 至 FR-204 的规则与选源、FR-301 至 FR-305 及 FR-307 的播放、FR-401 至 FR-404 的空间显示、FR-501 至 FR-503 的弹幕以及 FR-601 至 FR-603 的设置和诊断。真机要覆盖眼动与捏合、尺寸及比例、进度可靠性、首帧、受控格式和弹幕时钟。
- P1 需逐项核对 FR-205 规则编辑和批量管理、FR-306 可靠时间点的跳过设置、FR-405 影院主题与曲面、FR-406 随画面变化的环境光、FR-504 至 FR-505 屏外和空间弹幕，以及 FR-604 WebDAV 冲突与数据兼容。
- P2 的 FR-605 要求比较原画、轻量与高质量。各档需记录稳定帧率、GPU、功耗、画质及播放连续性，达成专项门槛后才能对外开放。

## PICO 官方播放器的实时 2D 转 3D

在目录首页选择 **用 PICO 官方播放器打开**，可选取设备上的 MP4 或粘贴 HTTP(S) MP4 直链。选中 MP4 直链片源时，播放选项中也会出现同一入口。交接时 Kazumi 会暂停，官方播放器会独立请求直链，依赖 Kazumi 专用请求头的片源可能无法打开。打开后，在官方播放器中选择 **进入沉浸模式**，按设备上的提示开启实时 3D 转换。PICO 6.3.0 模拟器已通过 Kazumi 界面交接这两种输入，官方播放器均已读取并出帧。[交接记录](build/bridge-enabled/emu-6.3.0-evidence/pico-player-handoff.txt)

PICO Space Pro 的官方规格页列出实时 2D 转 3D。已在 PICO 6.3.0 模拟器验证，Android `ACTION_VIEW` 可将本地合成 MP4 交给 `com.picoxr.videoplayer`，官方播放器也实际从测试服务器读取了没有鉴权的 MP4 直链。进入官方播放器的沉浸模式后可见实时转换确认框。模拟器接收了开启动作，确认框仍保持显示，双眼转换效果待 Space Pro 实测。[Space Pro 官方规格](https://www.picoxr.com/cn/products/pico-space-pro) · [播放器画面](build/bridge-enabled/emu-6.3.0-evidence/pico-player-synthetic-mp4.png) · [直链读取记录](build/bridge-enabled/emu-6.3.0-evidence/pico-player-network-mp4.log)

公开的 Spatial SDK 6.3.4 文档提供 SBS、上下格式等立体片源的显示接口。目前未找到第三方应用直接调用实时转换的公开接口。外部打开由官方播放器接手播放，当前 Kazumi 的 Media3 链路仍使用平面或曲面银幕。[VideoMaterial 文档](https://developer-cn.picoxr.com/document/spatial-sdk/use-video-material/)

## 共享空间与影院的实时 2D 转 3D

共享空间和影院的工具栏都提供带文字的 **2D 转 3D** 开关，适用于无加密 SDR 视频。在同一播放会话中切换空间会保留开关状态，关闭开关恢复常规视频输出。Media3 解码后的画面进入 GLES，256×256 ZipDepth 逆深度由 LiteRT 在后台计算，再用 GPU 生成左右眼画面并打包成半宽 SBS，由 PICO 立体视频材质分眼显示。深度结果按视频时间戳匹配，同一镜头内平滑归一化范围和深度变化。短时缺少新结果时保留上一张有效深度图，长时间缺失时逐渐减小视差。跳转或切镜头时刷新深度。同一帧只使用一路视频后处理，开启立体转换时采用立体渲染器。[Dreama 固定版本](https://github.com/yexrob/dreama/tree/eb1b6c51136e782cd6517d542d6224b9aba4cfcd) · [ZipDepth 来源和许可](app/src/main/assets/stereo_depth/NOTICE.md)

PICO 6.3.0 模拟器用 Blender Foundation 的 CC BY 4.0 手绘短片《HERO》和合成闪光提示音样片验证了分眼像素不同、影院开关、播放器时钟和官方播放器入口。两个测试样片都按 24 fps 编码。Space Pro 的实际立体观感、应用帧率和音画同步需在头显上测量。[HERO 下载与署名](https://commons.wikimedia.org/wiki/File:HERO_-_Blender_Open_Movie-full_movie.webm) · [动画验证](build/stereo-qa/HERO-final-emulator-verification.json) · [同步样片验证](build/stereo-qa/AV-final-emulator-verification.json)

Space Pro 无线安装后的内置 1080p24 样片验证了双眼输出。视频输出在预热后为 24 fps。同期空间运行时为 90 fps，采集器未取得有效的应用 FPS 样本。[真机视频记录](build/stereo-qa/stereo-stability-space-pro.json) · [PICO 性能记录](build/stereo-qa/space-pro-stability-9f6d0059ff29/summary.md)
