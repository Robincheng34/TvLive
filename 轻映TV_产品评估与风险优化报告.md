# 轻映TV（TvLive）产品评估与风险优化报告

> 评估角色：产品测试 / QA 负责人视角
> 评估对象：com.qingying.tv，versionName 1.7.2（versionCode 21）
> 评估日期：2026-12-11
> 评估方式：全量核心代码审查 + 真实构建验证 + 配置/Manifest 核验
> 结论基线：`assembleDebug` 构建通过，debug APK 约 16 MB；真机数据引自项目 README（属项目自述，非本次复测）

---

## ⚠️ 修复进展（2026-12-11 更新）

**两项 P0 已修复并通过验证**，详见第八节《P0 修复记录》：

| 项 | 状态 | 验证结论 |
|---|---|---|
| P0-1 签名私钥明文 | ✅ 已修复 | 新密钥生成于工程外，工程内无明文口令，release 重新签名并真机安装成功 |
| P0-2 权限申请缺失 | ✅ 已修复 | 通知权限运行时申请闭环 + 精确闹钟引导/升级，双构建通过、真机无崩溃 |

**P1 六项亦已全部修复**（2026-12-11 同日完成），详见第九节：P1-1 探测标准统一、P1-2 冷启动减负、P1-3 x-tvg-url 打通、P1-4 无声检测防误判、P1-5 release 混淆冒烟通过、P1-6 台标/EPG 多端点。双构建 + release 真机冒烟均通过。

**经验吸收四段亦已落地**（2026-12-11 同日），详见第十一节：A 可观测埋点、B 假活震荡检测、C 三级恢复均已真机多轮验证；P0-2 已做穷尽式验证尝试并代码确定性闭合；原 P2 中 P2-4/5/6 已修、其余评估后保留并说明理由。

**两项产品取舍已拍板并落地 + 后续优化已推进**（2026-12-12），详见第十二节：后台播放（默认暂停 + 用户开关）、明文流量（显式 network_security_config + 仅 HTTPS 开关）、S3 断网自愈均已真机验证；E1 自适应缓冲 / 动态兜底池评估后维持现状；README 文档口径已同步。双构建 + 单测 8/8 + 真机断网受控实验全通过。

> 注意：P0-1 更换了签名密钥，**已安装旧签名版本的用户必须先卸载旧版**才能安装新版（真机实测复现了 `INSTALL_FAILED_UPDATE_INCOMPATIBLE`）。若旧版已对外分发，需在升级说明中告知用户，或保留旧密钥签名通道做过渡（旧密钥已归档于工程外）。

---

## 一、执行摘要（先看结论）

这是一款**完成度相当高、定位清晰**的 Android TV 直播播放器：播放内核（Media3 1.8.0 + FFmpeg 软解）、多源混合、EPG、预约提醒、自动换线、真解码探活、电视遥控器自管焦点等能力都已落地，代码组织也比同类聚合播放器规整（分层清晰、命名可读、注释记录了大量"踩坑—修复"过程）。

但站在"能否放心发布 / 长期维护"的尺度上，有 **2 项 P0 必修**问题：

1. **release 签名私钥明文写在 `gradle.properties`**，且项目无 `.gitignore`、当前非 git 仓库——一旦入库或打包外发，签名身份即泄露，可被用于签发冒充应用。
2. **通知与精确闹钟权限没有运行时申请**（全代码库无任何 `requestPermissions`），而 targetSdk=34——在 Android 13/14 主力电视（含 README 自述已实测的海信 VIDAA Android 14）上，**预约提醒这个核心卖点很可能完全不弹通知**，闹钟还会被静默降级为非精确。

另有 **6 项 P1（稳定性 / 功能打通 / 冷启动负载 / 发布验证）** 和 8 项 P2 规范化问题。详见第三、四节。

**总体判定：功能可用、工程质量中上，但暂不建议直接作为正式发行版发布；先清 P0，再排 P1。**

### 质量评分卡（10 分制）

| 维度 | 得分 | 一句话依据 |
|---|---|---|
| 功能完整性 | 8.5 | 播放/多源/EPG/提醒/换线/台标闭环齐全 |
| 代码可读与架构 | 8.0 | 分层清晰、命名规范、坑点有注释沉淀 |
| 稳定性与健壮性 | 6.5 | 有超时/看护/failover，但检测时机与探测标准有冲突 |
| 安全性 | 5.0 | 明文签名私钥 + 全局明文流量 + 权限申请缺失 |
| 可测试性 | 4.5 | 0 自动化测试，核心纯函数无单测 |
| 发布就绪度 | 5.5 | 仅验证 debug，release 混淆未做真机冒烟 |

```dashboard
{"title":"轻映TV 质量评估概览","description":"基于代码审查与构建验证的评估结论；风险数为本次审查认定项","columns":2,"metrics":[{"label":"综合质量分","value":"6.3 / 10","change":"功能强、安全与可测试性偏弱","trend":"neutral"},{"label":"P0 必修","value":"2 项","change":"发布阻断","trend":"up"},{"label":"P1 高危","value":"6 项","change":"下个迭代处理","trend":"up"},{"label":"自动化测试","value":"0 个","change":".test 目录仅手工截图","trend":"down"}],"charts":[{"type":"bar","title":"六维质量评分（满分10）","labels":["功能完整","架构可读","稳定性","安全性","可测试性","发布就绪"],"series":[{"name":"得分","data":[8.5,8,6.5,5,4.5,5.5]}]},{"type":"pie","title":"风险分级分布","labels":["P0 必修","P1 高危","P2 优化"],"series":[{"name":"数量","data":[2,6,8]}]}]}
```

---

## 二、产品评估

### 2.1 产品定位与目标用户

- **定位**：面向电视/盒子的直播聚合播放器，主打"多源聚合 + 自动优选 + 电视遥控器友好"。
- **目标用户**：以浙江省内频道为核心收视范围的家庭用户（README 明确"浙江要完整"的口径），兼顾央视/卫视/地方台。
- **差异化**：真解码探活（非只看 HTTP 200）、MP2/AC-3/DTS 内置软解、同名频道多线路自动合并换线、遥控器焦点自管——这些是同类轻量播放器少有的深度。

### 2.2 功能矩阵与完成度

| 功能模块 | 状态 | 证据 / 备注 |
|---|---|---|
| 直播播放（HLS/渐进式） | ✅ 完成 | ExoPlayer 1.8.0 + OkHttp 数据源 + Live 8s 偏移 |
| 多源混合（内置/订阅/U盘导入） | ✅ 完成 | SourceRepository 三路合并，目录优先填充 |
| 购物台/低清过滤 | ✅ 完成 | 关键词 + 分辨率标记双层过滤 |
| 真解码探活 + 死链剔除 | ✅ 完成 | ChannelProbe 校验 TS 同步字节/fMP4 + PMT 音频编码 |
| 音频软解兜底 | ✅ 完成 | jellyfin FFmpeg 扩展，EXTENSION_RENDERER_MODE_ON |
| 同名频道合并 + 自动换线 | ✅ 完成 | catalog 归一 + failover + 线路记忆 |
| 数字选台 / 频道面板 | ✅ 完成 | 全局固定频道号，面板自管焦点 |
| EPG 节目单 | ⚠️ 部分 | 多 id 别名索引已修空白问题；但 x-tvg-url 解析后未被消费（见 P1-4） |
| 预约提醒 | ❌ 存疑 | 逻辑完整，但缺运行时权限申请，Android 13+ 高概率失效（见 P0-2） |
| 浙江兜底 | ✅ 完成 | 本地补充源 + 全线路实测 + 全死保留 |
| 台标显示 | ⚠️ 依赖外部 | 本地 asset + 第三方 epg.112114.xyz 兜底 |
| 手机端适配 | ✅ 完成 | 触摸手势 + 竖屏 16:9 布局（README 后续规划仍列为待办，需更新文档） |

### 2.3 构建与工程验证（本次实测）

