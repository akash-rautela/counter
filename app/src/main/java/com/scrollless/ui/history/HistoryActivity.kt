package com.scrollless.ui.history

import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.scrollless.R
import com.scrollless.analytics.AnalyticsManager
import com.scrollless.analytics.WeekComparison
import com.scrollless.database.AppDatabase
import com.scrollless.database.DailyStats
import com.scrollless.databinding.ActivityHistoryBinding
import com.scrollless.preferences.AppPreferences
import com.scrollless.ui.CustomThemeHelper
import com.scrollless.ui.Formatters
import kotlinx.coroutines.launch
import java.time.LocalDate

class HistoryActivity : AppCompatActivity() {

    private lateinit var binding: ActivityHistoryBinding
    private lateinit var appPreferences: AppPreferences
    private lateinit var statsDao: com.scrollless.database.StatsDao

    private var selectedDays: Int = 7
    private var allRetainedRecords: List<DailyStats> = emptyList()
    private var installDate: LocalDate = LocalDate.now()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityHistoryBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        appPreferences = AppPreferences(applicationContext)
        statsDao = AppDatabase.getInstance(applicationContext).statsDao()

        binding.backButton.setOnClickListener { finish() }
        binding.range7Button.setOnClickListener { selectRange(7) }
        binding.range30Button.setOnClickListener { selectRange(30) }
        binding.range90Button.setOnClickListener { selectRange(90) }

        // Load history only when this screen is opened (Section 7).
        lifecycleScope.launch {
            val today = LocalDate.now()
            val settings = appPreferences.getSettings()
            CustomThemeHelper.applyIfCustom(this@HistoryActivity, settings)
            installDate = try {
                if (settings.installDate.isBlank()) today else LocalDate.parse(settings.installDate)
            } catch (_: Exception) {
                today
            }
            val oldest = AnalyticsManager.oldestRetainedDate(today).toString()
            allRetainedRecords = statsDao.getRange(oldest, today.toString())
            selectRange(7)
        }
    }

    private fun selectRange(days: Int) {
        selectedDays = days
        updateTabStyles(days)

        val today = LocalDate.now()
        val summary = AnalyticsManager.summarizePeriod(
            records = allRetainedRecords,
            today = today,
            installDate = installDate,
            periodDays = days
        )

        binding.periodTotalTitle.text = when (days) {
            7 -> getString(R.string.history_total_label_7)
            30 -> getString(R.string.history_total_label_30)
            else -> getString(R.string.history_total_label_90)
        }
        binding.periodTotalReels.text = resources.getQuantityString(
            R.plurals.overlay_reels_count,
            summary.totalReels,
            summary.totalReels
        )
        binding.historyChart.setData(summary.dailySeries)
        binding.avgReelsText.text = Formatters.formatAverage(summary.averageReelsPerDay)
        binding.totalActiveText.text = Formatters.formatDurationCompact(summary.totalActiveMs)
        binding.totalSessionText.text = Formatters.formatDurationCompact(summary.totalSessionMs)

        binding.highestDayText.text = summary.highestDay?.let {
            "${Formatters.formatShortDate(it.date)} — ${it.reelsCount} Reels"
        } ?: getString(R.string.history_highest_none)

        binding.weekComparisonText.text = when (val comp = summary.weekComparison) {
            WeekComparison.NotEnoughData -> getString(R.string.history_not_enough_data)
            is WeekComparison.Ready -> {
                val sign = if (comp.deltaReels >= 0) "+" else ""
                val pctPart = comp.percentChange?.let { " (${if (it >= 0) "+" else ""}$it%)" } ?: ""
                "${comp.last7Reels} vs ${comp.previous7Reels} ($sign${comp.deltaReels}$pctPart)"
            }
        }

        renderBreakdown(summary.dailySeries.reversed())
    }

    private fun updateTabStyles(days: Int) {
        val pairs = listOf(
            7 to binding.range7Button,
            30 to binding.range30Button,
            90 to binding.range90Button
        )
        for ((tabDays, btn) in pairs) {
            applySelectedStyle(btn, tabDays == days)
        }
    }

    private fun applySelectedStyle(button: Button, selected: Boolean) {
        if (selected) {
            button.backgroundTintList = ContextCompat.getColorStateList(this, R.color.sl_accent)
            button.setTextColor(ContextCompat.getColor(this, R.color.sl_on_accent))
        } else {
            button.backgroundTintList = ContextCompat.getColorStateList(this, R.color.sl_surface)
            button.setTextColor(ContextCompat.getColor(this, R.color.sl_text_primary))
        }
    }

    private fun renderBreakdown(rows: List<DailyStats>) {
        val container = binding.breakdownContainer
        container.removeAllViews()

        if (rows.isEmpty()) {
            val tv = TextView(this).apply {
                text = getString(R.string.history_empty)
                setTextColor(ContextCompat.getColor(this@HistoryActivity, R.color.sl_text_secondary))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            }
            container.addView(tv)
            return
        }

        val dividerColor = ContextCompat.getColor(this, R.color.sl_divider)
        val primaryColor = ContextCompat.getColor(this, R.color.sl_text_primary)
        val secondaryColor = ContextCompat.getColor(this, R.color.sl_text_secondary)

        rows.forEachIndexed { index, item ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(8), 0, dp(8))
            }
            val dateView = TextView(this).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                text = Formatters.formatShortDate(item.date)
                setTextColor(primaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            }
            val detailView = TextView(this).apply {
                text = "${item.reelsCount} Reels · ${Formatters.formatDurationCompact(item.activeDurationMs)} active"
                setTextColor(secondaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            }
            row.addView(dateView)
            row.addView(detailView)
            container.addView(row)

            if (index < rows.lastIndex) {
                val divider = View(this).apply {
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1))
                    setBackgroundColor(dividerColor)
                }
                container.addView(divider)
            }
        }
    }

    private fun dp(value: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        value.toFloat(),
        resources.displayMetrics
    ).toInt()
}
