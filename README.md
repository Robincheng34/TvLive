# 轻映TV（TvLive）

Android TV / 电视盒子直播播放器。Kotlin 原生开发，Media3 ExoPlayer 播放内核，
支持 **m3u 订阅 + 内置候选源** 混合加载、EPG 电子节目单、节目开播预约提醒。

## 功能一览

| 功能 | 说明 |
|---|---|
| 直播播放 | ExoPlayer 内核，支持 HLS / HTTP 渐进式流 |
| 多源混合 | 内置候选源（离线快照 + 在线源）+ 用户订阅 + U 盘/本地导入 |
| 频道面板 | 分类列表 + 频道列表双栏，长按 OK 收藏，收藏分组置顶 |
| 数字选台 | 遥控器直接输入频道号跳台 |
| EPG 节目单 | XMLTV 格式，当前/下一档节目展示，长按 OK 呼出 |
| 预约提醒 | 对未开播节目设置提醒，到点系统通知，点击通知直达频道 |
| 自动换线 | 同名频道多线路自动合并，播放失败/超时自动切换下一线路 |
| 低质源清理 | 剔除购物台与低于 720p 的频道，并按「真实解码」实测下线死链线路 |
| 音频兼容 | 实测音频编码、优先 AAC 线路、模块化 FFmpeg 软解（MP2/AC-3/DTS） |
| 浙江兜底 | 各省频道以浙江完整为准：本地补充源 + 浙江频道不因线路全死被删 |
| 离线兜底 | 内置源快照打包在应用内，无网也能加载频道 |
| 卡顿自愈 | 假活震荡检测 + L1重播/L2换源/L3换台三级恢复，冷却防风暴 |
| 断网自愈 | 断网冻结、联网自动重播当前频道 |
| 可观测性 | 结构化埋点（首帧 P50/P95、成功率、换源换台、卡顿分级恢复），adb 可抓取 |
| 安全可控 | 后台播放开关（默认关）、仅 HTTPS 源开关（默认关）、签名凭据工程外隔离 |
| 开机自启 | 设置页开关（默认关），开机拉起应用；后台启动受限时发通知兜底；部分品牌需系统自启白名单 |
| 台标显示 | m3u 中 tvg-logo 自动加载 |

## 遥控器操作

播放页：

| 按键 | 作用 |
|---|---|
| ↑ / ↓ | 上一个 / 下一个频道 |
| ← / → | 上一个 / 下一个**线路（换源）**，选中的线路会记住，下次打开该频道仍用它 |
| 菜单键 | 呼出频道列表（主唤起方式，兼容只上报抬键的遥控器） |
| OK / INFO 键 | 长按呼出 EPG 节目单（OK 短按不再唤出频道列表） |
| 数字键 0-9 | 数字选台 |
| 返回 | 第一次提示「再按一次返回键退出」，再按一次退出 |

手机（触摸）：

| 手势 | 作用 |
|---|---|
| 上下滑 | 上一个 / 下一个频道 |
| 左右滑 | 换源 |
| 单击 | 呼出 / 收起频道列表 |
| 双击 | 显示信息条（频道号、当前/下一档节目） |
| 长按 | 呼出 EPG 节目单 |

频道面板（面板内方向键由应用自己接管，不会把焦点甩到别处）：

| 按键 | 作用 |
|---|---|
| ↑ / ↓ | 在当前列上下移动焦点 |
| ← / → | 在「分组列」和「频道列」之间切换 |
| OK | 分组列：选中该组并进入频道列；频道列：播放并收起面板 |
| 长按 OK | 收藏 / 取消收藏该频道 |
| PAGE UP / PAGE DOWN | 每次跳 8 行 |
| 数字键 | 直接收面板并切台 |
| 返回 | 关闭面板 |

EPG 面板：↑ / ↓ 浏览节目，OK 对「未开始」的节目预约提醒，返回关闭。

## 构建环境（本机已验证通过）

- JDK 17（已安装 Microsoft OpenJDK 17）
- Android SDK（`D:\Android\Sdk`，已含 android-35 平台与 build-tools 35）
- Gradle 8.9（项目自带 wrapper，发行版走腾讯镜像）

## 构建