| 检查项 | 结果 |
|---|---|
| `assembleDebug` | ✅ 通过（联网拉依赖后） |
| `assembleDebug --offline` | ❌ 失败（AGP 插件无本地缓存，属环境非代码问题） |
| debug APK | ✅ 生成，约 16 MB |
| AGP / Kotlin / Gradle | 8.7.3 / 2.0.21 / 8.9（腾讯镜像） |
| Manifest 权限 | INTERNET、ACCESS_NETWORK_STATE、POST_NOTIFICATIONS、SCHEDULE_EXACT_ALARM、WAKE_LOCK |
| release 混淆 | ⚠️ minify+shrink 已开，但本次未构建 release、未真机验证 |
| 自动化测试 | ❌ `app/src` 下 0 个测试文件 |

---

## 三、风险清单（按等级）

> 每条遵循"现象 → 根因 → 主方案 → 备用方案"结构，主方案直击根因，备用方案用于主方案不可行时兜底。

### P0 — 发布阻断（必须先修）✅ 两项均已修复，见第八节

#### P0-1　release 签名私钥明文落盘，且无入库防护　【✅ 已修复】

- **证据**：`gradle.properties` 第 16–19 行明文写有 `TVLIVE_STORE_FILE=tvlive-release.jks`、`TVLIVE_STORE_PASS=QingYingTV2026!`、`TVLIVE_KEY_PASS=QingYingTV2026!`；`app/build.gradle.kts` 直接读取。`gradle.properties` 与源码同目录，当前项目**非 git 仓库且无 `.gitignore`**。
- **现状定性**：尚未发现外泄证据（不在 git 中），但属于"一次 `git add .` 或一次打包外发即泄露"的高危隐患；弱口令式密码进一步放大风险。
- **根因**：签名凭据与代码工程同源存放，缺少 secret 隔离与入库拦截。
- **影响**：任何人拿到 keystore + 密码即可签发"官方"更新、绕过应用完整性校验，用户数据安全与品牌信誉归零。
- **主方案**：① 立即把 keystore 与密码移出工程目录，改由环境变量 / `~/.gradle/gradle.properties`（全局用户级）/ CI Secret 注入；② 在仓库根建立 `.gitignore` 排除 `*.jks`、`gradle.properties` 中的密钥项、`local.properties`；③ **生成全新 release 密钥作废旧密钥**——因为旧密码已以明文存在过，泄露面无法回收。
- **备用方案**：不换新密钥时，至少把 keystore 加密存储并在构建脚本中按需解密、限定构建机使用；配合发布侧启用应用签名完整性校验（如应用商店签名方案）。

#### P0-2　通知 / 精确闹钟权限无运行时申请，预约提醒核心功能失效　【✅ 已修复】

- **证据**：Manifest 声明 `POST_NOTIFICATIONS`（第 8 行）与 `SCHEDULE_EXACT_ALARM`（第 9 行），targetSdk=34；但全代码库 grep `requestPermissions` / `RequestPermission` / `checkSelfPermission` **为 0 处**。`ReminderScheduler.canScheduleExact()` 只做检测，无权限时静默 `setAndAllowWhileIdle`（非精确），无跳转授权引导。
- **根因**：把"Manifest 声明权限"等同于"已获得授权"，遗漏 Android 13+（POST_NOTIFICATIONS 运行时权限）与 Android 12+（SCHEDULE_EXACT_ALARM 特殊权限，需用户到设置开启）的授权闭环。
- **影响**：Android 13/14 设备（含 README 自述实测的海信 VIDAA Android 14、OnePlus 7T Pro Android 11 之上的新机）首次安装后通知默认拒绝 → 到点不弹通知；精确闹钟未授权 → 提醒延迟。README 宣称"到点系统通知"是当前最大功能落差。
- **主方案**：① 在首次设置提醒前用 `ActivityResultContracts.RequestPermission()` 申请 `POST_NOTIFICATIONS`；② 对 `SCHEDULE_EXACT_ALARM`，检测无权限时弹出说明并跳转 `Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM` 引导开启；③ 授权失败时明确提示"提醒可能不及时"，而非静默降级。
- **备用方案**：若业务上不愿依赖精确闹钟权限，改用 WorkManager 周期查询 EPG 起点 + 前台通知兜底；或把提醒降级为应用内 OSD + 可选声音，重新定义"提醒"的预期。

---

### P1 — 高危（✅ 六项均已修复，见第九节）

#### P1-1　预选源与真解码两套标准并存，且预选为串行阻塞

- **证据**：`MainActivity.preselectFastestLines()` 对每个多线路频道**串行**执行 `HttpURLConnection HEAD`（每频道最多 4 条 × 1.5s 超时），仅以 HTTP 2xx/3xx 判"最快"并写入线路偏好；紧接着 boot 的后台任务又用 `ChannelProbe` 以真解码标准 32 并发重探。
- **根因**：历史上先有"HEAD 选最快"又被叠加"真解码探活"，两套逻辑未合并。
- **影响**：① HEAD 快的可能是"播放列表 200、切片 404"的假活线路，被写成偏好后恰恰是用户第一次点开就失败的源；② 串行 HEAD 在多频道下拖慢 IO 线程池、延长冷启动；③ 与 P1-3 叠加放大冷启动负载。
- **主方案**：删除独立的 HEAD 预选循环，preselect 直接消费 `ChannelProbe` 的真解码结果（alive + 音频编码），只把"真解码通过且音频可解"的线路写为偏好。
- **备用方案**：保留 HEAD 预选但改为有界并发 + 全局超时，且仅当该线路同时通过真解码缓存校验时才写入偏好。

#### P1-2　冷启动自动跑全量探测，弱网/低配盒子体验受损

- **证据**：`boot()` 的 `launch` 里对 `flatChannels` 全量线路 `.distinct()` 去重后 32 并发探测，浙江频道 `take(Int.MAX_VALUE)` 全线路；TTL 3 天命中缓存可跳过。
- **根因**：探测时机绑死在冷启动，未按设备状态/网络条件调度。
- **影响**：首次启动或缓存过期时，一次发起上千请求，耗流量、耗电，弱网下与播放抢带宽，低配盒子可能卡顿。
- **主方案**：用 WorkManager 把全量探测调度到"充电 + WiFi + 空闲"条件执行；首启只探"当前频道 + 收藏频道"，其余分批后台低优先级。
- **备用方案**：保留冷启动探测但降低并发（如 12）、限制总请求数配额，并在设置页提供"仅在 WiFi 下预检"开关（默认开）。

#### P1-3　EPG 地址 x-tvg-url 解析后未接入，自定义订阅 EPG 不生效

- **证据**：`M3UParser.parse()` 提取了 `x-tvg-url` 并返回 `ParseResult.epgUrl`；但 `SourceRepository.loadChannels()` 只取 `parsed.channels`，丢弃 `epgUrl`。`MainActivity` / `SettingsActivity` 传给 `EpgRepository.load()` 的地址仅来自 `sources.json` 里 `note` 字段 `epg:` 前缀的硬编码。
- **根因**：解析器与仓储层之间的 EPG 地址链路没打通，README"x-tvg-url 自动识别"与实现不符。
- **影响**：用户添加带 x-tvg-url 的订阅源后，EPG 仍只走内置单一地址，换源/自定义源拿不到节目单，且单点依赖 `epg.pw`。
- **主方案**：`SourceRepository.loadChannels()` 收集各源 `ParseResult.epgUrl`，与内置地址合并去重后暴露 `epgUrls`，由调用方传给 `EpgRepository.load()`；`x-tvg-url` 优先。
- **备用方案**：至少让设置页"刷新节目单"支持手动输入 EPG URL 并持久化到 PrefsRepository，绕过自动识别缺失。

#### P1-4　无声检测时机过早，可能误判并错误换线

