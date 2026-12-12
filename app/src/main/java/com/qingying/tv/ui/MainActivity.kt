package com.qingying.tv.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.GestureDetector
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.qingying.tv.R
import com.qingying.tv.data.model.Channel
import com.qingying.tv.data.model.ChannelGroup
import com.qingying.tv.data.model.EpgProgramme
import com.qingying.tv.data.repo.EpgRepository
import com.qingying.tv.data.repo.PrefsRepository
import com.qingying.tv.data.repo.SourceRepository
import com.qingying.tv.databinding.ActivityMainBinding
import com.qingying.tv.player.PlayerManager
import com.qingying.tv.reminder.ReminderScheduler
import com.qingying.tv.reminder.ReminderStore
import com.qingying.tv.metrics.LiveMetrics
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 播放主界面
 *
 * 遥控键位（面板未呼出时）：
 *   ↑/↓      上/下一个频道
 *   ←/→ / OK  呼出频道面板
 *   数字键    数字选台
 *   长按 OK   EPG 节目单
 *   返回      二次退出
 */
class MainActivity : AppCompatActivity(), PlayerManager.Listener {

    private lateinit var binding: ActivityMainBinding
    private lateinit var prefs: PrefsRepository
    private lateinit var sourceRepo: SourceRepository
    private lateinit var epgRepo: EpgRepository
    private lateinit var player: PlayerManager

    private lateinit var groupAdapter: GroupAdapter
    private lateinit var channelAdapter: ChannelAdapter
    private lateinit var epgAdapter: EpgAdapter

    private val mainHandler = Handler(Looper.getMainLooper())

    private var groups: List<ChannelGroup> = emptyList()
    private var flatChannels: List<Channel> = emptyList()
    private var currentGroupIndex = 0
    private var currentSubIndex: Int? = null   // 二级子组（各省频道按省 / 地方频道按地区）
    private var currentChannel: Channel? = null
    private var currentLineIndex = 0
    private var favoriteIds: Set<String> = emptySet()
    private var failoverEnabled = true
    private var epgEnabled = true
    private var backgroundPlay = false   // 退后台是否继续播放（默认关：TV 独占观看，省带宽/电量）

    // ---- S3 断网自愈 ----
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var wasPlayingBeforeOffline = false  // 断网前是否在播，联网后据此决定是否重播
    private var isOffline = false                // 当前是否处于断网态，避免重复处理
    private var lineFailedTried = mutableSetOf<Int>()   // 本轮换线已试过的线路
    private var remindedStarts: MutableSet<Long> = mutableSetOf()  // 已设提醒 startMs（onCreate 时从持久化加载）

    // ---- 预约提醒权限闭环 ----
    // 待权限授予后要落地的预约（Android 13+ 通知权限是运行时权限，申请是异步的）
    private data class PendingReminder(val channelId: String, val channelName: String, val startMs: Long, val title: String)
    private var pendingReminder: PendingReminder? = null
    private lateinit var requestNotificationPermission: ActivityResultLauncher<String>
    private var exactAlarmPrompted = false   // 本次生命周期是否已引导过精确闹钟权限，避免反复弹窗
    private var exactAlarmWasGranted: Boolean? = null  // 上次观测到的精确闹钟权限状态，用于检测“刚开启”

    // ---- OSD 状态 ----
    private var infoBarRunnable: Runnable? = null
    private var numberBuffer = ""
    private var numberCommitRunnable: Runnable? = null
    private var exitArmed = false
    private var exitResetRunnable: Runnable? = null
    private var switchJob: Job? = null
    private var longPressFired = false
    private var panelCenterDownAt = 0L   // 面板内 OK 按下时刻，用于区分短按/长按
    private var epgLongPressRunnable: Runnable? = null  // 播放页 OK 长按呼出 EPG 的定时器
    // 菜单键唤出兜底：部分品牌遥控器 KEYCODE_MENU 只上报 ACTION_UP（DOWN 被系统 consume 掉），
    // 用这个标志保证一次完整的 DOWN+UP 只唤出一次，不会重复打开面板。
    private var menuDownHandled = false
    private var linePickedByUser = false // 本次播放的线路是否由用户手动切换（决定是否覆盖线路记忆）
    private var preferredOnEntry: String? = null // 进入该频道时使用的偏好线路，失败时据此清掉坏偏好
    private var stallWatchdog: Runnable? = null  // 播放中长时间 buffering 的看护

    // ---- 稳定性自愈（对标经验：假活震荡 + S2 三级恢复）----
    private var wasPlayingSinceLastBuffer = false  // 上次 buffering 之后是否 ready 过（构成下降沿前提）
    private var oscillationCount = 0               // 当前窗口内 READY→BUFFERING 下降沿次数
    private var oscillationWindowStartMs = 0L
    private var lastRecoveryMs = 0L                // 上次恢复时刻，冷却互斥防风暴
    private var recoveryLevel = 0                  // 连续恢复升级：0→L1→L2→L3，稳定播放后归零

    // ---- 面板状态 ----
    private enum class Panel { NONE, CHANNEL, EPG }
    private var panel = Panel.NONE

    // ---- 设备形态 ----
    /** TV（Leanback/电视 UI 模式）vs 手机触屏设备（lazy：attach 后才能读 resources） */
    private val isTvDevice: Boolean by lazy {
        (resources.configuration.uiMode and Configuration.UI_MODE_TYPE_MASK) ==
            Configuration.UI_MODE_TYPE_TELEVISION
    }

    /** 触屏交互开关：TV 用遥控器，手机用触摸手势 */
    private val touchEnabled: Boolean get() = !isTvDevice

    private lateinit var gestureDetector: GestureDetector

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        prefs = PrefsRepository(this)
        sourceRepo = SourceRepository(this, prefs)
        epgRepo = EpgRepository(this)
        player = PlayerManager(this)
        binding.playerView.player = player.playerInstance
        binding.playerView.useController = false
        player.listener = this

        // TV 端保持横屏锁定（原 manifest 行为移到代码，以便手机端放开旋转）
        if (isTvDevice) {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
        remindedStarts = ReminderStore.load(this).toMutableSet()
        // 通知权限运行时申请：Android 13+ 必须在使用点动态申请，Manifest 声明不会自动授予。
        // 授予成功 -> 落地暂存的预约；拒绝 -> 明确提示，绝不静默失败。
        requestNotificationPermission = registerForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { granted ->
            if (granted) {
                pendingReminder?.let { commitReminder(it) }
            } else {
                showSnackbar("未获得通知权限，开播提醒无法显示（可在系统设置中开启）")
            }
            pendingReminder = null
        }
        setupGesture()
        setupAdapters()
        observePrefs()
        registerNetworkWatcher()
        boot()
        applyImmersiveMode()

        // 频道面板 → 设置页（TV 焦点可达 / 手机可点击）
        binding.btnOpenSettings.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        // 源加载失败兜底：重新加载 / 打开设置
        binding.btnErrRetry.setOnClickListener {
            binding.errorOverlay.visibility = View.GONE
            recreate()
        }
        binding.btnErrSettings.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
    }