```powershell
cd H:\UsersData\Documents\Loomy Workspace\TvLive
.\gradlew.bat assembleDebug
```

产物：`app\build\outputs\apk\debug\app-debug.apk`（约 15.3 MB，含 FFmpeg 软解与 4 个 ABI）

Release 构建：

```powershell
.\gradlew.bat assembleRelease
```

> release 需自行配置签名（`signingConfigs`），当前 release 开启了混淆与资源压缩。

## 安装到电视 / 盒子

```powershell
adb connect <盒子IP>:5555
adb install app\build\outputs\apk\debug\app-debug.apk
```

或直接把 APK 拷入 U 盘，用盒子自带文件管理器安装。
安装后在电视桌面（Leanback Launcher）即可看到"轻映TV"。

## 直播源说明

**m3u 条目支持的标准属性：**

```m3u
#EXTM3U x-tvg-url="https://epg.pw/xmltv/epg_CN.xml"
#EXTINF:-1 tvg-id="cctv1" tvg-name="CCTV1" tvg-logo="https://.../cctv1.png" group-title="央视",CCTV-1 综合
https://example.com/cctv1.m3u8
```

- `tvg-id` 优先用于频道合并与 EPG 匹配；缺失时按规范化频道名匹配（自动去
  "高清 / HD / 频道" 等后缀，`CCTV-1`→`CCTV1`）
- 同名频道自动合并多线路，播放失败自动切换
- `x-tvg-url` 头部的 EPG 地址自动识别（XMLTV 格式）
- 内置源配置：`app/src/main/assets/sources.json`（含 `asset://` 本地兜底与 EPG 源声明）

## 低质源清理（v1.6.4 起）

清理分两层：合并阶段按名字过滤，启动后按真实可播性实测过滤。

**1. 合并阶段（`SourceRepository.filterNot { isJunkEntry }`）**

- 购物台关键词：购物 / 商城 / 好易购 / 快乐购 / 优购物 / 家有购物 / 风尚购物 /
  环球购物 / 聚鲨 / 惠买 / 乐购 / 东方购物 / 央广购物 / 爱购 / 电视购物 /
  购物频道 / TELESHOP / TVSHOP / SHOPPINGCHANNEL / SHOPPING
- 低清：频道名中的 `(360p)` `(480p)` `(576p)` 等分辨率标记，低于 720p 一律剔除
- 解析层面同时剥掉 IPTV 清单里 `url$节点备注` 的后缀（kakaxi 源 581 条线路全靠这一条救活）

**2. 实测阶段（`ChannelProbe` + `MainActivity` 后台清理块）**

- 判定标准不是 HTTP 200，而是**真实解码**：拉 HLS 主播放列表 → 取最高码率变体 →
  拉首个/次个切片，要求 ≥4 KB 且为合法 MPEG-TS（0x47 按 188 字节对齐）或 fMP4
  （ftyp/styp/moof/mdat/moov）；裸 TS 直连走同步字节校验。
  这样能识别出「播放列表 200 但切片 404」的花屏假活线路。
- 普通频道最多测前 8 条线路（浙江频道全线路），后台并发 12，connect/read 各 3 秒；首播起稳后延迟 2s 再探，不与首帧抢带宽
- 预选线路不再单独做串行 HEAD，而是复用本轮真解码实测结果，一次探测两用（剔死链 + 建线路偏好）
- 结果写入 `cache/probe_cache_v4.json`（TTL 3 天），命中缓存的冷启动秒进；
  线路全判死的频道整体移除（`cat:` 目录占位频道除外）
- 只测一次即可收敛，不会随冷启动反复缩水

**实测数据（OnePlus 7T Pro / Android 11，2026-12-08）**

| 指标 | 清理前 | 清理后 |
|---|---|---|
| 频道数 | 1009 | 360 |
| 线路数 | 2837 | 1416 |
| 启用源 | 6 | 5 |
| 购物台 | 6 | 0 |

- 单源存活率实测（PC 侧 3956 条线路探活）：zbds 94%、vbskycn 94%、
  kakaxi（剥 `$` 后）90%、aptv 37%、Guovin 34%、iptv-org 27%