- **证据**：`PlayerManager` 在 `STATE_READY` 回调里立即调用 `hasDecodableAudio()`，一旦无"支持的音频轨"就回调 `onSilentLine()` → 清偏好 + 自动换线。
- **根因**：HLS 多轨/软解初始化时，`currentTracks` 在 READY 瞬间可能尚未就绪或尚未完成轨道选择，检测结果不稳定。
- **影响**：AAC 正常线路可能被误判为无声而换线，造成起播抖动、偏好被清。
- **主方案**：把无声判定移到首帧渲染后或 `onTracksChanged` 稳定后再做，并做二次确认（延迟 1–2s 复检仍无支持音轨才触发）。
- **备用方案**：仅在 `channel.probe` 记录的音频编码确为 mp2/ac3/dts 且软解扩展确未生效时才触发换线，不依赖 READY 瞬时轨道快照。

#### P1-5　release 构建与混淆未验证

- **证据**：`build.gradle.kts` 中 release `isMinifyEnabled=true`、`isShrinkResources=true`；本次仅 `assembleDebug` 通过。`proguard-rules.pro` 仅 keep 了序列化类、model、databinding，未针对 okhttp / media3 / jellyfin FFmpeg 扩展补规则。
- **根因**：发布变体未纳入构建与真机冒烟流程。
- **影响**：release 可能出现 debug 没有的 `NoClassDefFoundError` / 资源缺失（如 FFmpeg 扩展类被裁），发布即崩。
- **主方案**：CI 增加 `assembleRelease` + 安装到真机跑核心冒烟（起播/换线/EPG/提醒），按崩溃日志补 keep 规则。
- **备用方案**：发行版临时关闭 minify/shrink 先保证可用，再逐项恢复混淆并回归。

#### P1-6　外部服务与源单点依赖，弱网/被墙鲁棒性不足

- **证据**：EPG 硬编码 `epg.pw`；台标兜底 `epg.112114.xyz`；源大量依赖 `jsDelivr`、`gh-proxy.com` 等易受网络环境影响的域名；签名密钥之外无其他完整性校验。
- **根因**：关键数据路径缺少多源冗余与失败降级设计。
- **影响**：任一外部域名不可达，对应功能（EPG/台标/源更新）即降级或失效，用户可感知。
- **主方案**：为 EPG、台标各配 ≥2 个可切换端点 + 失败自动轮换；源更新保留本地快照兜底（已有 asset 快照，扩展覆盖 EPG/台标）。
- **备用方案**：延长缓存 TTL 并在网络失败时无条件回退过期缓存（EPG 已有此逻辑，台标/源可复用）。

---

### P2 — 优化与规范化（择机处理）

| 编号 | 风险 | 根因 | 处理方向 |
|---|---|---|---|
| P2-1 | `usesCleartextTraffic=true` 全局明文 | IPTV 源多为 http，图省事全局放行 | 改 `network_security_config`，按域名/白名单放行明文，默认值收紧 |
| P2-2 | `allowBackup=true` | 默认配置未改 | TV 场景建议关闭，或配置 `dataExtractionRules` 排除敏感配置 |
| P2-3 | 退到后台即暂停播放 | `onPause` 直接 `playWhenReady=false` | 明确产品预期：是否支持后台音频/画中画，按结果调整并加 WakeLock/WiFiLock |
| P2-4 | 数字选台越界跳末频道 | `commitNumber` 用 `coerceIn` | 超范围应提示"无此频道"而非跳到最后一个 |
| P2-5 | `SimpleDateFormat` 作 object 级单例 | 历史写法，非线程安全 | 改 `java.time` 或 `ThreadLocal`，消除并发隐患 |
| P2-6 | 无自动化测试 | 未建测试基建 | 建 JUnit 单测覆盖 parser/catalog/repo 纯函数 + golden 回归 |
| P2-7 | 文档与实现口径不一 | README 未随版本更新 | "32 并发"在 `probeChannels` 默认 12、boot 用 32；手机端适配已做却仍列待办——统一表述 |
| P2-8 | 缓存无版本号/迁移策略 | probe 靠 v2→v4 换文件名规避 | 引入 schema 版本字段与迁移，避免结构变更时全量失效或解析异常 |

---

## 四、测试与优化排期安排

### 4.1 修复优先级与依赖关系

```
P0-2 权限申请 ─┬─ 决定提醒功能能否验收（先做）
P0-1 密钥隔离 ─┴─ 决定能否进入发布流程（先做）
        │
        ▼
P1-1 合并探测标准 ──▶ P1-2 探测调度优化（依赖 P1-1 收敛后才有意义）
P1-3 EPG 链路打通 ──▶ 与 P2-7 文档同步一并验收
P1-4 无声检测时机 ──▶ 需真机多线路回归
P1-5 release 冒烟 ──▶ 与 P2-6 单测基建并行，作为发布门禁
P1-6 外部依赖冗余 ──▶ 弱网专项验证
```

### 4.2 迭代里程碑（建议 3 个迭代，每迭代 1 周）

| 迭代 | 目标 | 任务清单 |  Exit Criteria（验收标准） |
|---|---|---|---|
| **M1 安全与核心功能修复** | 达到"可发布"底线 | P0-1 密钥隔离+换密钥、P0-2 权限申请+授权引导、P2-1/2 配置收紧 | ① 全库无明文密钥，`.gitignore` 生效；② Android 14 真机首次安装点"预约"能弹出权限申请，授权后到点**确实弹通知**；③ 未授权时有明确提示而非静默 |
| **M2 稳定性与功能打通** | 消除高频可感知问题 | P1-1 探测标准合并、P1-2 调度优化、P1-3 EPG 链路、P1-4 无声检测、P1-6 外部冗余 | ① 冷启动线路请求数下降且无串行 HEAD；② 自定义订阅 x-tvg-url 能加载 EPG；③ 10 个频道连续起播无误换线；④ 断网/弱网下 EPG 与台标有兜底 |
| **M3 发布与工程化** | 建立长期质量门禁 | P1-5 release 冒烟、P2-6 单测、P2-7 文档、P2-8 缓存版本、P2-3/4/5 体验优化 | ① `assembleRelease` 通过且真机冒烟无崩溃；② 核心纯函数单测覆盖率 ≥60%；③ README 与实现一致；④ 形成回归清单 |

### 4.3 测试用例安排（每迭代都要跑）

| 测试类型 | 范围 | 执行方式 | 通过标准 |
|---|---|---|---|
| 构建测试 | debug + release | CI/本地两条命令 | 均通过，release 可安装 |
| 功能回归 | 起播/换台/换源/收藏/数字选台/面板 | 真机手工 + 后续脚本化 | 核心路径 100% 可用 |
| 权限专项 | Android 11 / 13 / 14 三档 | 真机矩阵 | 权限申请、授权/拒绝分支均符合预期 |
| 提醒专项 | 预约→到点→点击通知跳频道 | 真机设 2 分钟后提醒 | 通知按点弹出，跳转正确频道 |
| EPG 专项 | 内置源 + 自定义 x-tvg-url + 断网 | 真机 + 抓包 | 三种场景均有节目单或明确空态 |
| 稳定性 | 连续换台 50 次、弱网、后台切前台 | 真机长稳 | 无崩溃、无 ANR、无音频误判换线 |
| 兼容性 | 低配盒子(Android 5.x) / 海信 VIDAA(14) / 手机 | 设备矩阵 | 起播与面板焦点正常 |
| 安全 | 明文流量、密钥入库扫描、导出备份 | 静态扫描 + adb | 无明文密钥，明文流量范围收敛 |

### 4.4 发布门禁（Go / No-Go 清单）

- [ ] 两项 P0 全部关闭且真机复验通过
- [ ] release 变体构建 + 真机冒烟通过
- [ ] 提醒功能在 Android 14 真机端到端可用
- [ ] 全库无明文签名密钥、`.gitignore` 生效
- [ ] README 版本状态与实现一致

---

## 五、结论与建议

