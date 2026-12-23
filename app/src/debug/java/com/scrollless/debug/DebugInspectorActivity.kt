package com.scrollless.debug

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.scrollless.R
import com.scrollless.databinding.ActivityDebugInspectorBinding

class DebugInspectorActivity : AppCompatActivity() {

    private lateinit var binding: ActivityDebugInspectorBinding

    private val labels = listOf(
        "REELS",
        "HOME_FEED",
        "STORIES",
        "EXPLORE",
        "PROFILE",
        "COMMENTS",
        "SHARE_SHEET",
        "DMS",
        "OTHER"
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityDebugInspectorBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, labels)
        binding.labelSpinner.adapter = adapter

        binding.armCaptureButton.setOnClickListener {
            val label = binding.labelSpinner.selectedItem as String
            DebugHierarchyInspector.armCapture(label)
            updateUi()
        }

        binding.refreshButton.setOnClickListener {
            updateUi()
        }

        binding.copyButton.setOnClickListener {
            val report = DebugHierarchyInspector.readReport(this)
            if (report.isBlank()) {
                Toast.makeText(this, R.string.debug_inspector_empty, Toast.LENGTH_SHORT).show()
            } else {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("ScrollLess Redacted Report", report))
                Toast.makeText(this, R.string.debug_inspector_copied, Toast.LENGTH_SHORT).show()
            }
        }

        binding.clearButton.setOnClickListener {
            DebugHierarchyInspector.clearReport(this)
            Toast.makeText(this, R.string.debug_inspector_cleared, Toast.LENGTH_SHORT).show()
            updateUi()
        }
    }

    override fun onResume() {
        super.onResume()
        updateUi()
    }

    private fun updateUi() {
        binding.inspectorStatusText.text = DebugHierarchyInspector.getStatusSummary()
        val report = DebugHierarchyInspector.readReport(this)
        binding.reportPreviewText.text = if (report.isBlank()) {
            getString(R.string.debug_inspector_empty)
        } else {
            // Keep preview responsive for large reports while Copy exports the full file.
            if (report.length > 16_000) {
                "... (showing last 16,000 chars of ${report.length}; use Copy report for full text)\n\n" +
                    report.takeLast(16_000)
            } else {
                report
            }
        }
    }
}