- 已整源移除 `iptv-org/iptv@master/streams/cn.m3u`：购物台与 576p 低清条目的唯一来源，
  存活率最低，且其独占频道在 zbds / Guovin / vbskycn 中另有覆盖
- 保留 Guovin / aptv（存活率虽低，但分别是 85 / 39 个频道的唯一来源），死链交给线路级实测处理
- v1.6.5 加上浙江兜底与 `asset://extra_zj.m3u` 后回到 368 频道 / 6 个启用源，
  详见下面「浙江频道兜底」一节

## 浙江频道兜底（v1.6.5 起）

各省频道的口径是「浙江要完整，其他省允许缩减」，因此在清理规则上给浙江开了两处例外。

**1. 本地补充源 `asset://extra_zj.m3u`**

内置源里浙江地市台覆盖很差（民生休闲、绍兴三套等经常整条线路全死），因此加了一个随
APK 打包的本地 m3u，只放实测可播的浙江线路：

```m3u
# 浙江广电蓝媒/中国蓝TV CDN
http://ali-m-l.cztv.com/channels/lantian/channel006/1080p.m3u8   # 浙江民生休闲
http://ali-m-l.cztv.com/channels/lantian/channel006/720p.m3u8
# 绍兴广电官方
http://live.shaoxing.com.cn/video/s10001-sxtv1/index.m3u8        # 绍兴新闻综合
http://live.shaoxing.com.cn/video/s10001-sxtv3/index.m3u8        # 绍兴文化影院
http://live.shaoxing.com.cn/video/s10001-sxtv2/index.m3u8        # 绍兴公共
```

**2. 浙江频道不因「线路全死」被删**

`SourceRepository.dropDeadLines()` 里，`isZhejiangChannel(name)` 命中的频道即使所有
线路实测失败也保留条目（只留前 2 条线路做重试），保证列表不缺项；点开会 OSD 提示
「全部 N 条线路均无法播放」。唯一例外是 `ZJ_KEEP_EXCLUDE = {"浙江生活"}`——它唯一的
源是蜻蜓FM 音频流（`ls-hw-ot.qtfm.cn/live/1099/64k/*.aac`），是电台误标成电视，不保留。

**3. 浙江频道全线路实测**

普通频道只测前 12 条线路；浙江频道不设上限（`take(Int.MAX_VALUE)`），避免线路多的
频道因为前 12 条恰好都死而被误判。

**实测数据（v1.6.5，真机 OnePlus 7T Pro）**

| 指标 | 数值 |
|---|---|
| 频道 / 分类 / 启用源 | 368 / 38 / 6 |
| 实测存活线路 | 1171 条（另有未探测线路在点播时按需实测） |
| 各省频道 | 82（其中浙江 39） |
| 浙江新增可播 | 浙江民生休闲、绍兴新闻综合、绍兴文化影院、绍兴公共 |

**仍然缺口的浙江频道（公网无免费源，已逐个实测）**

| 频道 | 结论 |
|---|---|
| 杭州综合 / 明珠 / 生活 / 影视 | hoolo.tv 需带时效 auth_key（token 时间戳已过期 → 403）；咪咕 `live.aikan.miguvideo.com` 带 Referer 仍 403；蓝媒 CDN 的 `SXhangzhou*` / `SXhz*` 全 404。**保留为占位条目**，点开提示无线路可播 |
| 宁波一套~四套 | `liveplay.nbtv.cn/live/nbtvN_md.m3u8` 手机直连返回 403（需 auth_key） |
| 温州新闻综合等 | `live.wzqmt.com` 手机解析到 47.97.201.226，443 端口 TCP 连接超时 |
| 金华 | `live.plus.jinhua.com.cn` 域名已不存在（手机 DNS unknown host） |
| 台州 / 丽水 / 衢州 / 舟山 | 6 个源快照里 0 条记录，也无公开官方源可查 |

> 想补齐这些市台，可行的正路是本地宽带 IPTV（华数/电信）的组播地址 + 路由器 udpxy，
> 后续可以做「udpxy 网关」源类型，把组播转成 HTTP 拉进来。

## 音频兼容：有画面没声音的根因与修复（v1.6.6 起）