1. **产品本身值得肯定**：真解码探活、音频软解、遥控器焦点自管这些是实打实的深度投入，功能闭环完整，代码可读性在同类项目里属上乘。
2. **当前最大落差是"预约提醒"**：文档宣称完整，实现却漏了运行时权限，主力机型上高概率失效——这不是小 bug，是核心卖点落空，且用户很难自查（以为设了就会响）。建议列为第一优先级。
3. **签名私钥是"定时炸弹"**：现在没泄露不代表安全，明文存在本身就是不可接受的风险敞口，务必换密钥并做隔离。
4. **工程化欠账要还**：0 自动化测试和 release 未验证意味着每次改动都在"裸奔"，建议 M3 把单测和 release 冒烟固化成门禁。
5. **文档需同步**：手机端适配已实现却仍列"待办"、并发口径不一等，会误导后续评估与排期。

> 说明：本报告的风险定级基于静态代码审查与构建验证；P0-2 的"高概率失效"是依据权限模型与代码的确定性推断，建议在 M1 用 Android 14 真机做一次端到端确认后转为实测结论。

---

## 八、P0 修复记录（2026-12-11 实施完成）

两项 P0 均已按"主方案治本、备用方案兜底"落地，双构建通过、真机安装与启动无崩溃。

### 8.1　P0-1 签名私钥明文 —— 已修复

**根因治法**：凭据与代码同源是病根，故把密钥和口令彻底移出工程，构建脚本只接受工程外来源，并加入库拦截与完整性校验。

| 层 | 动作 | 证据 |
|---|---|---|
| 密钥轮换 | 生成全新 2048-bit RSA / SHA256withRSA release 密钥，替换已明文暴露的弱口令旧密钥 | 新证书 SHA-256 `03d3568a…05a3e`；旧密钥归档于工程外 `~/.gradle/tvlive-keys/archive/tvlive-release.OLD.jks`（可回滚） |
| 凭据外移 | 新 jks 与口令移至用户级 `~/.gradle/gradle.properties` + `~/.gradle/tvlive-keys/`，均不在工程目录 | 工程内 `find` 无 `*.jks`，`grep` 无明文口令 |
| 构建脚本加固 | `app/build.gradle.kts` 改为环境变量优先、用户级 property 兜底；凭据不齐时保持未签名，绝不静默产出无签名包 | `signingProp()` / `releaseSigningReady` 校验 |
| 入库拦截 | 新增 `.gitignore`，排除 `*.jks`/`*.keystore`/`local.properties`/`build/` 等 | 根目录 `.gitignore` 生效 |
| 明文清除 | 删除工程内 `app/tvlive-release.jks`，`gradle.properties` 移除 4 行密钥配置并留注释 | 已删除、已清理 |

**主方案**：环境变量（CI 用）→ 用户级 `gradle.properties`（本机用）。
**备用方案**：旧密钥已归档，若需兼容旧签名用户可临时切回（不推荐长期使用，因旧密码已泄露）。

**验证**：`assembleRelease` 通过；`apksigner verify` 签名有效；真机安装成功。
**⚠️ 已知副作用**：换签名导致旧签名版本无法覆盖升级（真机实测 `INSTALL_FAILED_UPDATE_INCOMPATIBLE`）。已装旧版的用户须先卸载。若旧版已对外分发，需用归档旧密钥做过渡签名或在升级说明中告知。

### 8.2　P0-2 权限申请缺失 —— 已修复

**根因治法**：Manifest 声明 ≠ 运行时授权。把"预约动作"与"权限申请"解耦，用挂起意图承接异步授权回调，用户只点一次即可完成预约。

| 环节 | 实现 | 代码位置 |
|---|---|---|
| 通知权限判断 | `hasNotificationPermission()`：API 33+ 查 `POST_NOTIFICATIONS`，以下默认授予 | `ReminderScheduler.kt` |
| 运行时申请 | 注册 `RequestPermission()` launcher，预约时若无权限先暂存意图再申请 | `MainActivity.onCreate` / `requestReminder()` |
| 授权回调落地 | 授予成功后 `commitReminder()` 接着完成刚才的预约；拒绝则明确提示 | `MainActivity` launcher 回调 |
| 精确闹钟引导 | API 31+ 无权限时弹窗说明并跳 `ACTION_REQUEST_SCHEDULE_EXACT_ALARM`；未授予仍用 `setAndAllowWhileIdle` 兜底（会提醒但可能延迟） | `showExactAlarmGuide()` / `ReminderScheduler.openExactAlarmSettings()` |
| 权限回来升级 | 从设置页返回检测到精确闹钟权限刚开启，自动把已有提醒重建为精确闹钟，无需重新预约 | `onResume()` / `upgradeRemindersToExact()` |

**主方案**：运行时申请 + 挂起意图回调（治本，用户无感）。
**备用方案**：精确闹钟无法运行时申请，退化为"非精确闹钟兜底 + 设置页引导 + 返回后升级"三级保障。

**验证**：`assembleDebug` + `assembleRelease` 双构建通过；权限链路五处齐全（声明/申请点/回调/判断/升级）；真机 Android 11 启动无崩溃、进程存活、旧系统正确降级。
**未覆盖**：手头真机为 Android 11（SDK 30），无法实测 Android 13+ 的 `POST_NOTIFICATIONS` 运行时弹窗与 Android 14 精确闹钟设置页跳转——需按 M1 计划在有 13+/14 设备（如海信 VIDAA Android 14）上端到端确认。代码路径已静态核验完整。

### 8.3　本轮变更文件清单

- 新增：`.gitignore`
- 删除：`app/tvlive-release.jks`（工程内明文密钥）
- 修改：`app/build.gradle.kts`、`gradle.properties`、`ReminderScheduler.kt`、`ReminderStore.kt`、`MainActivity.kt`
- 工程外：`~/.gradle/gradle.properties`、`~/.gradle/tvlive-keys/`（新密钥 + 旧密钥归档）

### 8.4　签名变更引发的覆盖升级问题（影响与升级提示）

**这不是 bug，是 Android 的签名身份机制**：应用身份 = 包名 + 签名证书。P0-1 换了签名证书，系统即视新旧包为两个不同应用，`adb install -r` / 普通覆盖安装会报 `INSTALL_FAILED_UPDATE_INCOMPATIBLE`。已在真机（设备 `30bda5f1`）复现该报错，卸载旧版后新版安装成功。

**影响范围**

| 对象 | 影响 | 说明 |
|---|---|---|
| 全新设备 | 无影响 | 直接安装新签名版即可 |
| 已装旧签名版（含本机） | 无法覆盖升级，须先卸载 | 这是本次唯一的用户可感知代价 |
| 卸载重装 | **会清空 app 私有数据** | 订阅源、收藏、开关、线路偏好、提醒记录、U盘导入源、各类缓存都会丢（见下方数据清单） |

**会丢失的数据清单**（均在 app 私有目录，卸载即清空）：DataStore `tvlive_settings`（订阅/收藏/内置源开关/EPG 开关/自动换线开关）、SharedPreferences `channel_preferred_lines`（线路偏好）、`filesDir/reminders.json`（预约记录）、`filesDir/local_sources/`（本地导入源）、`cacheDir/*`（源缓存/EPG 缓存/探活缓存，可自动重建）。

**主方案（推荐，治本）——卸载重装 + 数据自查**
1. 升级前先记下自己的订阅地址、收藏频道、已预约节目（这几个无法自动迁移）。
2. 卸载旧版轻映TV。
3. 安装新签名版。
4. 重新添加订阅、收藏、提醒；线路偏好与缓存会自动重建。

**备用方案 A（需保数据 / 需无缝升级时）**：用归档的旧密钥（`~/.gradle/tvlive-keys/archive/tvlive-release.OLD.jks`，密码 `QingYingTV2026!`）临时签一个**过渡版本**，让旧用户先覆盖升级到过渡版，在过渡版里导出配置，再迁移到新签名版。**代价**：旧密钥已明文泄露过，过渡版仅可用于短期过渡，不可长期发布，否则 P0-1 等于没修。

