package com.qingying.tv.ui

import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.qingying.tv.R
import com.qingying.tv.data.model.Channel
import com.qingying.tv.data.model.ChannelGroup

/** 分类列表适配器（支持二级展开：各省频道按省、地方频道按地区） */
class GroupAdapter(
    private val onSelect: (groupIndex: Int, subIndex: Int?) -> Unit,
) : RecyclerView.Adapter<GroupAdapter.VH>() {

    private sealed class Row {
        data class Main(
            val groupIndex: Int, val name: String, val count: Int,
            val expanded: Boolean, val selected: Boolean,
        ) : Row()

        data class Sub(
            val groupIndex: Int, val subIndex: Int, val name: String,
            val count: Int, val selected: Boolean,
        ) : Row()
    }

    private val groups = ArrayList<ChannelGroup>()
    private var selectedMain = 0
    private var selectedSub: Int? = null
    private val expandedSet = HashSet<Int>()
    private var rows: List<Row> = emptyList()

    fun submit(list: List<ChannelGroup>, selectMain: Int = selectedMain, selectSub: Int? = null) {
        groups.clear()
        groups.addAll(list)
        selectedMain = selectMain.coerceIn(0, (list.size - 1).coerceAtLeast(0))
        selectedSub = selectSub
        if (selectedSub != null) expandedSet.add(selectedMain) // 选中子组时自动展开
        rebuild()
    }

    fun setSelected(main: Int, sub: Int?) {
        selectedMain = main.coerceIn(0, (groups.size - 1).coerceAtLeast(0))
        selectedSub = sub
        if (sub != null) expandedSet.add(selectedMain)
        rebuild()
    }

    fun selectedName(): String {
        val g = groups.getOrNull(selectedMain) ?: return ""
        val s = selectedSub
        return if (s != null) g.subGroups?.getOrNull(s)?.name ?: g.name else g.name
    }

    /** 计算指定组/子组在当前行列表中的行位置（用于滚动定位） */
    fun positionOf(groupIndex: Int, subIndex: Int?): Int =
        rows.indexOfFirst { r ->
            when (r) {
                is Row.Main -> r.groupIndex == groupIndex && subIndex == null
                is Row.Sub -> r.groupIndex == groupIndex && r.subIndex == subIndex
            }
        }.let { if (it >= 0) it else 0 }

    /** 行位置 → (组下标, 子组下标)，遥控器导航用 */
    fun rowAt(pos: Int): Pair<Int, Int?>? = rows.getOrNull(pos)?.let { r ->
        when (r) {
            is Row.Main -> r.groupIndex to null
            is Row.Sub -> r.groupIndex to r.subIndex
        }
    }

    private fun rebuild() {
        val list = ArrayList<Row>()
        groups.forEachIndexed { gi, g ->
            val selectedMainRow = gi == selectedMain && selectedSub == null
            if (g.subGroups == null) {
                list.add(Row.Main(gi, g.name, g.channels.size, false, selectedMainRow))
            } else {
                val exp = expandedSet.contains(gi)
                val mark = if (exp) "▾ " else "▸ "
                list.add(Row.Main(gi, "$mark${g.name}", g.channels.size, exp, selectedMainRow))
                if (exp) {
                    g.subGroups.forEachIndexed { si, sub ->
                        list.add(
                            Row.Sub(gi, si, sub.name, sub.channels.size,
                                gi == selectedMain && si == selectedSub)
                        )
                    }
                }
            }
        }
        rows = list
        notifyDataSetChanged()
    }

    class VH(val root: android.view.View) : RecyclerView.ViewHolder(root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_channel_group, parent, false)
        return VH(v)
    }

    override fun getItemCount() = rows.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val row = rows[position]
        val name = holder.root.findViewById<TextView>(R.id.item_group_name)
        val ctx = holder.root.context
        name.text = when (row) {
            is Row.Main -> "${row.name}（${row.count}）"
            is Row.Sub -> "    ${row.name}（${row.count}）"
        }
        val selected = when (row) {
            is Row.Main -> row.selected
            is Row.Sub -> row.selected
        }
        name.setTextColor(ctx.getColor(if (selected) R.color.text_primary else R.color.text_secondary))
        name.textSize = if (row is Row.Sub) 13f else 15f
        val normalBg = ctx.getDrawable(if (selected) R.drawable.bg_group_selected else R.drawable.bg_item)
        val focusBg = ctx.getDrawable(R.drawable.bg_item)
        holder.root.background = normalBg
        // 选中项本身是实色背景，会让遥控器焦点框看不出来，这里按焦点态重新叠一层
        holder.root.setOnFocusChangeListener { v, hasFocus ->
            v.background = if (hasFocus) focusBg else normalBg
        }
        holder.root.setOnClickListener {
            when (row) {
                is Row.Main -> {
                    val g = groups[row.groupIndex]
                    if (g.subGroups != null) {
                        // 有子组：首次点击展开并进第一个子组；已展开则看主组全部
                        if (expandedSet.contains(row.groupIndex)) {
                            onSelect(row.groupIndex, null)
                        } else {
                            expandedSet.add(row.groupIndex)
                            onSelect(row.groupIndex, 0)
                        }
                    } else {
                        onSelect(row.groupIndex, null)
                    }
                }
                is Row.Sub -> onSelect(row.groupIndex, row.subIndex)
            }
        }
    }
}

