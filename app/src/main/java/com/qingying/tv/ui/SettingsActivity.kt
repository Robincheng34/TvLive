package com.qingying.tv.ui

import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.Bundle
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.qingying.tv.BuildConfig
import com.qingying.tv.R
import com.qingying.tv.databinding.ActivitySettingsBinding
import com.qingying.tv.data.repo.EpgRepository
import com.qingying.tv.data.repo.PrefsRepository
import com.qingying.tv.data.repo.SourceRepository
import com.qingying.tv.probe.ChannelProbe
import com.qingying.tv.reminder.ReminderStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** 设置页：源管理 / EPG / 播放 / 提醒 */
class SettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySettingsBinding
    private lateinit var prefs: PrefsRepository
    private lateinit var sourceRepo: SourceRepository
    private lateinit var epgRepo: EpgRepository

    private val pickFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            lifecycleScope.launch {
                runCatching {
                    val text = contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }.orEmpty()
                    val name = "导入-${System.currentTimeMillis() % 100000}"
                    val count = sourceRepo.importLocalFile(name, text)
                    if (count > 0) {
                        sourceRepo.invalidateCache()
                        Toast.makeText(this@SettingsActivity, "导入成功：$count 个频道，已保存为订阅", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(this@SettingsActivity, "文件中未解析到频道", Toast.LENGTH_SHORT).show()
                    }
                }.onFailure {
                    Toast.makeText(this@SettingsActivity, "导入失败：${it.message}", Toast.LENGTH_SHORT).show()
                }
                refreshStats()
            }
        }
    }

    private val isTvDevice: Boolean by lazy {
        (resources.configuration.uiMode and Configuration.UI_MODE_TYPE_MASK) ==
            Configuration.UI_MODE_TYPE_TELEVISION
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        // TV 端保持横屏锁定，手机端允许旋转
        if (isTvDevice) {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }

        prefs = PrefsRepository(this)
        sourceRepo = SourceRepository(this, prefs)
        epgRepo = EpgRepository(this)

        binding.btnAddUrl.setOnClickListener { showAddUrlDialog() }
        binding.btnImportFile.setOnClickListener { pickFile.launch(arrayOf("*/*")) }

        binding.btnBuiltinToggle.setOnClickListener {
            lifecycleScope.launch {
                val next = !prefs.builtinEnabled.first()
                prefs.setBuiltinEnabled(next)
                sourceRepo.invalidateCache()
                updateToggles()
                Toast.makeText(this@SettingsActivity, "内置源已${if (next) "开启" else "关闭"}，返回后重新拉取", Toast.LENGTH_SHORT).show()
            }
        }

        binding.btnRefreshSources.setOnClickListener {
            lifecycleScope.launch {
                Toast.makeText(this@SettingsActivity, "正在重新拉取直播源…", Toast.LENGTH_SHORT).show()
                sourceRepo.invalidateCache()
                val channels = runCatching { sourceRepo.loadChannels(forceRefresh = true) }.getOrDefault(emptyList())
                Toast.makeText(this@SettingsActivity, "拉取完成：${channels.size} 个频道", Toast.LENGTH_SHORT).show()
                refreshStats()
            }
        }

        binding.btnClearSubs.setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("清空订阅")
                .setMessage("将删除全部手动添加的订阅地址（内置源不受影响），确定吗？")
                .setPositiveButton("确定") { _, _ ->
                    lifecycleScope.launch {
                        prefs.clearSubscriptions()
                        sourceRepo.invalidateCache()
                        refreshStats()
                        Toast.makeText(this@SettingsActivity, "订阅已清空", Toast.LENGTH_SHORT).show()
                    }
                }
                .setNegativeButton("取消", null)
                .show()
        }

        binding.btnEpgToggle.setOnClickListener {
            lifecycleScope.launch {
                val next = !prefs.epgEnabled.first()
                prefs.setEpgEnabled(next)
                updateToggles()
            }
        }

        binding.btnRefreshEpg.setOnClickListener {
            lifecycleScope.launch {
                Toast.makeText(this@SettingsActivity, "正在拉取节目单…", Toast.LENGTH_SHORT).show()
                // 先确保源已加载，epgUrls() 才有 x-tvg-url 的结果
                runCatching { sourceRepo.loadChannels() }
                epgRepo.invalidate()
                val builtin = sourceRepo.loadBuiltinDefs()
                    .mapNotNull { it.takeIf { d -> d.note.startsWith("epg:") }?.note?.removePrefix("epg:") }
                val urls = (sourceRepo.epgUrls() + builtin).map { it.trim() }
                    .filter { it.isNotBlank() }.distinct()
                val ok = runCatching { epgRepo.load(urls, force = true) }.getOrDefault(false)
                Toast.makeText(
                    this@SettingsActivity,
                    if (ok) "节目单更新完成" else "节目单拉取失败（源不可达）",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }

        binding.btnFailoverToggle.setOnClickListener {
            lifecycleScope.launch {
                val next = !prefs.failoverEnabled.first()
                prefs.setFailoverEnabled(next)
                updateToggles()
            }
        }

        binding.btnBackgroundToggle.setOnClickListener {
            lifecycleScope.launch {
                val next = !prefs.backgroundPlay.first()
                prefs.setBackgroundPlay(next)
                updateToggles()
                Toast.makeText(
                    this@SettingsActivity,
                    if (next) "已开启后台播放：退到桌面仍继续播放" else "已关闭后台播放：退到桌面将暂停",
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }

        binding.btnBootToggle.setOnClickListener {
            lifecycleScope.launch {
                val next = !prefs.bootStart.first()
                prefs.setBootStart(next)
                updateToggles()
                Toast.makeText(
                    this@SettingsActivity,
                    if (next) "已开启开机自启；部分品牌需再到系统「自启动管理」中允许本应用" else "已关闭开机自启",
                    Toast.LENGTH_LONG,
                ).show()
            }
        }

        binding.btnHttpsOnlyToggle.setOnClickListener {
            lifecycleScope.launch {
                val next = !prefs.httpsOnly.first()
                prefs.setHttpsOnly(next)
                sourceRepo.invalidateCache()
                updateToggles()
                Toast.makeText(
                    this@SettingsActivity,
                    if (next) "仅 HTTPS 已开启：返回后重新拉取，http 源将被跳过" else "仅 HTTPS 已关闭：返回后重新拉取",
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }

        binding.btnClearReminders.setOnClickListener {
            ReminderStore.clearAll(this)
            Toast.makeText(this, "提醒记录已清空", Toast.LENGTH_SHORT).show()
        }

        binding.tvAbout.text = "轻映TV v${BuildConfig.VERSION_NAME}\nAndroid TV 直播播放器 · Media3 ExoPlayer"

        updateToggles()
        refreshStats()

        // TV 端：进入设置页先把焦点落到第一个按钮，避免「画面上看不到焦点」
        if (isTvDevice) {
            binding.btnAddUrl.post { binding.btnAddUrl.requestFocus() }
        }
    }

    private fun updateToggles() {
        lifecycleScope.launch {
            val builtin = prefs.builtinEnabled.first()
            val epg = prefs.epgEnabled.first()
            val failover = prefs.failoverEnabled.first()
            val background = prefs.backgroundPlay.first()
            val httpsOnly = prefs.httpsOnly.first()
            val bootStart = prefs.bootStart.first()
            binding.btnBuiltinToggle.text = "内置候选源：${if (builtin) "开启" else "关闭"}"
            binding.btnEpgToggle.text = "电子节目单：${if (epg) "开启" else "关闭"}"
            binding.btnFailoverToggle.text = "播放失败自动换线路：${if (failover) "开启" else "关闭"}"
            binding.btnBackgroundToggle.text = "退到后台继续播放：${if (background) "开启" else "关闭"}"
            binding.btnHttpsOnlyToggle.text = "仅允许 HTTPS 源：${if (httpsOnly) "开启" else "关闭"}"
            binding.btnBootToggle.text = "开机自启动：${if (bootStart) "开启" else "关闭"}"
        }
    }

    private fun refreshStats() {
        lifecycleScope.launch {
            val channels = runCatching { sourceRepo.loadChannels() }.getOrDefault(emptyList())
            val sources = sourceRepo.activeSources()
            binding.tvSourceStat.text =
                "共 ${channels.size} 个频道 · ${channels.map { it.groupName }.distinct().size} 个分类 · ${sources.size} 个启用源"
        }
    }

    private fun showAddUrlDialog() {
        val input = android.widget.EditText(this).apply {
            hint = "https://example.com/playlist.m3u"
            setSingleLine()
        }
        val container = android.widget.FrameLayout(this).apply {
            setPadding(60, 40, 60, 0)
            addView(input)
        }
        AlertDialog.Builder(this)
            .setTitle("添加订阅地址")
            .setMessage("输入 m3u / m3u8 订阅链接")
            .setView(container)
            .setPositiveButton("添加") { _, _ ->
                val url = input.text.toString().trim()
                if (url.startsWith("http")) {
                    lifecycleScope.launch {
                        prefs.addSubscription("", url)
                        sourceRepo.invalidateCache()
                        refreshStats()
                        Toast.makeText(this@SettingsActivity, "已添加，返回后自动加载", Toast.LENGTH_SHORT).show()
                    }
                } else {
                    Toast.makeText(this, "请输入 http/https 开头的地址", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }
}