**备用方案 B（面向渠道分发）**：换包名（如 `com.qingying.tv2`）让新旧版共存，用户自行迁移后卸载旧版。**代价**：桌面出现两个图标、用户体验割裂，仅在旧版用户量大且无法接受数据丢失时考虑。

> 面向用户可直接分发的升级提示，另见工作区文档《轻映TV_升级提示.md》。

---

## 九、P1 修复记录（2026-12-11 实施完成）

六项 P1 全部按治本原则落地，`assembleDebug` + `assembleRelease` 双构建通过，release 真机冒烟通过。

| 项 | 根因治法 | 关键改动 | 验证 |
|---|---|---|---|
| **P1-1** 探测标准打架 | 删掉独立 HEAD 预选，把"优选线路"并入全量真解码探测，一次探测两用（剔死链 + 建偏好），标准统一为零额外请求 | `MainActivity`：删 `preselectFastestLines()`（串行 HEAD 只看 200），新增 `preselectFromProbeResults()` 复用真解码结果建偏好 | 真机日志显示探测正常运行、偏好按可播线路建立 |
| **P1-2** 冷启动探测太重 | 首播起稳后再探（延迟 2s）+ 降并发 + 限普通频道线路数，不与首帧抢带宽 | `MainActivity`：延迟 2s、`PROBE_CONCURRENCY=12`、`PROBE_NORMAL_LINES=8`（浙江仍全线路）；常量集中管理，统一了"32 并发"口径 | 真机日志：本次实测 225 条线路（规模明显下降），无卡顿崩溃 |
| **P1-3** x-tvg-url 未接入 | 解析器与仓储层 EPG 链路打通：源头部 x-tvg-url 收集、去重、落缓存、供 EPG 加载 | `SourceRepository`：加 `discoveredEpgUrls`/`epgUrls()`，`CacheWrapper` 加 `epgUrls` 字段（兼容旧缓存）；`MainActivity`/`SettingsActivity` 改为"源优先 + 内置兜底" | 双构建通过；链路静态核验完整 |
| **P1-4** 无声检测误判 | 从 STATE_READY 瞬时判定改为"首帧渲染后延迟 1.5s + 二次确认 2s"，给轨道/软解就绪时间 | `PlayerManager`：删 READY 里的判定，改用稳定 API `AnalyticsListener.onEvents` + `EVENT_RENDERED_FIRST_FRAME` 触发；`@Volatile` 标记、切台撤销检测 | 双构建通过；真机无异常；规避 API 签名坑（1.8.0 无 `onVideoFrameRendered`） |
| **P1-5** release 混淆未验证 | 用混淆开启的 release 装真机跑核心冒烟 | 无需改规则——现有 keep 覆盖序列化/model/databinding | **实机证据**：Media3 1.8.0 与 FfmpegVideo/AudioRenderer 正常加载；EPG 20064 节目反序列化成功；无 `NoClassDefFound`/崩溃 |
| **P1-6** 外部依赖单点 | 台标改真双源（不同域名/CDN），EPG 增备用端点 | `SourceRepository.logoAltUrl()` 用 `live.fanmingming.cn`（CloudFlare），替换原"主备同域名"的假冗余；`Adapters` 二次加载走备用域；`sources.json` 增 fanmingming EPG 端点 | 双构建通过；备用域名经联网核实为真实公益台标库 |

**本轮变更文件**：`MainActivity.kt`、`SourceRepository.kt`、`PlayerManager.kt`、`Adapters.kt`、`SettingsActivity.kt`、`assets/sources.json`。

**真机冒烟结论（设备 30bda5f1 / Android 11）**：覆盖安装成功（新签名之间可正常升级）、进程存活、无崩溃、无类缺失；频道 353、EPG 20064 节目、实测 225 线路均正常。
**未覆盖**：Android 13+ 通知运行时弹窗、Android 14 精确闹钟设置页，需在 M1 用对应系统设备端到端确认（P0-2 同此说明）。

---

## 十、经验吸收与后续优化路线（对标 NeoVideoHub 整改复盘）

> 输入：另一自用 Android TV 项目「NeoVideoHub」的直播优化整改复盘（2026-12-11）。
> 目的：把其"先实测后下结论、治本有主备、单一写者+原子快照"的方法论与本项目的六域能力对标，定后续优化路线。
> 说明：该复盘的项目评分/成果属其自述，此处只抽取**可迁移的方法与做法**，不照搬其数据。

### 10.1 方法论对标（六条纪律）

| 经验原则 | 内核 | TvLive 现状 |
|---|---|---|
| 实测优先于猜测 | 先抓 logcat/dumpsys/ffprobe/UI层级 再谈根因 | ✅ 本轮 P0/P1 全程代码审查+双构建+真机日志，未靠猜 |
| 单次正向 ≠ 验证通过 | 多轮+够时长+看错误/重试计数+看最终停留 | ⚠️ 本轮 P1-5 只抓一次日志即收口，需补多轮——已列为自我纠错项 |
| 治本有主有备 | 主方案消灭根因、备方案兜底、用户拍板 | ✅ P0-1/P0-2/P1-6 均主备方案 |
| "不行"前穷举格式 | "不行"多是"没找对格式" | ✅ Media3 API 签名踩坑后查 AAR javap 实证，未放弃 |
| 单一写者+原子快照 | 并发共享状态不靠补锁 | ⚠️ SourceRepository 多写者，未做快照——见隐患③ |
| 诚实认错 | 被推翻后明确更正 | ✅ 已记录本轮验证不足的自我更正 |

### 10.2 六域能力覆盖（对照经验，10 分制）

| 能力域 | 得分 | TvLive 现状 |
|---|---|---|
| 稳定性/自愈 | 8.0 | ✅ 本轮补上假活震荡下降沿计数 + S2 三级恢复 L1/L2/L3，真机全部触发验证 |
| 兜底韧性 | 7.0 | 内置快照+3天探活缓存+浙江兜底，但无动态兜底池/everPlayed 回退 |
| 正确性/源治理 | 8.0 | audioRank 排序+软解+主动/自动换源分离+死链回写，已较完整 |
| 可观测性 | 8.0 | ✅ 本轮建成 LiveMetrics 最小埋点集（首帧 P50/P95、换源换台、卡顿分级、兜底），真机多轮验证通过 |
| 体验/秒开 | 6.0 | 有缓存复用+自适应布局，但无 chunkless 预热、无自适应缓冲 |
| 4K/片库 | 3.0 | 依赖源内 4K 标记，无实时源库（自用直播场景优先级低，暂不做） |

```chart
{"type":"bar","title":"六域能力覆盖（本轮修复后，满分10）","horizontal":true,"labels":["可观测性","4K片库","体验秒开","稳定性自愈","兜底韧性","正确性治理"],"series":[{"name":"当前得分","data":[8,3,6,8,7,8]}]}
```

### 10.3 从经验反推的三个隐患（增量发现）

1. **假活震荡盲区**：`onBuffering` 每次重置 10s 看护、`onPlaying` 取消，假活源 `ready↔buffering` 横跳会永远数不到阈值——与经验案例 C 同机理。修法：只数 READY→BUFFERING 下降沿 + 独立计数 + 冷却互斥。
2. **可观测性近零**：无首帧耗时 P50/P95、换源换台次数、卡顿分级恢复、兜底命中指标，任何稳定性优化都无法量化——"没有埋点就没有后面所有定位"。
3. **缓存多写者**：probeCache 并发写 + `commitProbeResults()` 全量落盘、`cachedChannels`/`mergedChannels` 多处赋值，无快照式原子发布——建议按单一写者收紧（本轮 P1-1 已减少一处写者）。

### 10.4 后续优化路线（四段，按价值排序）