/** 频道列表适配器 */
class ChannelAdapter(
    private val onClick: (Int) -> Unit,
    private val onLongClick: (Int) -> Unit,
) : RecyclerView.Adapter<ChannelAdapter.VH>() {

    private val items = ArrayList<Channel>()
    private val favoriteIds = HashSet<String>()
    private var playingId = ""
    private var startNo = 1

    fun submit(list: List<Channel>, favorites: Set<String>, playingId: String = this.playingId, startNo: Int = 1) {
        items.clear()
        items.addAll(list)
        favoriteIds.clear()
        favoriteIds.addAll(favorites)
        this.playingId = playingId
        this.startNo = startNo
        notifyDataSetChanged()
    }

    fun setPlaying(id: String) {
        val old = playingId
        playingId = id
        items.forEachIndexed { i, ch ->
            if (ch.id == old || ch.id == id) notifyItemChanged(i)
        }
    }

    fun refreshFavorites(favorites: Set<String>) {
        val old = favoriteIds.toSet()
        favoriteIds.clear()
        favoriteIds.addAll(favorites)
        items.forEachIndexed { i, ch ->
            if (old.contains(ch.id) != favoriteIds.contains(ch.id)) notifyItemChanged(i)
        }
    }

    class VH(val root: android.view.View) : RecyclerView.ViewHolder(root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_channel, parent, false)
        return VH(v)
    }

    override fun getItemCount() = items.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val ch = items[position]
        val no = holder.root.findViewById<TextView>(R.id.item_channel_no)
        val name = holder.root.findViewById<TextView>(R.id.item_channel_name)
        val logo = holder.root.findViewById<ImageView>(R.id.item_channel_logo)
        val star = holder.root.findViewById<ImageView>(R.id.item_channel_star)

        no.text = "${startNo + position}"
        val noLines = ch.lines.isEmpty()
        name.text = if (ch.id == playingId) "▶ ${ch.name}" else ch.name
        name.setTextColor(
            holder.root.context.getColor(
                when {
                    ch.id == playingId -> com.qingying.tv.R.color.accent
                    noLines -> com.qingying.tv.R.color.text_dim       // 无线路频道灰显
                    else -> com.qingying.tv.R.color.text_primary
                }
            )
        )
        if (noLines) name.text = "${name.text}（暂无线路）"

        if (ch.logo.isNotBlank()) {
            logo.visibility = android.view.View.VISIBLE
            // 台标双源：主库失败后自动尝试备用台标库，再失败回退默认电视图标
            logo.load(ch.logo) {
                crossfade(false)
                placeholder(R.drawable.ic_tv)
                error(R.drawable.ic_tv)
                listener(onError = { _, _ ->
                    val key = ch.tvgId.takeIf { it.isNotBlank() }
                        ?: ch.name.substringBefore("(").substringBefore("[").trim()
                    // 备用库用不同域名/不同 CDN，构成真正的双源冗余（主库挂了还能显示台标）
                    val alt = com.qingying.tv.data.repo.SourceRepository.logoAltUrl(key)
                    logo.load(alt) {
                        crossfade(false)
                        error(R.drawable.ic_tv)
                    }
                })
            }
        } else {
            logo.visibility = android.view.View.VISIBLE
            logo.setImageResource(R.drawable.ic_tv)
        }

        star.visibility = if (favoriteIds.contains(ch.id)) android.view.View.VISIBLE else android.view.View.GONE
        star.setImageResource(
            if (favoriteIds.contains(ch.id)) R.drawable.ic_star_filled else R.drawable.ic_star_outline
        )

        holder.root.setOnClickListener { onClick(position) }
        holder.root.setOnLongClickListener {
            onLongClick(position)
            true
        }
    }
}