**根因**：国内 IPTV 单播源（`http://IP:port/rtp/…`、`/udp/…` 这类 udpxy 转出来的流）大量使用
**MPEG-1 LayerⅡ（MP2）** 音频，而 Android 只保证 AAC/MP3/Opus/FLAC/Vorbis 解码器，
本机 `media_codecs*.xml` 里没有任何 `audio/mpeg-L2` 或 AC-3 解码器。实测日志：

```
[X] Track:0, mimeType=video/avc, supported=YES
[ ] Track:0, mimeType=audio/mpeg-L2, channels=2, sample_rate=48000,
    supported=NO_UNSUPPORTED_TYPE      <- 音频轨被判为不支持，画面照播，声音没有
```

所以这不是播放器 bug，是**源侧编码 + 设备解码能力**的组合问题；同一个频道的 HLS 线路
（AAC）是有声音的。

**修复（三层）**

1. **实测阶段记录音频编码**：`ChannelProbe.audioCodec()` 解析 TS 的 PMT `stream_type`
   （0x0F/0x11=AAC、0x03/0x04=MP2、0x81/0x87=AC-3、0x82/0x8A=DTS），裸 TS 前 32 KB 不含 PMT
   时补拉 256 KB 再判。结果随线路一起落盘 `cache/probe_cache_v4.json`。
2. **线路排序优先可解码音频**：`SourceRepository.dropDeadLines()` 按 `audioRank()` 排序，
   AAC/MP3 排最前、未知居中、MP2/AC-3/DTS 垫底，同名频道仍有全部备用线路。
3. **播放时兜底换线**：`PlayerManager` 在 `STATE_READY` 检查 `currentTracks`，有视频但
   没有一条「支持的音频轨」就回调 `onSilentLine()`，`MainActivity` 清掉该频道的线路偏好并
   自动切下一线路；全线路都不行时 OSD 提示「全部线路音频都无法解码（MP2/AC-3）」。
   OSD 线路标签也会直接标出「音频 MPEG-1 LayerⅡ 无解码器（无声）」。

**实测结果（OnePlus 7T Pro，v1.6.6）**

| 指标 | 数值 |
|---|---|
| 存活线路音频分布 | AAC 385 条 / MP2 174 条 / 未识别 180 条 |
| 有存活线路的频道 | 348 |
| 能选到可解码音频 | 333（CCTV-1、CCTV-2 等已真机验证出声） |
| 只剩 MP2（无声，OSD 提示） | 15：江苏卫视、山西卫视、宁夏卫视、新疆卫视、兵团卫视、三沙卫视、广东体育、睛彩篮球、睛彩广场舞、中国教育2台、早期教育、嘉佳卡通、华数动作影院、华数城市剧场、华数少儿动画 |

> 上面 15 个频道在 v1.7.0 已解决，见下一节。

### v1.7.0：内置 FFmpeg 软解，MP2 / AC-3 / DTS 全部可解

| 项 | 内容 |
|---|---|
| 依赖 | `org.jellyfin.media3:media3-ffmpeg-decoder:1.8.0+1`（预编译 AAR，含 arm64/armv7/x86/x86_64） |
| Media3 | 1.4.1 → 1.8.0（与上面 AAR 的编译版本对齐） |
| 渲染模式 | `DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON`：有硬解走硬解，没有才用 FFmpeg |
| 体积 | debug APK 15.3 MB（4 ABI 全带）；release 加 `abiFilters` 只留 arm64 约 6 MB |

实测（OnePlus 7T Pro）：

```
# MP2 线路（华数少儿动画，原来完全无声）
[X] Track:0, id=1/4352, mimeType=audio/mpeg-L2, channels=2, 48000, supported=YES
audioDecoderInitialized ... ffmpegLavc60.3.100-mp3     <- 软解启用
dumpsys media.audio_flinger -> 1 Tracks of which 1 are active

# AAC 线路（CCTV-1）
audioDecoderInitialized ... c2.android.aac.decoder      <- 仍走系统硬解，不吃 CPU
```

也就是说：AAC/MP3 继续用系统解码器（省电、延迟低），只有 MP2/AC-3/E-AC-3/DTS
这类本机没有解码器的才交给 FFmpeg。线路排序仍保持 AAC 优先，但 MP2 不再是「不可用」。