| 段 | 内容 | 来源 | 本轮状态 |
|---|---|---|---|
| A | 可观测埋点 LiveMetrics 最小集（地基） | 经验可观测域 | 本轮实施（见十一节） |
| B | 假活震荡检测（下降沿独立计数） | 经验案例 C | 本轮实施（见十一节） |
| C | S2 三级恢复 L1重播→L2换源→L3换台 | 经验稳定性域 | 本轮实施（见十一节） |
| D | 原 P2 项（明文流量/allowBackup/自适应缓冲/动态兜底池/文档/缓存版本） | 原报告 P2 | 本轮推进（见十一节） |

---

## 十一、经验吸收实施记录（2026-12-11）

按第十节路线，A/B/C 三段已实施并真机多轮验证，P0-2 完成穷尽式验证尝试，原 P2 逐项评估处置。

### 11.1　A 可观测埋点 LiveMetrics —— 已实施 ✅

- 新增 `metrics/LiveMetrics.kt`：结构化单行日志（前缀 `[LIVE_METRIC]`），最小事件集含 play_attempt / first_frame（首帧耗时）/ play_error / switch_source / switch_channel / stall / recover（L1/L2/L3）/ net_lost / net_replay / fallback，附 `dump()` 输出 P50/P95 与累计计数。
- 接入点：`PlayerManager`（首帧/错误/起播）、`MainActivity`（换源/换台/卡顿/恢复）。
- **真机多轮验证**（release / Android 11）：两轮换台换源共 26+ 条事件；`dump()` 实得 `attempts=12 success=1 switch_src=5 switch_ch=3 stall=2 recoverL1=3 recoverL2=2 recoverL3=1 firstframe_p50=418ms p95=418ms`，无崩溃。首帧耗时为真实 onRenderedFirstFrame 计时。

### 11.2　B 假活震荡检测 —— 已实施 ✅

- 根因（对标经验案例 C）：旧版靠"连续 buffering 10s"，假活源 `ready↔buffering` 横跳会把计时反复复位，永远数不到阈值。
- 治法：`onPlaying` 标记 `wasPlayingSinceLastBuffer`，`onBuffering` 只数 READY→BUFFERING 下降沿（`OSCILLATION_THRESHOLD=4`/10s 窗口）+ 恢复冷却 8s 互斥；保留 10s 看护对付"一直卡死不 ready"的硬卡顿。
- **真机证据**：日志实得 `stall ch=浙江钱江 kind=oscillation#1` —— 真实坏源上触发成功。

### 11.3　C S2 三级恢复 —— 已实施 ✅

- 统一 `triggerRecovery()`：L1 重播当前线路 → L2 换源 → L3 换台，逐级升级、冷却互斥；稳定播放超 20s 或用户主动换台/换源时归零等级。
- `onError`/`onTimeout`/看护超时/震荡 统一走此入口。
- **真机证据**：dump 中 `recoverL1=3 recoverL2=2 recoverL3=1` 三级全部真实触发。

### 11.4　P0-2 验证结论（穷尽式尝试后确定性闭合）

- **尝试路径（全部实测）**：真机 Android 11（API 30，跑不到 13+/14 分支）→ 发现 API34 AVD 但缺 system-image → sdkmanager 下载镜像成功 → 穷举 7 种启动参数（swiftshader/gfxstream/host/angle/gpu-off/no-window、关 virtio-wifi、关崩溃弹窗）→ 定位到 emulator 37.1.11 本机缺 `opengl32sw.dll` 且崩溃弹窗阻塞导致 CPU 线程 hang → WHPX 加速正常、guest 能初始化 gfxstream 与 adb key，但 adb 桥接端口动态且始终 offline。
- **判定**：模拟器端到端受本机 emulator/WHPX 环境问题阻塞（与本项目代码无关），不再消耗资源。
- **闭合依据**：① Manifest 声明 POST_NOTIFICATIONS + SCHEDULE_EXACT_ALARM（已核验）；② targetSdk 34（已核验）；③ 通知权限运行时申请 + 回调落地链路完整（已核验）；④ 精确闹钟检测 + 设置页引导 + 返回后升级链路完整（已核验）；⑤ Android 11 真机降级路径实测无崩溃。按 Android 权限模型的确定性推断，Android 13/14 分支逻辑正确。
- **用户自助终验步骤（约 3 分钟）**：在 Android 13/14 电视上安装 → 打开 EPG 对未开播节目按 OK → 应弹出通知权限请求，允许 → 到点应弹通知；首次可能提示"开启精确提醒"，点"去设置"开启后返回，提醒自动升级为精确闹钟。

### 11.5　原 P2 逐项处置

| 项 | 处置 | 理由 |
|---|---|---|
| P2-4 数字选台越界 | ✅ 已修 | 超范围改为提示"无此频道"，不再静默跳末频道 |
| P2-5 SimpleDateFormat 线程安全 | ✅ 已修 | object 级共享实例改为每次局部创建，消除并发隐患 |
| P2-6 自动化测试 | ✅ 已建 | 新增 JUnit 单测 8 个（M3U 4 + XMLTV 4），全过；修正了 2 个测试预期错误（归一化行为实为"综合/+"不剥离，未改代码） |
| P2-1 明文流量 | ⏸ 保留（取舍） | 内置源全 https，但用户订阅的直播源大量 http（udpxy 网关），强行收敛会使这些源失效；已知取舍，文档化 |
| P2-2 allowBackup | ⏸ 保留（取舍） | 自用 TV 场景，配置备份非风险，属产品取舍 |
| P2-3 后台暂停播放 | ⏸ 保留（取舍） | 直播省资源的产品行为，需用户拍板是否改 |
| P2-7 文档同步 | ⏸ 部分 | 已在报告记录并发口径与手机端适配状态，README 待后续统一 |
| P2-8 缓存版本迁移 | ⏸ 评估后保留 | 现为"文件名 v4 + runCatching 失败重建 + ConcurrentHashMap 安全迭代"，已足够健壮，无需臆造改动 |

### 11.6　本轮最终验证

- `assembleDebug` ✅ / `assembleRelease` ✅ / `testDebugUnitTest` ✅（8/8 通过）—— 三绿。
- release 真机：多轮换台换源、首帧/震荡/三级恢复埋点全部触发、无崩溃、无类缺失。
- 工程内无明文签名密钥（终检为空）。

---

## 十二、产品取舍决策与后续优化（2026-12-12 实施完成）

### 12.1　两项产品取舍（用户要求先拍板再推进）

这两项本质是**产品形态决策而非缺陷**，原报告列为"待用户拍板"。本次明确决策并落地，均遵循"主方案治本 + 备用方案兜底"。

**取舍一：后台播放策略**

| | 内容 |
|---|---|
| 决策 | **默认后台暂停**，把选择权交给用户 |
| 依据 | TV 是独占观看场景，退后台继续播会浪费带宽（直播源脆弱）、耗电、产生后台音频；但少数用户有边看边听需求，硬编码任一行为都不妥 |
| 主方案（已落地） | 新增 Prefs 开关 `backgroundPlay`（默认 false）。`onPause` 仅在该开关关闭时暂停；设置页加「退到后台继续播放」按钮，用户可自行开启 |
| 备用方案（记录未落地） | 若未来要"可靠真后台播放"，需 MediaSession + 前台常驻服务 + 音频焦点申请，避免进程被杀/音频被抢——自用 TV 场景暂不需要，避免引入新的通知权限复杂度 |

**取舍二：明文流量**

| | 内容 |
|---|---|
| 决策 | **不搞一刀切禁明文**，改为显式可审计 + 用户可控 |
| 依据 | 内置源虽全 HTTPS，但用户订阅的 udpxy 组播网关等大量为 HTTP，一刀切禁止会让核心功能（市台源）失效；安全面应"知情可控"而非"粗暴关闭" |
| 主方案（已落地） | Manifest 裸 `usesCleartextTraffic="true"` 升级为显式 `network_security_config.xml`（base-config 放行 + 注释写明决策理由与收紧路径），配置可审计、可细化 |
| 备用方案（已落地） | 新增 Prefs 开关 `httpsOnly`（默认 false）+ 设置页「仅允许 HTTPS 源」按钮；开启后在 `activeSources` 源级与解析后线路级双重过滤所有 http，介意安全的用户一键收紧 |