/** EPG 节目单适配器 */
class EpgAdapter(
    private val onClick: (Int) -> Unit,
) : RecyclerView.Adapter<EpgAdapter.VH>() {

    private val items = ArrayList<com.qingying.tv.data.model.EpgProgramme>()
    private var nowMs = 0L
    private val remindedStarts = HashSet<Long>()

    fun submit(list: List<com.qingying.tv.data.model.EpgProgramme>, nowMs: Long, reminded: Set<Long> = emptySet()) {
        items.clear()
        items.addAll(list)
        this.nowMs = nowMs
        remindedStarts.clear()
        remindedStarts.addAll(reminded)
        notifyDataSetChanged()
    }

    fun markReminded(startMs: Long) {
        remindedStarts.add(startMs)
        items.forEachIndexed { i, p -> if (p.startMs == startMs) notifyItemChanged(i) }
    }

    class VH(val root: android.view.View) : RecyclerView.ViewHolder(root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_epg, parent, false)
        return VH(v)
    }

    override fun getItemCount() = items.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val p = items[position]
        val time = holder.root.findViewById<TextView>(R.id.item_epg_time)
        val state = holder.root.findViewById<TextView>(R.id.item_epg_state)
        val title = holder.root.findViewById<TextView>(R.id.item_epg_title)

        val fmt = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault())
        time.text = "${fmt.format(java.util.Date(p.startMs))} - ${fmt.format(java.util.Date(p.stopMs))}"
        title.text = p.title

        val ctx = holder.root.context
        when {
            nowMs >= p.stopMs -> {
                state.text = "已结束"
                state.setTextColor(ctx.getColor(com.qingying.tv.R.color.past_gray))
                title.setTextColor(ctx.getColor(com.qingying.tv.R.color.text_dim))
            }
            nowMs >= p.startMs -> {
                state.text = "正在播放"
                state.setTextColor(ctx.getColor(com.qingying.tv.R.color.live_green))
                title.setTextColor(ctx.getColor(com.qingying.tv.R.color.accent))
            }
            remindedStarts.contains(p.startMs) -> {
                state.text = "已预约提醒"
                state.setTextColor(ctx.getColor(com.qingying.tv.R.color.star_gold))
                title.setTextColor(ctx.getColor(com.qingying.tv.R.color.text_primary))
            }
            else -> {
                state.text = "未开始"
                state.setTextColor(ctx.getColor(com.qingying.tv.R.color.warn_orange))
                title.setTextColor(ctx.getColor(com.qingying.tv.R.color.text_primary))
            }
        }

        holder.root.setOnClickListener { onClick(position) }
    }
}