## 电视端适配（v1.7.1 起）

在 **海信 VIDAA 电视（MT9655 / Android 14 / 1920×1080 / arm64-v8a / leanback_only）**
上做的针对性适配与实测结论：

| 问题 | 处理 |
|---|---|
| 面板里按 ↑↓ 焦点逃逸到分组列、甚至把面板关掉 | 面板打开时 `dispatchKeyEvent` 自己接管方向键，UP/DOWN 在当前列内移动并边界钳制，不再依赖系统 focus search |
| 焦点框看不见（选中项是实色背景） | 选中态与焦点态拆成两套背景；列表项 `OnFocusChangeListener` 切换背景 |
| 遥控器滚不到频道面板深处 | PAGE UP/DOWN 一次跳 8 行；`scrollToPositionWithOffset` + 逐帧重试 `requestFocus`，防止目标行还没布局好导致焦点丢失 |
| 长按 OK 收藏会先切台（面板被收起） | 面板内 OK 改成记录按下时刻、抬起再执行：< 500ms 播放，≥ 500ms 收藏 |
| 频道名被截成「CCTV-2 …」 | 电视上面板宽度 430dp → 480dp，分组列 150dp → 172dp，行内序号/台标/星标占位一并收窄 |
| EPG 面板空白 | 见下条（xmltv 同名频道多 id） |
| 设置页进入后看不到焦点在哪 | 电视端进设置页先把焦点落到「添加订阅地址」按钮 |

### EPG 空白的真正原因

`epg.pw` 的 xmltv 里，同一个频道名会出现 **多个 channel id**：

```
545932  display-name="CCTV-1 综合"   节目 113 条
583631  display-name="CCTV1"         节目 0 条      <- 只有频道、没有任何 programme
```

原索引是「规范化名 → 单个 id」，HashMap 后写覆盖先写，正好落在没有节目的那个 id 上，
于是 `programmesFor()` 拿到了一个空列表 —— 缓存文件明明有 19368 条节目，界面却一条不显示。

修复：索引改成「规范化名 → 候选 id 列表」，按该 id 的节目条数降序排列；
查询时按候选顺序取第一个**过滤后非空**的节目列表。另外顺带：

- 网络拉取失败时回退到过期缓存（不再因为一次网络失败就整块空白）
- 面板空列表区分「节目单加载中…」/「该频道暂无节目单」，不再是一片黑
- 对已开播的节目按 OK，提示「该节目已开播，无法预约」

实测（电视遥控器，CCTV-1 综合）：面板正常列出 20:00 新闻30分 / 21:08 重器15/33（正在播放）
/ 21:56 重器16/33（未开始），按 OK 后标记为「已预约提醒」。

## v1.7.2：换台失效修复与键位重排

### 上下键 / 上下滑换不了台（真 bug）

```kotlin
// 旧代码：想找到第一个有线路的频道就停，但 return@repeat 只跳过一次迭代，
// 循环会一路跑满一整圈，最后 target 又被改回当前频道 → 被下面的判断 return 掉
repeat(flatChannels.size) {
    idx = (idx + offset).mod(flatChannels.size)
    if (flatChannels[idx].lines.isNotEmpty()) { target = idx; return@repeat }
}
if (target == curIdx) return   // ← 永远是这种情况
```

改成 `for (step in 1..size) { ...; break }`。电视遥控器 ↑↓ 与手机上下滑共用这一个函数，
所以两边同时失效、也同时修好。

### 键位重排

| 位置 | 旧 | 新 |
|---|---|---|
| 播放页 ← → | 呼出频道列表 | **换源**（上一/下一线路） |
| 播放页 菜单键 | 直达设置 | **呼出频道列表** |
| 播放页 OK | 呼出频道列表 | 不变 |
| 面板内 菜单键 | 设置 | 不变 |
| 手机左右滑 | 呼出频道列表 | **换源**（与电视一致） |