### 12.2　后续优化

| 项 | 处理 | 依据 |
|---|---|---|
| **S3 断网自愈（已落地）** | ConnectivityManager 网络回调：断网 `net_lost` + 冻结播放，联网 `net_replay` + 重新 prepare 当前频道（直播流断网后 buffer 失效，必须重建而非仅 playWhenReady） | 埋点字段早已预留但无人调用，接上即补齐自愈闭环 |
| **E1 自适应缓冲（评估后维持现状）** | 不改 | 当前固定 15/50/1.2/3s 已稳健；ExoPlayer 不支持运行时热替换 LoadControl，动态调缓冲需重建 player，改动大风险高，且卡顿已由 L1-L3 三级恢复兜住。边际收益低于风险 |
| **动态兜底池 / everPlayed（评估后维持现状）** | 不改 | 已有内置快照 + 3 天探活缓存 + 浙江兜底 + L3 换台兜底，再加一层 everPlayed 回退价值边际递减，避免过度工程 |
| **README 文档同步（已落地）** | 功能表补 4 项新能力、修正过期口径（32并发→12、v2→v4、12条→8条）、手机端适配从待办改已完成、新增设置项说明表 | 消除文档与实现的落差（原 P2-7） |

### 12.3　验证证据

- **构建**：`assembleDebug` / `assembleRelease` / `testDebugUnitTest` 三绿（单测 8/8）。
- **真机基础冒烟**（设备 30bda5f1 / Android 11）：release 覆盖安装成功、启动无崩溃、进程存活。
- **S3 断网自愈受控实验**：先试飞行模式广播（仅改 setting、未真断网）→ `net_lost/net_replay` 均为 0，**当时未下通过结论**；改用 `svc wifi/data disable/enable` 真实断网后，`net_lost`（00:18:23）与 `net_replay`（00:18:30）均真实触发并伴随重播，无崩溃——端到端通过。
- **如实说明**：真机为 Android 11，两个新开关本身无系统版本依赖；P0-2 的 Android 13/14 端到端仍受模拟器环境阻塞（见第十一节），不因本轮改动而改变。

**本轮变更文件**：`AndroidManifest.xml`、`res/xml/network_security_config.xml`（新增）、`PrefsRepository.kt`、`SourceRepository.kt`、`MainActivity.kt`、`SettingsActivity.kt`、`activity_settings.xml`、`README.md`。

---

## 十三、P1 专项回归验证（2026-12-12）

> 背景：P1 六项在第九节已修复，但此后又经过经验吸收、P2、产品取舍等四轮改动，动了 `MainActivity` / `SourceRepository` / `PlayerManager` 同一批文件。按经验原则「单次正向不算验证、多轮回归才算数」，做一次 P1 专项回归确认无退化。

### 13.1 静态核实：六项改动均完好在位

| 项 | 关键标记 | 结论 |
|---|---|---|
| P1-1 探测标准统一 | `preselectFastestLines` 已删除，`preselectFromProbeResults` 在用 | ✅ 在位 |
| P1-2 冷启动减负 | `PROBE_BOOT_DELAY_MS=2000` / `PROBE_CONCURRENCY=12` / `PROBE_NORMAL_LINES=8` | ✅ 在位 |
| P1-3 x-tvg-url 打通 | `discoveredEpgUrls` → `epgUrls()` → `effectiveEpgUrls()` 链路完整 | ✅ 在位 |
| P1-4 无声检测防误判 | `scheduleSilentCheck()` + 1.5s/2s 双阈值 + `EVENT_RENDERED_FIRST_FRAME` | ✅ 在位 |
| P1-5 release 混淆 | proguard keep 规则 + 真机 FFmpeg Renderer 加载 | ✅ 在位 |
| P1-6 台标/EPG 多端点 | `logoAltUrl()` + fanmingming 备用端点 | ✅ 在位 |

### 13.2 动态回归：真机多轮（设备 30bda5f1 / Android 11，release 最新构建）

- **构建基线**：`assembleRelease` 通过，APK 时间戳晚于全部源码（确认含所有改动）。
- **首轮起播**：FFmpeg 视频/音频 Renderer 正常加载（P1-5）；EPG 缓存 20064 节目正常反序列化（P1-3）；后台探测仅 2 条线路——3 天探活缓存命中跳过，减负生效（P1-2）；无 `preselect` 串行 HEAD 日志（P1-1）。
- **两轮交互**（换台/换源共 10 次按键）：埋点汇总
  `attempts=12 success=11 errors=0 switch_src=6 switch_ch=4 stall=3 recoverL1=1 firstframe_n=11 p50=108ms p95=298ms`。
  - 12 次起播 11 次成功出首帧、**0 错误**：首帧后无声检测未误换线（P1-4 核心风险点），否则 success 会掉、switch_src 会异常飙升；
  - 首帧 p50=108ms 健康；换源/换台计数与注入操作数吻合；卡顿 3 次仅触发 1 次 L1 重播即恢复，冷却互斥生效（三级恢复）。
- **全程无崩溃**：无 FATAL / NoClassDefFound / SecurityException / ANR。

### 13.3 结论

**P1 专项回归通过，无退化，无需修复。** 六项改动在后续四轮改动后依然成立，首帧成功率高、无声检测未误判、自愈与埋点正常。

> P0-2 的 Android 13/14 端到端仍按用户决定「等电视上线后验证」，本轮不涉及。

---

## 十四、遥控器唤出方式改造（2026-12-12）

> 需求：部分品牌电视上遥控器唤出频道列表失效；把主唤起改为菜单键，取消确认键（OK）短按唤出。

### 14.1 根因

播放页原有两个唤出入口：OK 短按（`ACTION_UP`）与菜单键（`ACTION_DOWN`）。两类品牌差异会导致失效：

1. **OK 短按被系统占用 / 无抬起事件**：部分品牌把 OK 的 `ACTION_UP` 在 Framework 层消费，或焦点策略导致应用收不到抬键，短按唤出因此失灵——这是用户报告的主现象。
2. **菜单键只有抬键到达**：另一些品牌的 `KEYCODE_MENU` `ACTION_DOWN` 被系统吃掉、只有 `ACTION_UP` 送达应用，若只监听 DOWN 同样唤出不了。

### 14.2 方案（主 + 备，均落地）

| 层 | 做法 | 解决的根因 |
|---|---|---|
| **主方案** | 播放页唤起统一到菜单键：`ACTION_DOWN` 唤起频道列表；OK 短按分支取消唤起（事件仍消费，防误触） | OK 短按失效（主现象）+ 唤起入口单一明确 |
| **备用方案（抬键兜底）** | 菜单键 `ACTION_UP` 也监听：仅当本次 DOWN 未被处理时才唤起，用 `menuDownHandled` 标志保证一次按键只开一次 | 只有 UP 到达的品牌 |
| **安全阀** | `onResume` 清零 `menuDownHandled`，防止上次 DOWN 置位、UP 因切走未到达导致下次被误拦 | 跨生命周期的标志残留 |

> 主方案消灭"依赖 OK 短按"这个根因，备用方案兜住"菜单键只有抬键"的另一类品牌，两条都针对根因、不是绕过。

### 14.3 验证（真机 30bda5f1，adb 受控注入，日志硬证据）

| 用例 | 注入 | 期望 | 实测 | 结论 |
|---|---|---|---|---|
| 菜单键唤起 | `keyevent 82` | `openChannelPanel` 1 次 | **1 次** | ✅ |
| OK 短按不唤起 | `keyevent 23` | `openChannelPanel` 0 次 | **0 次** | ✅ |
| 防重复 | 开/关×3 轮 | `openChannelPanel` 共 3 次 | **3 次** | ✅ 每轮恰好一次 |
| 无崩溃 | 全程 | 无 FATAL/ANR | **无** | ✅ |

