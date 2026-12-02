package com.trailpeak.hikemap

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID

class TrackListActivity : AppCompatActivity() {

    private lateinit var tvSummaryStats: TextView
    private lateinit var monthlyChart: MonthlyBarChartView
    private lateinit var etSearch: EditText
    private lateinit var rvTracks: RecyclerView

    private var allTracks = mutableListOf<SavedTrack>()
    private var selectedGroup: String? = null
    private lateinit var adapter: TrackAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_track_list)

        tvSummaryStats = findViewById(R.id.tvSummaryStats)
        monthlyChart = findViewById(R.id.monthlyChart)
        etSearch = findViewById(R.id.etSearchTrack)
        rvTracks = findViewById(R.id.rvTracks)

        findViewById<ImageButton>(R.id.btnBack).setOnClickListener { finish() }
        findViewById<MaterialButton>(R.id.btnFilterGroup).setOnClickListener { showGroupFilterDialog() }
        findViewById<MaterialButton>(R.id.btnMergeCompare).setOnClickListener { showMergeOrCompareDialog() }

        adapter = TrackAdapter { track ->
            startActivity(Intent(this, TrackDetailActivity::class.java).putExtra("track_id", track.id))
        }
        rvTracks.layoutManager = LinearLayoutManager(this)
        rvTracks.adapter = adapter

        etSearch.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) { applyFilters() }
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        })
    }

    override fun onResume() {
        super.onResume()
        allTracks = LocalStore.loadTracks(this)
        updateSummaryAndChart()
        applyFilters()
    }

    private fun updateSummaryAndChart() {
        val totalKm = allTracks.sumOf { TrackFormats.distanceMeters(it.points) } / 1000.0
        val totalHrs = allTracks.sumOf { it.durationMs } / 3600000.0
        tvSummaryStats.text = String.format(
            Locale.US, "共 %d 条轨迹 · 总里程 %.1f km · 总用时 %.1f h",
            allTracks.size, totalKm, totalHrs
        )

        val cal = Calendar.getInstance()
        val fmt = SimpleDateFormat("M月", Locale.CHINA)
        val ymFmt = SimpleDateFormat("yyyy-MM", Locale.US)
        val monthMap = linkedMapOf<String, Pair<String, Double>>()
        for (i in 5 downTo 0) {
            val c = (cal.clone() as Calendar).apply { add(Calendar.MONTH, -i) }
            monthMap[ymFmt.format(c.time)] = Pair(fmt.format(c.time), 0.0)
        }
        for (t in allTracks) {
            val key = ymFmt.format(Date(t.createdAtMs))
            monthMap[key]?.let { (lbl, km) ->
                monthMap[key] = Pair(lbl, km + TrackFormats.distanceMeters(t.points) / 1000.0)
            }
        }
        monthlyChart.setData(monthMap.values.toList())
    }

    private fun applyFilters() {
        val q = etSearch.text.toString().trim().lowercase(Locale.US)
        val filtered = allTracks.filter { t ->
            (selectedGroup == null || t.group == selectedGroup) &&
                (q.isEmpty() || t.name.lowercase(Locale.US).contains(q) || t.group.lowercase(Locale.US).contains(q))
        }
        adapter.submit(filtered)
    }

    private fun showGroupFilterDialog() {
        val groups = listOf("全部分组") + allTracks.map { it.group }.distinct()
        AlertDialog.Builder(this)
            .setTitle("按分组筛选")
            .setItems(groups.toTypedArray()) { _, which ->
                selectedGroup = if (which == 0) null else groups[which]
                applyFilters()
            }
            .show()
    }

    private fun showMergeOrCompareDialog() {
        if (allTracks.size < 2) {
            Toast.makeText(this, "至少需要 2 条轨迹才能合并或对比", Toast.LENGTH_SHORT).show()
            return
        }
        val names = allTracks.map { it.name }.toTypedArray()
        val checked = BooleanArray(names.size)
        AlertDialog.Builder(this)
            .setTitle("选择轨迹（勾选 2 条以上合并，或 2 条对比）")
            .setMultiChoiceItems(names, checked) { _, which, isChecked -> checked[which] = isChecked }
            .setPositiveButton("合并为新轨迹") { _, _ ->
                val chosen = allTracks.filterIndexed { idx, _ -> checked[idx] }
                if (chosen.size < 2) return@setPositiveButton
                val merged = SavedTrack(
                    id = UUID.randomUUID().toString(),
                    name = "合并：${chosen.first().name} 等${chosen.size}条",
                    group = "合并轨迹",
                    durationMs = chosen.sumOf { it.durationMs },
                    points = chosen.flatMap { it.points }
                )
                LocalStore.upsertTrack(this, merged)
                allTracks = LocalStore.loadTracks(this)
                updateSummaryAndChart()
                applyFilters()
                Toast.makeText(this, "已合并为新轨迹", Toast.LENGTH_SHORT).show()
            }
            .setNeutralButton("两条对比") { _, _ ->
                val chosen = allTracks.filterIndexed { idx, _ -> checked[idx] }
                if (chosen.size != 2) {
                    Toast.makeText(this, "请恰好勾选 2 条轨迹进行对比", Toast.LENGTH_SHORT).show()
                    return@setNeutralButton
                }
                val a = chosen[0]
                val b = chosen[1]
                val dA = TrackFormats.distanceMeters(a.points) / 1000.0
                val dB = TrackFormats.distanceMeters(b.points) / 1000.0
                val (gA, _, mA) = TrackFormats.elevationStats(a.points)
                val (gB, _, mB) = TrackFormats.elevationStats(b.points)
                AlertDialog.Builder(this)
                    .setTitle("两条轨迹对比")
                    .setMessage(
                        "① ${a.name}\n里程：${String.format(Locale.US, "%.2f", dA)} km | 爬升：+${gA.toInt()} m | 最高：${mA.toInt()} m\n\n" +
                            "② ${b.name}\n里程：${String.format(Locale.US, "%.2f", dB)} km | 爬升：+${gB.toInt()} m | 最高：${mB.toInt()} m"
                    )
                    .setPositiveButton("关闭", null)
                    .show()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private class TrackAdapter(private val onClick: (SavedTrack) -> Unit) :
        RecyclerView.Adapter<TrackAdapter.VH>() {

        private var items: List<SavedTrack> = emptyList()
        private val dateFmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)

        fun submit(list: List<SavedTrack>) {
            items = list
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val v = LayoutInflater.from(parent.context).inflate(R.layout.item_track_card, parent, false)
            return VH(v)
        }

        override fun getItemCount(): Int = items.size

        override fun onBindViewHolder(holder: VH, position: Int) {
            val t = items[position]
            val distKm = TrackFormats.distanceMeters(t.points) / 1000.0
            val (gain, _, maxAlt) = TrackFormats.elevationStats(t.points)
            holder.tvName.text = t.name
            holder.tvMeta.text = "${t.group} · ${dateFmt.format(Date(t.createdAtMs))} · ${t.points.size} 点"
            holder.tvStats.text = String.format(Locale.US, "%.2f km · 爬升 +%dm · 最高 %dm", distKm, gain.toInt(), maxAlt.toInt())
            holder.colorStrip.setBackgroundColor(runCatching { Color.parseColor(t.colorHex) }.getOrDefault(Color.parseColor("#007AFF")))
            holder.itemView.setOnClickListener { onClick(t) }
        }

        class VH(v: View) : RecyclerView.ViewHolder(v) {
            val colorStrip: View = v.findViewById(R.id.viewColorStrip)
            val tvName: TextView = v.findViewById(R.id.tvTrackName)
            val tvMeta: TextView = v.findViewById(R.id.tvTrackMeta)
            val tvStats: TextView = v.findViewById(R.id.tvTrackStats)
        }
    }
}