    /**
     * 沉浸式全屏：隐藏状态栏与导航栏，从屏幕边缘滑入可临时唤出后自动隐藏。
     * TV 端无系统栏，此调用等效无操作，两端共用无副作用。
     */
    private fun applyImmersiveMode() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.getStringExtra("play_channel_id")?.let { targetId ->
            if (flatChannels.isNotEmpty()) {
                val idx = flatChannels.indexOfFirst { it.id == targetId }
                if (idx >= 0) playByFlatIndex(idx, showToast = true)
            }
        }
    }

    // ================= 初始化 =================

    private fun setupAdapters() {
        groupAdapter = GroupAdapter { groupIdx, subIdx ->
            currentGroupIndex = groupIdx
            currentSubIndex = subIdx
            groupAdapter.setSelected(groupIdx, subIdx)
            submitChannelList()
            binding.channelList.requestFocus()
        }
        binding.groupList.layoutManager = LinearLayoutManager(this)
        binding.groupList.adapter = groupAdapter

        channelAdapter = ChannelAdapter(
            onClick = { pos ->
                val ch = visibleChannels().getOrNull(pos) ?: return@ChannelAdapter
                if (ch.lines.isEmpty()) {
                    showSnackbar("《${ch.name}》暂无可用线路")
                } else {
                    playChannel(ch)
                    hidePanels()
                }
            },
            onLongClick = { pos ->
                val ch = visibleChannels().getOrNull(pos) ?: return@ChannelAdapter
                lifecycleScope.launch {
                    val added = prefs.toggleFavorite(ch.id)
                    reloadFavorites()
                    showSnackbar(if (added) "已收藏 ${ch.name}" else "已取消收藏 ${ch.name}")
                }
            },
        )
        binding.channelList.layoutManager = LinearLayoutManager(this)
        binding.channelList.adapter = channelAdapter

        epgAdapter = EpgAdapter { pos ->
            val ch = currentChannel ?: return@EpgAdapter
            val now = System.currentTimeMillis()
            val programmes = epgRepo.programmesFor(ch, now)
            val p = programmes.getOrNull(pos) ?: return@EpgAdapter
            if (p.startMs <= now) {
                showSnackbar("该节目已开播，无法预约")
                return@EpgAdapter
            }
            requestReminder(ch.id, ch.name, p.startMs, p.title)
        }
        binding.epgList.layoutManager = LinearLayoutManager(this)
        binding.epgList.adapter = epgAdapter
    }

    /**
     * EPG 地址：优先用各源 m3u 头部的 x-tvg-url（sourceRepo.epgUrls()），
     * 再用内置 sources.json 里 note:"epg:..." 兜底，去重。
     */
    private fun effectiveEpgUrls(): List<String> {
        val builtin = sourceRepo.loadBuiltinDefs().mapNotNull {
            it.takeIf { d -> d.note.startsWith("epg:") }?.note?.removePrefix("epg:")
        }
        return (sourceRepo.epgUrls() + builtin).map { it.trim() }
            .filter { it.isNotBlank() }.distinct()
    }

    // ================= 预约提醒：权限闭环 =================

    /**
     * 预约入口：先确保通知权限，再落地闹钟。
     * 根因：Android 13+ 通知是运行时危险权限，只在 Manifest 声明不会授予，
     * 直接 set() 的结果会被系统静默丢弃（用户以为约了，实际到点不弹）。
     */
    private fun requestReminder(channelId: String, channelName: String, startMs: Long, title: String) {
        if (!ReminderScheduler.hasNotificationPermission(this)) {
            // 暂存意图，权限回调里接着完成（用户只需点一次）
            pendingReminder = PendingReminder(channelId, channelName, startMs, title)
            requestNotificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        commitReminder(PendingReminder(channelId, channelName, startMs, title))
    }

    /** 权限就绪后真正设置提醒，并对精确闹钟权限做引导（不阻断预约本身） */
    private fun commitReminder(req: PendingReminder) {
        val p = com.qingying.tv.data.model.EpgProgramme(
            channelId = req.channelId, startMs = req.startMs,
            stopMs = req.startMs + 30 * 60_000L, title = req.title,
        )
        val ok = ReminderScheduler.set(this, req.channelId, req.channelName, p)
        if (!ok) {
            showSnackbar("该节目已开播，无法预约")
            return
        }
        remindedStarts.add(req.startMs)
        ReminderStore.add(this, req.startMs, req.channelId, req.channelName, req.title)
        epgAdapter.markReminded(req.startMs)
        showSnackbar("已预约提醒：《${req.title}》")

        // 精确闹钟权限（Android 12+）无法运行时申请，只能引导。
        // 即便未授予，set() 已用 setAndAllowWhileIdle 兜底（会提醒，但可能延迟），
        // 这里引导用户去开启以获得准点提醒；每次生命周期只提示一次。
        if (Build.VERSION.SDK_INT >= 31 &&
            !ReminderScheduler.canScheduleExact(this) && !exactAlarmPrompted) {
            exactAlarmPrompted = true
            showExactAlarmGuide()
        }
    }

    /** 引导到系统“闹钟和提醒”特殊权限页；TV 上 AlertDialog 可用遥控器操作 */
    private fun showExactAlarmGuide() {
        runCatching {
            AlertDialog.Builder(this)
                .setTitle("开启精确提醒")
                .setMessage("系统默认未授予精确闹钟权限，提醒可能延迟。是否前往设置开启，确保准点提醒？")
                .setPositiveButton("去设置") { _, _ -> ReminderScheduler.openExactAlarmSettings(this) }
                .setNegativeButton("稍后", null)
                .show()
        }.onFailure { Log.w("TvLive", "精确闹钟引导弹窗失败", it) }
    }

    /**
     * 用户从设置页开启精确闹钟权限返回后，把之前用非精确方式设置的提醒升级为精确闹钟。
     * 主方案的“补丁”：不要求用户取消重新预约。
     */
    private fun upgradeRemindersToExact() {
        ReminderStore.activeRecords(this).forEach { rec ->
            val p = com.qingying.tv.data.model.EpgProgramme(
                channelId = rec.channelId, startMs = rec.startMs,
                stopMs = rec.startMs + 30 * 60_000L, title = rec.title,
            )
            ReminderScheduler.set(this, rec.channelId, rec.channelName, p)
        }
    }

    // ================= 触摸手势（手机端） =================

    private fun setupGesture() {
        gestureDetector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                Log.d("TvLive", "singleTapConfirmed -> panel=$panel")
                if (panel == Panel.NONE) openChannelPanel() else hidePanels()
                return true
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                Log.d("TvLive", "doubleTap")
                showInfoBar()
                return true
            }

            override fun onLongPress(e: MotionEvent) {
                Log.d("TvLive", "longPress")
                if (panel == Panel.NONE) openEpgPanel()
            }

            override fun onFling(
                e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float,
            ): Boolean {
                if (panel != Panel.NONE || e1 == null) return false
                val dx = e2.x - e1.x
                val dy = e2.y - e1.y
                val minDist = 90 * resources.displayMetrics.density
                Log.d("TvLive", "fling dx=$dx dy=$dy minDist=$minDist")
                return when {
                    Math.abs(dy) > Math.abs(dx) && Math.abs(dy) > minDist -> {
                        // 上滑下一个台，下滑上一个台（与 TV 上下键一致）
                        switchChannel(if (dy < 0) +1 else -1)
                        true
                    }
                    Math.abs(dx) > minDist -> {
                        // 左右滑 = 换源，和电视遥控器左右键保持一致
                        switchLine(if (dx > 0) +1 else -1)
                        true
                    }
                    else -> false
                }
            }
        })
    }

    /** 触点是否落在已打开的面板视图内（面板内触摸交给列表自身滚动/点击） */
    private fun isTouchInPanel(x: Float, y: Float): Boolean {
        val views = listOf(binding.channelPanel, binding.epgPanel)
        return views.any { v ->
            v.visibility == View.VISIBLE && x >= v.x && x <= v.x + v.width && y >= v.y && y <= v.y + v.height
        }
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (touchEnabled) {
            val inPanel = panel != Panel.NONE && isTouchInPanel(ev.x, ev.y)
            if (!inPanel) {
                gestureDetector.onTouchEvent(ev)
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    /** 旋转/首帧后重排：竖屏时视频 16:9 顶部居中，横屏全屏铺满 */
    private fun adjustLayoutForOrientation() {
        if (isTvDevice) return
        val portrait = resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT
        val lp = binding.playerView.layoutParams as FrameLayout.LayoutParams
        if (portrait) {
            val screenW = resources.displayMetrics.widthPixels
            val videoH = screenW * 9 / 16
            lp.width = FrameLayout.LayoutParams.MATCH_PARENT
            lp.height = videoH
            lp.gravity = Gravity.TOP
        } else {
            lp.width = FrameLayout.LayoutParams.MATCH_PARENT
            lp.height = FrameLayout.LayoutParams.MATCH_PARENT
            lp.gravity = Gravity.NO_GRAVITY
        }
        binding.playerView.layoutParams = lp
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        binding.root.post { adjustLayoutForOrientation() }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            // 从对话框/系统窗口返回后重新进入沉浸式，并重算视频区
            applyImmersiveMode()
            binding.root.post { adjustLayoutForOrientation() }
        }
    }

    private fun observePrefs() {
        lifecycleScope.launch {
            prefs.favoriteIds.collect { favs ->
                favoriteIds = favs
                channelAdapter.refreshFavorites(favs)
                rebuildGroupsKeepingPosition()
            }
        }
        lifecycleScope.launch {
            prefs.failoverEnabled.collect { failoverEnabled = it }
        }
        lifecycleScope.launch {
            prefs.epgEnabled.collect { epgEnabled = it }
        }
        lifecycleScope.launch {
            prefs.backgroundPlay.collect { backgroundPlay = it }
        }
    }

    private fun boot() {
        showLoading(true)
        lifecycleScope.launch {
            val channels = runCatching { sourceRepo.loadChannels() }
                .onFailure { Log.e("TvLive", "loadChannels 异常", it) }
                .getOrDefault(emptyList())
            Log.d("TvLive", "boot: 频道数=${channels.size}")
            flatChannels = channels
            if (channels.isEmpty()) {
                showLoading(false)
                binding.errorOverlay.visibility = View.VISIBLE
                binding.errorText.text = getString(R.string.no_channels)
                return@launch
            }

            // EPG：后台加载（地址来自内置源定义 note？第一版内置 sources.json 中的 epg 字段）
            if (epgEnabled) {
                launch {
                    runCatching { epgRepo.load(effectiveEpgUrls()) }
                }
            }

            rebuildGroups()
            // 恢复上次频道
            val lastId = prefs.getLastChannel()
            val lastIdx = flatChannels.indexOfFirst { it.id == lastId }
            val startIdx = if (lastIdx >= 0) lastIdx else 0
            val (bootGroup, bootSub) = findLocationOfChannel(startIdx)
            currentGroupIndex = bootGroup
            currentSubIndex = bootSub
            groupAdapter.submit(groups, bootGroup, bootSub)
            submitChannelList()
            playByFlatIndex(startIdx)
            showLoading(false)

            // 处理通知跳入
            intent.getStringExtra("play_channel_id")?.let { targetId ->
                val idx = flatChannels.indexOfFirst { it.id == targetId }
                if (idx >= 0) playByFlatIndex(idx)
            }

            // 全量实测：每个频道逐条线路探活，剔除死链与整频道失效
            // 结果落盘缓存 3 天，避免每次冷启动重复探测
            // 浙江省内频道（用户主收视范围）测全部线路，不设上限
            // P1-2 减负：先让首播起来再探（延迟 2s），并发降到 12、普通频道每条取 8，
            // 避免冷启动瞬时上千请求抢首帧带宽、拖垮低配盒子。
            launch {
                delay(PROBE_BOOT_DELAY_MS)
                val candidates = flatChannels.filter { it.lines.isNotEmpty() }
                val zjCount = candidates.count { sourceRepo.isZhejiangChannel(it.name) }
                val urls = candidates
                    .flatMap { ch -> ch.lines.take(if (sourceRepo.isZhejiangChannel(ch.name)) Int.MAX_VALUE else PROBE_NORMAL_LINES).map { it.url } }
                    .distinct()
                    .filterNot { sourceRepo.probeResultFresh(it) }
                if (urls.isEmpty()) return@launch
                Log.d("TvLive", "开始实测 ${urls.size} 条线路（浙江频道 $zjCount 个，全线路实测）")
                showSnackbar("正在实测 ${urls.size} 条线路…")
                val counter = java.util.concurrent.atomic.AtomicInteger(0)
                withContext(kotlinx.coroutines.Dispatchers.IO) {
                    val sem = java.util.concurrent.Semaphore(PROBE_CONCURRENCY)
                    kotlinx.coroutines.coroutineScope {
                        urls.forEach { url ->
                            sem.acquire()
                            launch {
                                try {
                                    val pr = com.qingying.tv.probe.ChannelProbe.probe(url)
                                    sourceRepo.recordProbeResult(url, pr.alive, pr.audio)
                                } finally {
                                    sem.release()
                                    if (counter.incrementAndGet() % 200 == 0) {
                                        Log.d("TvLive", "实测进度 ${counter.get()}/${urls.size}")
                                    }
                                }
                            }
                        }
                    }
                }
                sourceRepo.commitProbeResults()

                // 一次探测两用：用刚拿到的真解码结果,给还没手动选过线路的频道建立可播偏好。
                // 取代原先"串行 HEAD 只看 HTTP 200"的预选——那套会把切片 404 的假活线路
                // 写成偏好,与真解码标准打架,且几百频道串行阻塞 IO 线程池。
                preselectFromProbeResults(flatChannels)

                val beforeLines = flatChannels.sumOf { it.lines.size }
                val beforeIds = flatChannels.map { it.id }.toSet()
                val cleanedList = sourceRepo.applyProbeResults()
                val afterLines = cleanedList.sumOf { it.lines.size }
                val goneIds = beforeIds - cleanedList.map { it.id }.toSet()
                Log.d("TvLive", "实测清理：线路 $beforeLines→$afterLines，频道 ${beforeIds.size}→${cleanedList.size}")

                if (afterLines == beforeLines && goneIds.isEmpty()) {
                    showSnackbar("实测完成：${urls.size} 条线路全部可用")
                    return@launch
                }

                val currentId = currentChannel?.id
                flatChannels = cleanedList
                rebuildGroups()
                val idx = currentId?.let { id -> flatChannels.indexOfFirst { it.id == id } } ?: -1
                if (idx >= 0) {
                    val (gi, si) = findLocationOfChannel(idx)
                    currentGroupIndex = gi
                    currentSubIndex = si
                }
                groupAdapter.submit(groups, currentGroupIndex, currentSubIndex)
                submitChannelList()
                showSnackbar("已剔除 ${beforeLines - afterLines} 条失效线路 / ${goneIds.size} 个失效频道")
            }
        }
    }

    /** 频道在分组体系中的位置：(组号, 子组号或null) */
    private fun findLocationOfChannel(flatIndex: Int): Pair<Int, Int?> {
        val ch = flatChannels.getOrNull(flatIndex) ?: return 0 to null
        groups.forEachIndexed { gi, g ->
            if (g.subGroups == null) {
                if (g.channels.any { it.id == ch.id }) return gi to null
            } else {
                g.subGroups.forEachIndexed { si, sub ->
                    if (sub.channels.any { it.id == ch.id }) return gi to si
                }
            }
        }
        return 0 to null
    }

    private fun rebuildGroups() {
        groups = sourceRepo.groupChannels(flatChannels, favoriteIds)
        // flatChannels 按分组展示序重排（收藏组除外）：频道号 = 展示序，稳定且连续
        flatChannels = groups.filter { !it.name.startsWith("★") }
            .flatMap { g -> g.subGroups?.flatMap { it.channels } ?: g.channels }
    }

    /** 收藏变化后重建分组，尽量保持当前选中组名 */
    private fun rebuildGroupsKeepingPosition() {
        val keepGroup = groups.getOrNull(currentGroupIndex)?.name
        val keepSub = groups.getOrNull(currentGroupIndex)
            ?.subGroups?.getOrNull(currentSubIndex ?: -1)?.name
        rebuildGroups()
        val newIdx = groups.indexOfFirst { it.name == keepGroup }.let { if (it >= 0) it else 0 }
        currentGroupIndex = newIdx
        val g = groups.getOrNull(newIdx)
        currentSubIndex = keepSub?.let { ks -> g?.subGroups?.indexOfFirst { it.name == ks }?.takeIf { it >= 0 } }
        groupAdapter.submit(groups, newIdx, currentSubIndex)
        submitChannelList()
    }

    private fun reloadFavorites() {
        lifecycleScope.launch { favoriteIds = prefs.favoriteIds.first() }
    }

    // ================= 播放 =================

    private fun visibleChannels(): List<Channel> {
        val g = groups.getOrNull(currentGroupIndex) ?: return emptyList()
        val sub = currentSubIndex
        return if (sub != null) g.subGroups?.getOrNull(sub)?.channels ?: g.channels else g.channels
    }

    private fun submitChannelList() {
        val list = visibleChannels()
        // 全局固定频道号：分组展示序 = flatChannels 序（央视 1~ / CGTN / 卫视 / 各省 / 地方 / 其余）
        val startNo = list.firstOrNull()?.let { ch ->
            flatChannels.indexOfFirst { it.id == ch.id } + 1
        }?.takeIf { it > 0 } ?: 1
        channelAdapter.submit(list, favoriteIds, currentChannel?.id ?: "", startNo)
    }

    /** 按扁平索引播放 */
    private fun playByFlatIndex(flatIndex: Int, showToast: Boolean = false) {
        val ch = flatChannels.getOrNull(flatIndex) ?: return
        if (ch.lines.isEmpty()) {
            showSnackbar("《${ch.name}》暂无可用线路")
            return
        }
        if (showToast) {
            // 更新分组与面板选中位置到目标频道（含子组定位）
            val (gi, si) = findLocationOfChannel(flatIndex)
            currentGroupIndex = gi
            currentSubIndex = si
            groupAdapter.submit(groups, gi, si)
            submitChannelList()
        }
        playChannel(ch)
    }

    private fun playChannel(ch: Channel) {
        currentChannel = ch
        val savedUrl = prefs.getPreferredLineUrl(ch.id)
        val savedIdx = if (savedUrl != null) ch.lines.indexOfFirst { it.url == savedUrl } else -1
        // 历史偏好直接沿用（MP2/AC-3/DTS 已由内置 FFmpeg 软解，不再排除）
        val savedUsable = savedIdx >= 0
        currentLineIndex = if (savedUsable) savedIdx else 0
        linePickedByUser = false
        preferredOnEntry = if (savedUsable) savedUrl else null
        lineFailedTried.clear()
        resetRecoveryState()   // 用户主动进频道：恢复等级与震荡计数归零
        channelAdapter.setPlaying(ch.id)
        lifecycleScope.launch { prefs.setLastChannel(ch.id) }

        val lineCount = ch.lines.size
        showInfoBar()
        binding.errorOverlay.visibility = View.GONE
        binding.infoLine.text = lineLabel(ch, currentLineIndex)
        player.playLine(ch, currentLineIndex, isRetry = false)
    }

    /** 线路标签；标注音频编码，MP2/AC-3 等由内置 FFmpeg 软解 */
    private fun lineLabel(ch: Channel, idx: Int): String {
        val count = ch.lines.size
        val base = if (count > 1) "线路 ${idx + 1}/$count" else ""
        val hint = when (sourceRepo.audioOf(ch.lines.getOrNull(idx)?.url ?: "")) {
            "mp2" -> " · 音频 MPEG-1 LayerⅡ（软解）"
            "ac3" -> " · 音频 AC-3（软解）"
            "dts" -> " · 音频 DTS（软解）"
            else -> ""
        }
        return base + hint
    }

    /** failover：切换到下一可用线路 */
    private fun tryNextLine() {
        val ch = currentChannel ?: return
        if (!failoverEnabled) return
        val lineCount = ch.lines.size
        if (lineCount <= 1) {
            showTransientError("该频道仅有一条线路")
            return
        }
        lineFailedTried.add(currentLineIndex)
        // 记忆的线路本身失效了：清掉，免得下次进来还先试它
        if (!linePickedByUser) {
            val failedUrl = ch.lines.getOrNull(currentLineIndex)?.url
            if (failedUrl != null && failedUrl == preferredOnEntry) {
                prefs.setPreferredLineUrl(ch.id, "")
                preferredOnEntry = null
            }
        }
        // 找一个未试过的线路
        val next = (0 until lineCount).firstOrNull { !lineFailedTried.contains(it) }
        if (next == null) {
            showTransientError("全部 $lineCount 条线路均无法播放")
            return
        }
        currentLineIndex = next
        binding.infoLine.text = lineLabel(ch, next)
        showInfoBar()
        val from = lineFailedTried.size - 1  // 大致的前一线路（仅埋点展示用）
        LiveMetrics.switchSource(from.coerceAtLeast(0), next, lineCount, user = false)
        player.playLine(ch, next, isRetry = true)
    }

    /** 上下键换台（250ms 防抖；自动跳过无线路频道） */
    private fun switchChannel(offset: Int) {
        val curIdx = flatChannels.indexOfFirst { it.id == currentChannel?.id }
        if (curIdx < 0) return
        var target = -1
        var idx = curIdx
        // 注意：这里必须是真 break。早先用 repeat + return@repeat，循环会一直跑到最后一圈，
        // target 最后被改回当前频道，于是「上下键换台」整个失效。
        for (step in 1..flatChannels.size) {
            idx = (idx + offset).mod(flatChannels.size)
            if (flatChannels[idx].lines.isNotEmpty()) {
                target = idx
                break
            }
        }
        if (target < 0 || target == curIdx) return
        LiveMetrics.switchChannel(
            currentChannel?.name ?: "", flatChannels.getOrNull(target)?.name ?: ""
        )
        switchJob?.cancel()
        switchJob = lifecycleScope.launch {
            delay(250)
            playByFlatIndex(target)
        }
    }

    /** 左右键 / 音量键之外的换源：在当前频道的线路间切换，并记住这次手动选择 */
    private fun switchLine(delta: Int) {
        val ch = currentChannel ?: return
        val count = ch.lines.size
        if (count <= 1) {
            showSnackbar("《${ch.name}》只有一条线路")
            return
        }
        val next = (currentLineIndex + delta).mod(count)
        if (next == currentLineIndex) return
        val prev = currentLineIndex
        currentLineIndex = next
        linePickedByUser = true
        resetRecoveryState()   // 用户主动换源：视为新的一次播放尝试
        binding.infoLine.text = lineLabel(ch, next)
        showInfoBar()
        LiveMetrics.switchSource(prev, next, count, user = true)
        player.playLine(ch, next, isRetry = false)
        prefs.setPreferredLineUrl(ch.id, ch.lines[next].url)
        showSnackbar("已切到线路 ${next + 1}/$count（下次打开仍用它）")
    }

    // ================= 遥控键位 =================

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // —— 频道面板打开时：自己接管方向键，避免系统 focus search 把焦点甩到分组列/设置上 ——
        if (panel == Panel.CHANNEL) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                when (event.keyCode) {
                    KeyEvent.KEYCODE_DPAD_UP -> {
                        if (focusInGroupList) moveGroupFocus(-1) else moveChannelFocus(-1)
                        return true
                    }
                    KeyEvent.KEYCODE_DPAD_DOWN -> {
                        if (focusInGroupList) moveGroupFocus(+1) else moveChannelFocus(+1)
                        return true
                    }
                    KeyEvent.KEYCODE_DPAD_LEFT -> {
                        if (!focusInGroupList) focusGroupRow()
                        return true
                    }
                    KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        if (focusInGroupList) focusChannelRow()
                        return true
                    }
                    KeyEvent.KEYCODE_PAGE_UP -> { moveChannelFocus(-8); return true }
                    KeyEvent.KEYCODE_PAGE_DOWN -> { moveChannelFocus(+8); return true }
                    KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_INFO -> {
                        hidePanels()
                        startActivity(Intent(this, SettingsActivity::class.java))
                        return true
                    }
                }
            }
            if (event.action == KeyEvent.ACTION_DOWN && event.keyCode == KeyEvent.KEYCODE_DPAD_CENTER) {
                // 只记录按下时刻（忽略系统自动重复的 DOWN），动作等抬起再执行：
                // 这样才能区分短按（播放）和长按（收藏）
                if (event.repeatCount == 0) panelCenterDownAt = event.eventTime
                return true
            }
            if (event.action == KeyEvent.ACTION_UP && event.keyCode == KeyEvent.KEYCODE_DPAD_CENTER) {
                val heldMs = event.eventTime - panelCenterDownAt
                Log.d("TvLive", "panel OK held=$heldMs inGroup=$focusInGroupList")
                if (focusInGroupList) {
                    // 分组列按 OK：选中该组并把焦点移到频道列
                    groupAdapter.rowAt(groupFocusPos)?.let { (g, s) ->
                        currentGroupIndex = g
                        currentSubIndex = s
                        groupAdapter.setSelected(g, s)
                        submitChannelList()
                    }
                    chFocusPos = 0
                    focusChannelRow()
                } else {
                    val ch = visibleChannels().getOrNull(chFocusPos)
                    if (ch == null) return true
                    if (heldMs >= 500) {
                        // 长按 OK：收藏 / 取消收藏（不切台）
                        lifecycleScope.launch {
                            val added = prefs.toggleFavorite(ch.id)
                            reloadFavorites()
                            showSnackbar(if (added) "已收藏 ${ch.name}" else "已取消收藏 ${ch.name}")
                        }
                    } else if (ch.lines.isEmpty()) {
                        showSnackbar("《${ch.name}》暂无可用线路")
                    } else {
                        playChannel(ch)
                        hidePanels()
                    }
                }
                return true
            }
        }

        // —— EPG 面板：菜单键切到频道列表，方向键交给列表自己滚动 ——
        if (panel == Panel.EPG && event.action == KeyEvent.ACTION_DOWN) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_MENU -> {
                    hidePanels()
                    openChannelPanel()
                    return true
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> { openChannelPanel(); return true }
                KeyEvent.KEYCODE_DPAD_LEFT -> { hidePanels(); return true }
            }
        }

        if (event.action == KeyEvent.ACTION_DOWN) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_CHANNEL_UP -> {
                    if (panel == Panel.NONE) { switchChannel(-1); return true }
                }
                KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_CHANNEL_DOWN -> {
                    if (panel == Panel.NONE) { switchChannel(+1); return true }
                }
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    // 播放页左右键 = 切换线路（换源），不呼出面板
                    if (panel == Panel.NONE) { switchLine(-1); return true }
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    if (panel == Panel.NONE) { switchLine(+1); return true }
                }
                KeyEvent.KEYCODE_DPAD_CENTER -> {
                    if (panel == Panel.NONE && !longPressFired) {
                        when {
                            // 主方案：按住时长检测——按下即挂定时器，按住到点自动开 EPG。
                            // 不依赖 repeatCount（部分品牌 repeat 起始值不同/间隔长/干脆不产生 repeat）。
                            event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 -> {
                                // 新的一次按下：重置上次状态（防上次 UP 丢失导致 longPressFired 卡住）
                                longPressFired = false
                                scheduleEpgLongPress()
                                return true
                            }
                            // 备用方案：系统有 repeat 时快速触发（不必等满定时器）；
                            // longPressFired 保证与定时器二选一、只开一次。
                            event.action == KeyEvent.ACTION_DOWN && event.repeatCount >= 2 -> {
                                cancelEpgLongPress()
                                longPressFired = true
                                openEpgPanel()
                                return true
                            }
                        }
                    }
                }
                KeyEvent.KEYCODE_BACK -> {
                    if (panel != Panel.NONE) { hidePanels(); return true }
                    if (event.repeatCount == 0) {
                        if (!exitArmed) {
                            exitArmed = true
                            binding.exitHint.visibility = View.VISIBLE
                            exitResetRunnable?.let { mainHandler.removeCallbacks(it) }
                            exitResetRunnable = Runnable {
                                exitArmed = false
                                binding.exitHint.visibility = View.GONE
                            }.also { mainHandler.postDelayed(it, 2000) }
                            return true
                        }
                    }
                    // 二次返回 → 走默认 finish
                }
                in KEY_DIGITS -> {
                    // 面板打开时也允许数字直选，先收起面板
                    if (panel != Panel.NONE) hidePanels()
                    onDigit(event.keyCode)
                    return true
                }
                KeyEvent.KEYCODE_INFO -> {
                    if (panel == Panel.NONE) { openEpgPanel(); return true }
                }
                KeyEvent.KEYCODE_MENU -> {
                    // 主唤起方式：遥控器「菜单」唤出频道列表（面板内再按菜单 = 设置页）。
                    // 置位标志：若本次 DOWN 已处理，抬键时不再兜底重复打开。
                    if (panel == Panel.NONE) { menuDownHandled = true; openChannelPanel(); return true }
                }
            }
        }

        if (event.action == KeyEvent.ACTION_UP && event.keyCode == KeyEvent.KEYCODE_DPAD_CENTER) {
            cancelEpgLongPress() // 抬起即撤定时器：短按不误触 EPG
            val consumed = longPressFired
            longPressFired = false
            if (consumed) return true // 长按已消费（EPG），短按不再触发
            // 确认键（OK）短按不再唤出频道列表：部分品牌电视的 OK 短按被系统层占用/无抬起事件，
            // 导致唤出失效。主唤起统一改到「菜单键」，见上方 KEYCODE_MENU 分支。
            if (panel == Panel.NONE) return true // 仍消费掉，避免误触落到 super
        }

        // 菜单键抬键兜底：部分品牌遥控器 DOWN 被系统吃掉、只有 UP 到达应用时也能唤出；
        // 若 DOWN 已处理过（menuDownHandled=true）则跳过，保证一次按键只打开一次。
        if (event.action == KeyEvent.ACTION_UP && event.keyCode == KeyEvent.KEYCODE_MENU) {
            if (menuDownHandled) { menuDownHandled = false; return true }
            if (panel == Panel.NONE) { openChannelPanel(); return true }
        }

        return super.dispatchKeyEvent(event)
    }

    /** 播放页 OK 长按定时器：按住 OK_LONG_PRESS_MS 后呼出 EPG（根治 repeatCount 精确匹配的品牌差异） */
    private fun scheduleEpgLongPress() {
        cancelEpgLongPress()
        epgLongPressRunnable = Runnable {
            if (!longPressFired && panel == Panel.NONE) {
                longPressFired = true
                openEpgPanel()
            }
        }.also { mainHandler.postDelayed(it, OK_LONG_PRESS_MS) }
    }

    private fun cancelEpgLongPress() {
        epgLongPressRunnable?.let { mainHandler.removeCallbacks(it) }
        epgLongPressRunnable = null
    }

    private val KEY_DIGITS = intArrayOf(
        KeyEvent.KEYCODE_0, KeyEvent.KEYCODE_1, KeyEvent.KEYCODE_2, KeyEvent.KEYCODE_3,
        KeyEvent.KEYCODE_4, KeyEvent.KEYCODE_5, KeyEvent.KEYCODE_6, KeyEvent.KEYCODE_7,
        KeyEvent.KEYCODE_8, KeyEvent.KEYCODE_9,
    )

    private fun onDigit(keyCode: Int) {
        val digit = keyCode - KeyEvent.KEYCODE_0
        numberBuffer += digit.toString()
        if (numberBuffer.length > 3) numberBuffer = digit.toString()

        binding.numberOsd.visibility = View.VISIBLE
        binding.numberOsdText.text = numberBuffer

        val target = numberBuffer.toIntOrNull() ?: return
        val max = flatChannels.size

        numberCommitRunnable?.let { mainHandler.removeCallbacks(it) }
        if (numberBuffer.length >= 3 || target * 10 > max) {
            // 满三位或再补一位必超 → 立即跳转
            numberCommitRunnable = Runnable { commitNumber(target) }.also { mainHandler.postDelayed(it, 400) }
        } else {
            numberCommitRunnable = Runnable { commitNumber(target) }.also { mainHandler.postDelayed(it, 1800) }
        }
    }

    private fun commitNumber(num: Int) {
        numberBuffer = ""
        binding.numberOsd.visibility = View.GONE
        // 超范围应提示“无此频道”，不要静默跳到最后一个（旧版 coerceIn 会跳末频道，误导用户）
        if (flatChannels.isEmpty()) return
        if (num < 1 || num > flatChannels.size) {
            showSnackbar("无此频道（当前共 ${flatChannels.size} 个）")
            return
        }
        playByFlatIndex(num - 1)
    }

    // ================= 面板 =================

    /** 面板宽度按屏宽动态适配：横屏时收窄以留出更多视频画面，竖屏接近全宽 */
    private fun applyPanelWidths() {
        val dm = resources.displayMetrics
        val screenW = dm.widthPixels
        val screenH = dm.heightPixels
        val landscape = screenW > screenH
        // 电视：频道名常带「CCTV-1 综合」这类长名字，面板给宽一点，避免名字被截成「CCTV-2 …」
        val channelMax = when {
            !landscape -> (480 * dm.density).toInt()
            isTvDevice -> (480 * dm.density).toInt()
            else -> (430 * dm.density).toInt()
        }
        val channelMin = (400 * dm.density).toInt()
        val channelW = if (landscape && !isTvDevice) {
            (screenW * 0.44f).toInt().coerceIn(channelMin, channelMax)
        } else {
            Math.min(screenW - (36 * dm.density).toInt(), channelMax)
        }
        binding.channelPanel.layoutParams = (binding.channelPanel.layoutParams as FrameLayout.LayoutParams).apply {
            width = channelW
        }
        val groupW = when {
            landscape && !isTvDevice -> (145 * dm.density).toInt()
            isTvDevice -> (172 * dm.density).toInt()
            else -> (150 * dm.density).toInt()
        }
        binding.groupList.layoutParams = binding.groupList.layoutParams.apply {
            width = groupW
        }
        val epgMax = (500 * dm.density).toInt()
        binding.epgPanel.layoutParams = (binding.epgPanel.layoutParams as FrameLayout.LayoutParams).apply {
            width = Math.min((screenW * 0.85f).toInt(), epgMax)
        }
    }

    private fun openChannelPanel() {
        Log.d("TvLive", "openChannelPanel")
        panel = Panel.CHANNEL
        applyPanelWidths()
        binding.channelPanel.visibility = View.VISIBLE
        binding.epgPanel.visibility = View.GONE
        submitChannelList()
        // 定位到当前播放频道所在组（含子组，展开并滚动）
        currentChannel?.let { ch ->
            val flatIdx = flatChannels.indexOfFirst { it.id == ch.id }
            val (gIdx, sIdx) = if (flatIdx >= 0) findLocationOfChannel(flatIdx) else (0 to null)
            currentGroupIndex = gIdx
            currentSubIndex = sIdx
            groupAdapter.submit(groups, gIdx, sIdx)
            submitChannelList()
            val groupRow = groupAdapter.positionOf(gIdx, sIdx)
            (binding.groupList.layoutManager as LinearLayoutManager)
                .scrollToPositionWithOffset(groupRow, 60)
        }
        val posInGroup = visibleChannels().indexOfFirst { it.id == currentChannel?.id }
        chFocusPos = if (posInGroup >= 0) posInGroup else 0
        groupFocusPos = groupAdapter.positionOf(currentGroupIndex, currentSubIndex)
        focusChannelRow()
    }

    // ================= 遥控器焦点（面板内自管，避免系统 focus search 乱跳） =================

    private var chFocusPos = 0
    private var groupFocusPos = 0
    private var focusInGroupList = false

    /** 把焦点放到第 pos 个频道项，并保证它已滚动到可见区 */
    private fun focusChannelRow() {
        focusInGroupList = false
        val count = channelAdapter.itemCount
        if (count == 0) { binding.channelList.requestFocus(); return }
        chFocusPos = chFocusPos.coerceIn(0, count - 1)
        val lm = binding.channelList.layoutManager as LinearLayoutManager
        lm.scrollToPositionWithOffset(chFocusPos, 200)
        requestRowFocus(binding.channelList, chFocusPos, 0)
    }

    /** 把焦点放到第 pos 个分组项 */
    private fun focusGroupRow() {
        focusInGroupList = true
        val count = groupAdapter.itemCount
        if (count == 0) return
        groupFocusPos = groupFocusPos.coerceIn(0, count - 1)
        val lm = binding.groupList.layoutManager as LinearLayoutManager
        lm.scrollToPositionWithOffset(groupFocusPos, 60)
        requestRowFocus(binding.groupList, groupFocusPos, 0)
    }

    /**
     * RecyclerView 刚滚动时目标行可能还没被布局出来，requestFocus 会失败，
     * 焦点就会被系统甩到别的控件上。这里逐帧重试几次，保证焦点真的落在目标行。
     */
    private fun requestRowFocus(list: androidx.recyclerview.widget.RecyclerView, pos: Int, attempt: Int) {
        list.post {
            val vh = list.findViewHolderForAdapterPosition(pos)
            val ok = vh != null && vh.itemView.requestFocus()
            if (!ok && attempt < 4) requestRowFocus(list, pos, attempt + 1)
        }
    }

    private fun moveChannelFocus(delta: Int) {
        val count = channelAdapter.itemCount
        if (count == 0) return
        val next = (chFocusPos + delta).coerceIn(0, count - 1)
        if (next == chFocusPos) return
        chFocusPos = next
        focusChannelRow()
    }

    private fun moveGroupFocus(delta: Int) {
        val count = groupAdapter.itemCount
        if (count == 0) return
        val next = (groupFocusPos + delta).coerceIn(0, count - 1)
        if (next == groupFocusPos) return
        groupFocusPos = next
        focusGroupRow()
    }

    private fun openEpgPanel() {
        val ch = currentChannel ?: return
        Log.d("TvLive", "openEpgPanel: ${ch.name}")
        panel = Panel.EPG
        applyPanelWidths()
        binding.epgPanel.visibility = View.VISIBLE
        binding.channelPanel.visibility = View.GONE
        binding.epgChannelName.text = ch.name
        refreshEpgList()
        if (!epgRepo.isLoaded()) {
            // 首次进入时 EPG 可能还在后台加载：给它一次机会并刷新
            lifecycleScope.launch {
                runCatching { epgRepo.load(effectiveEpgUrls()) }
                if (panel == Panel.EPG) refreshEpgList()
            }
        }
        binding.epgList.requestFocus()
        binding.epgList.scrollToPosition(0)
    }

    private fun refreshEpgList() {
        val ch = currentChannel ?: return
        val now = System.currentTimeMillis()
        val programmes = epgRepo.programmesFor(ch, now)
        epgAdapter.submit(programmes, now, remindedStarts)
        binding.epgEmpty.visibility =
            if (programmes.isEmpty()) View.VISIBLE else View.GONE
        binding.epgEmpty.text = when {
            programmes.isNotEmpty() -> ""
            !epgRepo.isLoaded() -> getString(R.string.epg_loading)
            else -> getString(R.string.epg_no_data)
        }
    }

    private fun hidePanels() {
        Log.d("TvLive", "hidePanels")
        panel = Panel.NONE
        binding.channelPanel.visibility = View.GONE
        binding.epgPanel.visibility = View.GONE
        focusInGroupList = false
        binding.root.requestFocus()
    }

    // ================= OSD =================

    private fun showInfoBar(durationMs: Long = 4500) {
        val ch = currentChannel ?: return
        val flatIdx = flatChannels.indexOfFirst { it.id == ch.id }
        binding.infoChannelNo.text = "${flatIdx + 1}"
        binding.infoChannelName.text = ch.name

        val now = System.currentTimeMillis()
        val current = if (epgEnabled) epgRepo.currentProgramme(ch, now) else null
        val next = if (epgEnabled) epgRepo.nextProgramme(ch, now) else null
        val fmt = SimpleDateFormat("HH:mm", Locale.getDefault())
        binding.infoProgrammeNow.text = current?.let { "${fmt.format(Date(it.startMs))} ${it.title}" } ?: ""
        binding.infoProgrammeNext.text = next?.let { "下一档 ${fmt.format(Date(it.startMs))} ${it.title}" } ?: ""

        binding.infoBar.visibility = View.VISIBLE
        infoBarRunnable?.let { mainHandler.removeCallbacks(it) }
        infoBarRunnable = Runnable { binding.infoBar.visibility = View.GONE }
            .also { mainHandler.postDelayed(it, durationMs) }
    }

    private fun showTransientError(msg: String) {
        binding.errorOverlay.visibility = View.VISIBLE
        binding.errorText.text = msg
        mainHandler.postDelayed({
            if (binding.errorText.text == msg) binding.errorOverlay.visibility = View.GONE
        }, 3000)
    }

    private fun showSnackbar(msg: String) {
        binding.snackbarHint.text = msg
        binding.snackbarHint.visibility = View.VISIBLE
        mainHandler.postDelayed({ binding.snackbarHint.visibility = View.GONE }, 2200)
    }

    private fun showLoading(visible: Boolean) {
        binding.loadingOverlay.visibility = if (visible) View.VISIBLE else View.GONE
    }

    // ================= PlayerManager.Listener =================

    override fun onPlaying() {
        runOnUiThread {
            cancelStallWatchdog()
            showLoading(false)
            showInfoBar()
            // 标记“已经 ready 过”，供 onBuffering 判断 READY→BUFFERING 下降沿
            wasPlayingSinceLastBuffer = true
            // 稳定播放超过阈值：说明恢复成功，恢复等级归零（下次卡顿从 L1 重播开始）
            if (recoveryLevel > 0 && System.currentTimeMillis() - lastRecoveryMs > STABLE_PLAY_MS) {
                recoveryLevel = 0
            }
            // 只有「用户手动切过线路」或「该频道还没有记忆」时才写入线路记忆；
            // 否则自动换线成功会把用户选好的源覆盖掉。
            currentChannel?.let { ch ->
                ch.lines.getOrNull(currentLineIndex)?.let { line ->
                    if (linePickedByUser || prefs.getPreferredLineUrl(ch.id) == null) {
                        prefs.setPreferredLineUrl(ch.id, line.url)
                        preferredOnEntry = line.url
                    }
                }
            }
        }
    }

    /**
     * 用全量实测的真解码结果,为没有线路偏好的频道建立一条可播偏好。
     * 判定标准与 SourceRepository.audioRank 一致：alive 优先,其次音频可解(aac/mp3 > 未知 > mp2/ac3/dts)。
     * 不覆盖用户已手动选过的线路(那些已写入偏好)。零额外网络请求——复用刚落盘的探测结果。
     */
    private fun preselectFromProbeResults(channels: List<Channel>) {
        channels.forEach { ch ->
            if (ch.lines.size <= 1) return@forEach
            if (prefs.getPreferredLineUrl(ch.id) != null) return@forEach // 尊重已有偏好(含用户手选/播成功的)
            fun audioRank(url: String) = when (sourceRepo.audioOf(url)) {
                "aac", "mp3" -> 0
                "" -> 1
                "mp2" -> 3
                "ac3", "dts" -> 4
                else -> 2
            }
            val best = ch.lines
                .filter { sourceRepo.probeResultFresh(it.url) && !sourceRepo.isKnownDead(it.url) }
                .minByOrNull { audioRank(it.url) }
            if (best != null) prefs.setPreferredLineUrl(ch.id, best.url)
        }
    }

    override fun onBuffering() {
        // 起播期间由 PlayerManager 的 8s 超时兜底（wasPlaying=false 时不计震荡）。
        // 这里处理两类卡顿：
        //  1) 假活震荡：READY→BUFFERING 下降沿反复出现（短暂 ready 让 position 动一下又把采样复位，
        //     旧版靠“连续 buffering 10s”永远数不到）。改为只数下降沿 + 窗口阈值 + 冷却。
        //  2) 真卡死：一直 buffering 完全不 ready，由 10s 看护兜底。
        runOnUiThread {
            val ch = currentChannel
            if (wasPlayingSinceLastBuffer) {
                wasPlayingSinceLastBuffer = false // 消费下降沿，一次 ready 只计一次
                val now = System.currentTimeMillis()
                if (now - lastRecoveryMs >= RECOVER_COOLDOWN_MS) {
                    if (oscillationWindowStartMs == 0L ||
                        now - oscillationWindowStartMs > OSCILLATION_WINDOW_MS
                    ) {
                        oscillationWindowStartMs = now
                        oscillationCount = 0
                    }
                    oscillationCount++
                    LiveMetrics.stallDetected(ch?.name ?: "", "oscillation#$oscillationCount")
                    if (oscillationCount >= OSCILLATION_THRESHOLD) {
                        oscillationCount = 0
                        oscillationWindowStartMs = 0L
                        triggerRecovery("假活震荡")
                        return@runOnUiThread
                    }
                }
            }
            armStallWatchdog() // 真卡死兜底（连续 buffering 到 10s）
        }
    }

    private fun armStallWatchdog() {
        cancelStallWatchdog()
        stallWatchdog = Runnable {
            val ch = currentChannel ?: return@Runnable
            Log.w("TvLive", "连续卡住超过 10s，触发分级恢复: ${ch.name}")
            LiveMetrics.stallDetected(ch.name, "hard-stall-10s")
            triggerRecovery("连续卡住")
        }.also { mainHandler.postDelayed(it, STALL_WATCHDOG_MS) }
    }

    private fun cancelStallWatchdog() {
        stallWatchdog?.let { mainHandler.removeCallbacks(it) }
        stallWatchdog = null
    }

    /**
     * S2 分级恢复（对标经验）：L1 重播当前线路 → L2 换源 → L3 换台。
     * 逐级升级、冷却互斥防风暴；稳定播放后由 onPlaying 归零等级。
     */
    private fun triggerRecovery(reason: String) {
        val now = System.currentTimeMillis()
        if (now - lastRecoveryMs < RECOVER_COOLDOWN_MS) {
            Log.d("TvLive", "恢复冷却中，跳过: $reason")
            return
        }
        cancelStallWatchdog()
        val ch = currentChannel ?: return
        lastRecoveryMs = now
        recoveryLevel = (recoveryLevel + 1).coerceAtMost(3)
        showTransientError("画面卡住，正在恢复（L$recoveryLevel）")
        when (recoveryLevel) {
            1 -> {
                LiveMetrics.recover(1, ch.name)
                // L1 重播：同一线路重新 prepare（可能是偶发解码器卡住），标记 retry
                player.playLine(ch, currentLineIndex, isRetry = true)
            }
            2 -> {
                LiveMetrics.recover(2, ch.name)
                if (failoverEnabled && ch.lines.size > 1) tryNextLine()
                else player.playLine(ch, currentLineIndex, isRetry = true)
            }
            else -> {
                LiveMetrics.recover(3, ch.name)
                // L3 换台：跳到下一个有线路的频道（兜底最后一招）
                switchChannel(+1)
            }
        }
    }

    /** 用户主动行为/进频道时清空自愈状态，避免上次遗留等级影响本次判断 */
    private fun resetRecoveryState() {
        recoveryLevel = 0
        oscillationCount = 0
        oscillationWindowStartMs = 0L
        wasPlayingSinceLastBuffer = false
        lastRecoveryMs = 0L
    }

    override fun onIdle() {}

    override fun onError(message: String) {
        runOnUiThread {
            cancelStallWatchdog()
            triggerRecovery("播放错误:$message")
        }
    }

    override fun onTimeout() {
        runOnUiThread {
            cancelStallWatchdog()
            triggerRecovery("起播超时")
        }
    }

    /** 画面有、音频解不了：清掉该频道的线路偏好并自动换线 */
    override fun onSilentLine() {
        runOnUiThread {
            currentChannel?.let { ch ->
                ch.lines.getOrNull(currentLineIndex)?.let { prefs.setPreferredLineUrl(ch.id, "") }
                val remain = ch.lines.indices.any { !lineFailedTried.contains(it) }
                if (remain) {
                    showTransientError("该线路音频无法解码，自动换线")
                    tryNextLine()
                } else {
                    showTransientError("全部线路音频都无法解码")
                }
            }
        }
    }

    // ================= 生命周期 =================

    override fun onResume() {
        super.onResume()
        // 安全阀：若上次菜单键 DOWN 置了标志但 UP 未到达（如按键中途切走），回到前台时清零，
        // 避免下一次只上报 UP 的遥控器被旧标志误拦截。
        menuDownHandled = false
        if (::player.isInitialized) player.playerInstance.playWhenReady = true

        // 精确闹钟权限只能跳系统设置开启。用户从设置页返回时，
        // 把此前以非精确方式设置的提醒升级为精确闹钟，无需用户重新预约。
        if (Build.VERSION.SDK_INT >= 31) {
            val granted = ReminderScheduler.canScheduleExact(this)
            if (exactAlarmWasGranted == false && granted) {
                upgradeRemindersToExact()
                showSnackbar("已开启精确提醒，待播提醒已更新")
            }
            exactAlarmWasGranted = granted
        }
    }

    override fun onPause() {
        super.onPause()
        // 产品决策：默认后台暂停（TV 独占观看场景，省带宽/电量）。
        // 用户在设置里开启「后台继续播放」后，退后台保持播放（需自行承担后台音频/资源占用）。
        if (::player.isInitialized && !backgroundPlay) {
            player.playerInstance.playWhenReady = false
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        infoBarRunnable?.let { mainHandler.removeCallbacks(it) }
        numberCommitRunnable?.let { mainHandler.removeCallbacks(it) }
        exitResetRunnable?.let { mainHandler.removeCallbacks(it) }
        cancelStallWatchdog()
        cancelEpgLongPress() // 撤销可能残留的长按定时器，避免 Activity 销毁后回调
        unregisterNetworkWatcher()
        LiveMetrics.dump()   // 会话结束输出指标汇总（adb logcat -s LIVE_METRIC 可抓）
        if (::player.isInitialized) player.release()
    }

    // ================= S3 断网自愈 =================

    /** 监听网络：断网时冻结播放并记埋点，联网后自动重播当前频道（对标经验 S3） */
    private fun registerNetworkWatcher() {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onLost(network: Network) {
                if (!isOnline(cm)) onNetworkGone()
            }

            override fun onUnavailable() = onNetworkGone()

            override fun onAvailable(network: Network) {
                if (isOnline(cm)) onNetworkBack()
            }
        }
        runCatching { cm.registerDefaultNetworkCallback(cb) }
        networkCallback = cb
    }

    private fun unregisterNetworkWatcher() {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        networkCallback?.let { runCatching { cm.unregisterNetworkCallback(it) } }
        networkCallback = null
    }

    private fun isOnline(cm: ConnectivityManager): Boolean =
        cm.activeNetwork?.let { cm.getNetworkCapabilities(it)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) } == true

    private fun onNetworkGone() {
        if (isOffline) return
        isOffline = true
        LiveMetrics.networkLost()
        runOnUiThread {
            if (::player.isInitialized) {
                wasPlayingBeforeOffline = player.playerInstance.playWhenReady
                player.playerInstance.playWhenReady = false   // 断网冻结，避免持续缓冲报错
            }
            cancelStallWatchdog()
            showTransientError("网络已断开，恢复后自动重播")
        }
    }

    private fun onNetworkBack() {
        if (!isOffline) return
        isOffline = false
        LiveMetrics.networkReplay()
        runOnUiThread {
            val ch = currentChannel
            if (wasPlayingBeforeOffline && ch != null) {
                // 直播流断网后 ExoPlayer 内部 buffer 已失效，必须重新 prepare 才能真正自愈
                resetRecoveryState()
                player.playLine(ch, currentLineIndex, isRetry = true)
                showSnackbar("网络已恢复，正在重播")
            }
        }
    }

    companion object {
        const val OK_LONG_PRESS_MS = 500L         // 播放页 OK 长按呼出 EPG 的时长阈值（不依赖 repeat 计数）
        const val PROBE_BOOT_DELAY_MS = 2_000L   // 首播起稳后再后台探测，不与首帧抢带宽
        const val PROBE_CONCURRENCY = 12          // 后台探测并发（统一口径，低配盒子友好）
        const val PROBE_NORMAL_LINES = 8          // 普通频道每条最多探测线路数（浙江全线路不受限）
        const val STALL_WATCHDOG_MS = 10_000L     // 连续 buffering 判定真卡死的时长
        const val OSCILLATION_WINDOW_MS = 10_000L // 假活震荡统计窗口
        const val OSCILLATION_THRESHOLD = 4       // 窗口内下降沿达到该次数判为假活
        const val RECOVER_COOLDOWN_MS = 8_000L    // 恢复冷却，防风暴
        const val STABLE_PLAY_MS = 20_000L        // 稳定播放超过此时长，恢复等级归零
    }
}