**再次调整（部分品牌遥控器兼容，2026-12-12）**：部分电视遥控器 OK 短按被系统占用/无抬起事件，
导致唤出失效。播放页唤出频道列表**统一改由菜单键**：菜单键 ACTION_DOWN 唤起，并对
「只有 ACTION_UP 到达应用」的品牌加抬键兜底（标志位防重复 + onResume 安全阀）；
**OK 短按不再唤出频道列表**（事件仍消费，避免误触）。长按 OK / INFO 呼出 EPG 不受影响。

**长按 EPG 判定治本（2026-12-12）**：原长按用 `repeatCount==2` 精确匹配，部分品牌遥控器
repeat 起始值不同/间隔过长/不产生 repeat，导致长按呼出 EPG 失效。改为**按住时长检测**——
按下即挂 500ms 定时器，按住到点自动开 EPG（主方案，不依赖 repeat 计数）；系统有 repeat 时
`repeatCount>=2` 立即触发（备方案，更快），两条路径用标志去重只开一次，抬键撤销定时器。

线路记忆：手动换源后立刻写入该频道的线路偏好；自动 failover 换线**不再**覆盖用户选择
（原来 `onPlaying` 无条件写偏好，自动换线一次就把用户选的源顶掉了）；偏好线路播放失败时
自动清掉这条记忆，下次进频道重新挑。

### 画面卡住

`onBuffering` 起 10 秒看护：已经起播过、又卡在缓冲超过 10 秒时，多线路频道自动换线，
单线路频道重载当前流；`onPlaying` / `onError` / 切台时撤销看护，避免误触发。

## 项目结构

```
app/src/main/java/com/qingying/tv/
├── App.kt                     # 应用入口
├── data/
│   ├── model/Models.kt        # 数据模型
│   ├── parser/M3UParser.kt    # m3u 解析（IPTV 扩展属性）
│   ├── parser/XmltvParser.kt  # XMLTV 节目单解析
│   └── repo/
│       ├── PrefsRepository.kt # DataStore 配置（订阅/收藏/开关）
│       ├── SourceRepository.kt# 源下载、合并、缓存、导入
│       └── EpgRepository.kt   # EPG 下载、索引、查询
├── player/PlayerManager.kt    # ExoPlayer 封装（超时/错误→换线+首帧埋点）
├── probe/ChannelProbe.kt      # 线路可用性探测
├── metrics/LiveMetrics.kt     # 结构化埋点（首帧/换源/卡顿分级恢复/断网）
├── reminder/                  # 预约提醒（AlarmManager + 通知 + 持久化）
└── ui/
    ├── MainActivity.kt        # 播放主界面（键位/OSD/面板）
    ├── SettingsActivity.kt    # 设置页
    └── Adapters.kt            # 列表适配器
```

## 设置项说明

| 开关 | 默认 | 说明 |
|---|---|---|
| 内置候选源 | 开 | 关闭后只用自定义订阅源 |
| 电子节目单 | 开 | 关闭后不加载 EPG |
| 播放失败自动换线路 | 开 | 自动 failover；关闭后仅重播当前线路 |
| 退到后台继续播放 | 关 | 默认后台暂停省资源；开启后退到桌面仍播（占用带宽/电量） |
| 仅允许 HTTPS 源 | 关 | 开启后过滤所有 http 源与线路；默认放行以支持 udpxy 等 http 源 |

明文流量策略见 `app/src/main/res/xml/network_security_config.xml`：
内置源全为 HTTPS，但用户订阅的 udpxy 组播等源多为 HTTP，故基础配置放行明文；
介意安全可在设置里开「仅允许 HTTPS 源」从源头过滤。

## 后续规划

- [x] 手机端适配（触摸手势、竖屏列表，v1.7.x 已实现）
- [x] 开机自启（设置页开关，默认关；BootReceiver + 后台启动限制通知兜底）
- [x] 台标自动补全（主库 + 备用库双源）
- [x] 频道源质量后台预检 + 自动优选（v1.6.4：真解码实测 + 缓存复用，见「低质源清理」）
- [x] 电视端遥控器适配（v1.7.1：自管焦点模型、长按收藏、EPG 别名索引，见「电视端适配」）
- [ ] WebDAV / 局域网同步配置
- [ ] udpxy 网关源（本地宽带 IPTV 组播转 HTTP，用来补杭州/宁波/温州/金华等无公网源的市台）