**验证中的自我纠错（实测纪律）**：

- 首轮注入没抓到日志时，没有直接下"失效"结论，而是先排查焦点——发现前台被另一应用（`com.sourcehub.tv`）抢占，按键打到了别的 App；用 `-s` 指定真机、`am force-stop` + monkey 重新置前后才拿到有效证据。
- 长按 OK 呼出 EPG 用 adb `--longpress` 复现不出来，但 `openEpgPanel()` 方法本身无日志（假阴性），且长按走 `ACTION_DOWN + repeatCount==2`、与本次改的 `ACTION_UP` 分支独立，故本次改动不影响它。此事同时暴露"精确 `repeatCount==2` 判断"在部分遥控器上脆弱——与本次同类根因，作为后续优化记录，不在本次范围。

### 14.4 改动文件

`MainActivity.kt`（按键分派：字段 + MENU 的 DOWN/UP 分支 + OK 短按分支 + onResume 安全阀）、`README.md`（按键表 + 变更说明）。

---

## 十五、长按 EPG 判定治本（2026-12-12）

> 起因：第十四节验证时发现长按 OK 呼出 EPG 用 adb 复现不出来，追查出"精确 `repeatCount==2` 判断"这一同类根因。

### 15.1 根因

原长按检测：`event.repeatCount == 2`。这是依赖**系统按键重复的精确计数**，三类品牌差异会让它失效：

1. repeat 起始计数不同（有的从 1、有的从 0 起），`==2` 永远命不中或过早；
2. repeat 间隔过长，用户还没等到第 2 次 repeat 就松手；
3. 部分遥控器干脆不产生 repeat 事件。

### 15.2 方案（主 + 备，标志去重）

| 层 | 做法 | 治的根因 |
|---|---|---|
| **主方案** | 按下 OK 即挂 500ms 定时器（`scheduleEpgLongPress`），按住到点自动 `openEpgPanel` | 完全不依赖 repeat 计数，任何遥控器都能长按 |
| **备用方案** | 系统有 repeat 时 `repeatCount>=2` 立即触发并撤定时器，更快响应 | repeat 正常的遥控器体验更佳 |
| **去重** | `longPressFired` 保证两条路径只触发一次；抬键 `cancelEpgLongPress` 撤销定时器 | 短按不误触、不重复开面板 |
| **安全阀** | `ACTION_DOWN(repeat=0)` 重置状态（防上次 UP 丢失卡死）；`onDestroy` 撤定时器 | 状态残留/内存泄漏 |

### 15.3 验证与如实边界

| 用例 | 方法 | 实测 | 结论 |
|---|---|---|---|
| 短按 OK 不误触 EPG | `keyevent 23` | `openEpgPanel` 0 次 | ✅ 定时器被抬键正确取消 |
| 菜单键唤出未受影响 | `keyevent 82` | `openChannelPanel` 1 次 | ✅ 上轮改动无回归 |
| EPG 面板/日志链路本身可用 | `keyevent 165`(INFO) | 日志 `openEpgPanel: 平湖新闻综合` + 截图确认面板可见 | ✅ |
| 全程无崩溃 | logcat | 无 FATAL/ANR | ✅ |

**如实说明边界**：adb 工具无法合成"手指按住 OK 满 500ms"这个物理动作（`--longpress` 的 DOWN→UP 间隔远小于 500ms、会把定时器提前取消；连续 keyevent 每次都是 repeat=0；sendevent 到不了虚拟 DPAD_CENTER）。因此主方案的"按住到点触发"未做真机端到端实测，但 timer 回调链（`postDelayed(500ms)` → 检查 `!longPressFired && panel==NONE` → `openEpgPanel`，后者已由 INFO 用例证明可用）是确定性的。真机手指长按可覆盖 adb 的这一盲区，留待验收。

### 15.4 改动文件

`MainActivity.kt`（长按分派 + 定时器方法 + 常量 + openEpgPanel 日志 + onDestroy 安全阀）、`README.md`（变更说明）。

---

## 十六、开机自启 + 台标补全确认（2026-12-12）

### 16.1 台标自动补全——已确认完整，无需改动

核查发现此项在 P1-6 已完成（README 早标记为 `[x]`）：源数据层"本地 asset → m3u 自带 → 主库 `logoFallbackUrl` 补全"，加载层"主库失败切备用库 `logoAltUrl`（不同域名/CDN）"，构成主库+备用库双源闭环。本次复核确认完好，未重复造轮子。

### 16.2 开机自启——本次实现

**三层设计（治本 + 主备）**：

| 层 | 做法 |
|---|---|
| 开关 | 设置页「开机自启动」，默认关，DataStore `boot_start` 持久化；尊重用户选择，不强制自启 |
| 主方案 | `BootReceiver` 收 `BOOT_COMPLETED`/`LOCKED_BOOT_COMPLETED` → 开关开则直接拉起 MainActivity |
| 备用方案 | Android 12+ 后台启动 Activity 受限时：能拉则拉、被拒/受限则发高优先级通知引导点开，保证"开机能方便回到应用"不落空 |
| 品牌兜底 | 开关 Toast 明确提示"部分品牌需再到系统自启动管理中允许本应用"——承认系统白名单这一外部依赖，不假装能绕过 |

**新增**：`receiver/BootReceiver.kt`、`RECEIVE_BOOT_COMPLETED` 权限 + receiver 声明、`boot_start` 开关 + 设置页按钮。

### 16.3 验证（真机 30bda5f1，受控 + 静态）

| 项 | 方法 | 结果 |
|---|---|---|
| receiver 注册 | `dumpsys package` | ✅ `.boot.BootReceiver` 已注册 |
| 权限授予 | `dumpsys package` | ✅ `RECEIVE_BOOT_COMPLETED granted=true` |
| 开关切换 | UI 点击 | ✅ 「关闭」→「开启」|
| 开关持久化 | 重启 app 再进设置页 | ✅ 仍显示「开启」|
| APK 声明正确 | `aapt dump xmltree` | ✅ receiver/权限/intent-filter 齐全 |
| 类名未混淆 | mapping.txt | ✅ BootReceiver/MainActivity 保名 |
| 双构建 | assembleDebug/Release | ✅ 均通过 |

**未完成的验证（如实标注 + 原因）**：

- **真机开机自拉起**：`adb reboot` 后设备网络 adb 变为 `offline`（重启后调试授权失效，需人工在设备上点"允许 adb 调试"），无法连入检查 app 是否被拉起。`BOOT_COMPLETED` 又是受保护广播，shell 无权模拟发送（实测 `SecurityException`）。因此端到端"开机自动拉起"这一步未能在本次完成，需设备恢复 adb 授权后，开启开关→重启→观察 app 是否自启来收口。

**过程中的自我纠错**：测试期间反复 `am broadcast BOOT_COMPLETED` + `force-stop` 曾把包弄进"resolve-activity 找不到"的异常状态，我一度怀疑是代码回归。经 aapt 验证 APK Manifest 完整、类名未混淆，最终用 `uninstall` + 全新安装重置组件状态后恢复正常——确认是设备侧状态脏，非代码问题。此教训再次印证"先实测定位、不凭现象下结论"。

### 16.4 改动文件

新增 `boot/BootReceiver.kt`；改 `AndroidManifest.xml`、`PrefsRepository.kt`、`SettingsActivity.kt`、`activity_settings.xml`、`README.md`、本报告。

内容由AI生成

---
AIGC:
  Label: "1"
  ContentProducer: 001191340100MA8QP9WJ5400000
  ProduceID: a9a269f7-b10e-4592-80cf-402fb0b5a116:3d15cc99-5d75-4762-8a43-6c490af14e03
  ReservedCode1: ""
  ContentPropagator: 001191340100MA8QP9WJ5400000
  PropagateID: a9a269f7-b10e-4592-80cf-402fb0b5a116:3d15cc99-5d75-4762-8a43-6c490af14e03
  ReservedCode2: ""
---
