package com.ez.zalopet

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.ez.zalopet.shared.Mascot
import com.ez.zalopet.shared.MascotCatalog
import com.ez.zalopet.shared.PetHtml
import com.ez.zalopet.shared.PetProtocol
import java.util.concurrent.TimeUnit

/**
 * Settings / dashboard for the pet living inside Zalo.
 * All state lives in this process ([PetStore]); the code hooked into Zalo reads and
 * updates it through [PetConfigProvider].
 */
class MainActivity : AppCompatActivity() {

    private val bg = Color.parseColor("#0B1220")
    private val panel = Color.parseColor("#111C2E")
    private val rowBg = Color.parseColor("#1E293B")
    private val textColor = Color.parseColor("#E2E8F0")
    private val muted = Color.parseColor("#94A3B8")
    private val green = Color.parseColor("#4ADE80")
    private val amber = Color.parseColor("#FBBF24")

    private lateinit var preview: WebView
    private lateinit var statusView: TextView
    private lateinit var statsView: TextView
    private lateinit var sizeLabel: TextView
    private lateinit var enabledSwitch: Switch
    private lateinit var holdOpenSwitch: Switch
    private lateinit var sizeSeek: SeekBar
    private lateinit var grid: GridLayout
    private lateinit var logView: TextView

    private val mascotButtons = LinkedHashMap<String, Button>()
    private var catalog: List<Mascot> = emptyList()
    private var previewStage = "idle"
    private var loadedPreviewMascot: String? = null

    /** Hooked by XposedInit (self scope) to return true while the module is loaded. */
    fun isModuleActive(): Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        catalog = MascotCatalog.load(readAssetText("mascots.json"))

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(22), dp(18), dp(28))
        }
        val scroll = ScrollView(this).apply {
            setBackgroundColor(bg)
            isFillViewport = true
            addView(root, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        setContentView(scroll)

        // Header
        root.addView(TextView(this).apply {
            text = "🐾 ZaloPet"
            textSize = 26f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.parseColor("#F8FAFC"))
        })
        root.addView(TextView(this).apply {
            text = "Pet chibi sống trong Zalo — hook runtime, không sửa APK Zalo"
            textSize = 13f
            setTextColor(muted)
            setPadding(0, dp(4), 0, 0)
        })
        statusView = TextView(this).apply {
            textSize = 13f
            setPadding(0, dp(10), 0, 0)
        }
        root.addView(statusView)

        // Preview card
        val card = FrameLayout(this).apply {
            background = rounded(panel, 18, Color.parseColor("#1E293B"))
            clipToOutline = true
        }
        root.addView(card, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(210)).apply {
            topMargin = dp(14)
        })
        preview = WebView(this).apply {
            setBackgroundColor(Color.TRANSPARENT)
            settings.javaScriptEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.domStorageEnabled = false
            isVerticalScrollBarEnabled = false
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    preview.evaluateJavascript("window.PetStage && window.PetStage.set('$previewStage')", null)
                }
            }
        }
        card.addView(preview, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ).apply {
            setMargins(dp(8), dp(8), dp(8), dp(8))
        })

        // Stage test buttons
        val stageRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(8), 0, 0)
        }
        root.addView(stageRow)
        val stages = listOf(
            "idle" to "Đứng",
            "typing" to "Gõ",
            "thinking" to "Nghĩ",
            "done" to "Xong",
            "pet" to "Vuốt",
            "action" to "Gag"
        )
        for ((stage, label) in stages) {
            val b = smallButton(label)
            b.setOnClickListener { showPreviewStage(stage) }
            stageRow.addView(b, LinearLayout.LayoutParams(0, dp(38), 1f).apply {
                setMargins(dp(2), 0, dp(2), 0)
            })
        }

        // Stats
        statsView = TextView(this).apply {
            textSize = 14f
            setTextColor(textColor)
            setPadding(0, dp(14), 0, 0)
        }
        root.addView(statsView)

        // Actions
        val actionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(8), 0, 0)
        }
        root.addView(actionRow)
        val petBtn = smallButton("💖 Vuốt +1")
        val feedBtn = smallButton("🍱 Cho ăn +5")
        val resetBtn = smallButton("↺ Reset")
        for (b in listOf(petBtn, feedBtn, resetBtn)) {
            actionRow.addView(b, LinearLayout.LayoutParams(0, dp(42), 1f).apply {
                setMargins(dp(2), 0, dp(2), 0)
            })
        }
        petBtn.setOnClickListener {
            PetStore.pet(PetStore.prefs(this))
            toast("♥ +${PetProtocol.PET_AFFECTION} hảo cảm")
            refreshUi()
        }
        feedBtn.setOnClickListener {
            val fed = PetStore.feed(PetStore.prefs(this))
            toast(if (fed) "♥ +${PetProtocol.FEED_AFFECTION} — pet đã ăn no!" else "Pet chưa đói, thử lại sau ít phút")
            refreshUi()
        }
        resetBtn.setOnClickListener {
            PetStore.reset(PetStore.prefs(this))
            loadedPreviewMascot = null
            toast("Đã reset về mặc định")
            refreshUi()
        }

        // Enable switch
        enabledSwitch = Switch(this).apply {
            text = "Bật pet trong Zalo"
            textSize = 15f
            setTextColor(textColor)
            setPadding(0, dp(8), 0, 0)
            setOnCheckedChangeListener { _, checked ->
                PetStore.apply(PetStore.prefs(this@MainActivity), Bundle().apply {
                    putBoolean(PetProtocol.KEY_ENABLED, checked)
                })
            }
        }
        root.addView(enabledSwitch)

        // Long-press pet inside Zalo -> open the ZaloPet app instead of the menu (toggle)
        holdOpenSwitch = Switch(this).apply {
            text = "Giữ lâu để mở app ZaloPet (tắt = menu tương tác)"
            textSize = 15f
            setTextColor(textColor)
            setPadding(0, dp(4), 0, 0)
            setOnCheckedChangeListener { _, checked ->
                PetStore.apply(PetStore.prefs(this@MainActivity), Bundle().apply {
                    putBoolean(PetProtocol.KEY_HOLD_TO_OPEN, checked)
                })
            }
        }
        root.addView(holdOpenSwitch)

        // Apply to Zalo / force-stop and reopen Zalo
        val zaloCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(10), 0, 0)
        }
        root.addView(zaloCol)
        val applyBtn = smallButton("✅ Áp dụng vào Zalo").apply { textSize = 13f }
        val restartBtn = smallButton("🔄 Buộc dừng & mở lại Zalo").apply { textSize = 13f }
        for (b in listOf(applyBtn, restartBtn)) {
            zaloCol.addView(b, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(44)
            ).apply {
                setMargins(dp(2), dp(3), dp(2), dp(3))
            })
        }
        applyBtn.setOnClickListener { applyToZalo() }
        restartBtn.setOnClickListener { restartZalo("Đang buộc dừng và mở lại Zalo…") }

        // Size slider
        sizeLabel = TextView(this).apply {
            textSize = 13f
            setTextColor(muted)
            setPadding(0, dp(8), 0, 0)
        }
        root.addView(sizeLabel)
        sizeSeek = SeekBar(this).apply {
            max = PetProtocol.MAX_SIZE_DP - PetProtocol.MIN_SIZE_DP
            setPadding(0, dp(6), 0, 0)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    sizeLabel.text = "Kích thước: ${PetProtocol.MIN_SIZE_DP + progress} dp"
                }

                override fun onStartTrackingTouch(seekBar: SeekBar?) {}

                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                    val size = PetProtocol.MIN_SIZE_DP + (seekBar?.progress ?: 0)
                    PetStore.apply(PetStore.prefs(this@MainActivity), Bundle().apply {
                        putInt(PetProtocol.KEY_SIZE_DP, size)
                    })
                }
            })
        }
        root.addView(sizeSeek)

        // Mascot picker
        root.addView(TextView(this).apply {
            text = "Linh vật (${catalog.size})"
            textSize = 15f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(textColor)
            setPadding(0, dp(16), 0, dp(6))
        })
        grid = GridLayout(this).apply { columnCount = 3 }
        root.addView(grid)
        for (m in catalog) {
            val b = Button(this).apply {
                text = "${m.sparkle} ${m.name}".trim()
                textSize = 11f
                isAllCaps = false
                minHeight = 0
                minWidth = 0
                minimumHeight = 0
                minimumWidth = 0
                stateListAnimator = null
                setPadding(dp(6), dp(8), dp(6), dp(8))
                setOnClickListener { selectMascot(m) }
            }
            val lp = GridLayout.LayoutParams(
                GridLayout.spec(GridLayout.UNDEFINED, 1f),
                GridLayout.spec(GridLayout.UNDEFINED, 1f)
            ).apply {
                width = 0
                setMargins(dp(3), dp(3), dp(3), dp(3))
            }
            grid.addView(b, lp)
            mascotButtons[m.id] = b
        }

        // Diagnostics forwarded from Zalo's process (via PetConfigProvider "log")
        root.addView(TextView(this).apply {
            text = "🪵 Nhật ký từ Zalo"
            textSize = 15f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(textColor)
            setPadding(0, dp(18), 0, dp(4))
        })
        logView = TextView(this).apply {
            textSize = 11f
            setTextColor(muted)
            setTypeface(Typeface.MONOSPACE)
            setTextIsSelectable(true)
            background = rounded(panel, 12, Color.parseColor("#1E293B"))
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        root.addView(logView, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        val clearLogBtn = smallButton("Xóa nhật ký").apply { textSize = 12f }
        root.addView(clearLogBtn, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, dp(36)
        ).apply {
            setMargins(dp(2), dp(6), dp(2), 0)
        })
        clearLogBtn.setOnClickListener {
            PetDiagLog.clear()
            refreshUi()
        }

        // Footer: usage notes
        root.addView(TextView(this).apply {
            text = buildString {
                append("Cách dùng\n")
                append("• Root: cài LSPosed/Vector, bật module ZaloPet, chọn phạm vi Zalo (com.zing.zalo).\n")
                append("• Không root: dùng LSPatch/NPatch (manager mode, signature bypass Lv3) hoặc Morphe rồi chọn Zalo.\n")
                append("• Trong Zalo: pet tự diễn các động tác (gõ, nghĩ, xong, vuốt, gag) và phản ứng khi bạn gõ/gửi tin.\n")
                append("• Chạm pet = vuốt ve (rồi pet tự đi sang chỗ khác); nhấn đôi = mở app ZaloPet; nhấn giữ = menu tương tác (hoặc mở app nếu bật tùy chọn); kéo = dời chỗ.\n")
                append("• Pet tự phản ứng khi bạn gõ chữ trong Zalo (typing) và khi gửi tin (done).\n")
                append("• Linh vật & chuyển động: KuroLab (chỉ dùng cá nhân, không phân phối lại sticker).")
            }
            textSize = 12f
            setTextColor(muted)
            setLineSpacing(dp(2).toFloat(), 1f)
            setPadding(0, dp(20), 0, 0)
        })
    }

    override fun onResume() {
        super.onResume()
        refreshUi()
    }

    // ------------------------------------------------------------------------- UI state

    private fun refreshUi() {
        val snap = PetStore.snapshot(this)
        val affection = snap.getInt(PetProtocol.KEY_AFFECTION, 0)
        val level = snap.getInt(PetProtocol.KEY_LEVEL, 1)
        val hunger = snap.getInt(PetProtocol.KEY_HUNGER, 50)
        val mascotId = snap.getString(PetProtocol.KEY_MASCOT) ?: PetProtocol.DEFAULT_MASCOT
        val mascot = MascotCatalog.find(catalog, mascotId)

        val active = isModuleActive()
        statusView.text = if (active) {
            "● Module đang hoạt động trong Zalo"
        } else {
            "○ Chưa nạp vào Zalo — bật module trong LSPosed/LSPatch, chọn Zalo"
        }
        statusView.setTextColor(if (active) green else amber)

        statsView.text = "Lv $level  •  ♥ $affection hảo cảm  •  No $hunger%  •  ${mascot.sparkle} ${mascot.name}"

        enabledSwitch.setOnCheckedChangeListener(null)
        enabledSwitch.isChecked = snap.getBoolean(PetProtocol.KEY_ENABLED, true)
        enabledSwitch.setOnCheckedChangeListener { _, checked ->
            PetStore.apply(PetStore.prefs(this), Bundle().apply {
                putBoolean(PetProtocol.KEY_ENABLED, checked)
            })
        }

        holdOpenSwitch.setOnCheckedChangeListener(null)
        holdOpenSwitch.isChecked = snap.getBoolean(PetProtocol.KEY_HOLD_TO_OPEN, false)
        holdOpenSwitch.setOnCheckedChangeListener { _, checked ->
            PetStore.apply(PetStore.prefs(this), Bundle().apply {
                putBoolean(PetProtocol.KEY_HOLD_TO_OPEN, checked)
            })
        }

        val size = snap.getInt(PetProtocol.KEY_SIZE_DP, PetProtocol.DEFAULT_SIZE_DP)
        sizeLabel.text = "Kích thước: $size dp"
        val progress = (size - PetProtocol.MIN_SIZE_DP).coerceIn(0, sizeSeek.max)
        if (sizeSeek.progress != progress) sizeSeek.progress = progress

        highlightSelection(mascot.id)

        if (loadedPreviewMascot != mascot.id) {
            loadedPreviewMascot = mascot.id
            loadPreview(mascot)
        }

        val diag = PetDiagLog.snapshot()
        logView.text = if (diag.isEmpty()) {
            "Chưa có nhật ký. Hãy mở Zalo sau khi module được bật (LSPosed/LSPatch), " +
                "rồi quay lại đây — module sẽ ghi log từ tiến trình Zalo."
        } else {
            diag.takeLast(30).joinToString("\n")
        }
    }

    private fun highlightSelection(selectedId: String) {
        for ((id, b) in mascotButtons) {
            val m = catalog.firstOrNull { it.id == id } ?: continue
            val selected = id == selectedId
            if (selected) {
                b.background = rounded(m.accentColor, 12, m.accentColor)
                b.setTextColor(Color.parseColor("#0B1220"))
                b.setTypeface(b.typeface, Typeface.BOLD)
            } else {
                b.background = rounded(rowBg, 12, Color.parseColor("#334155"))
                b.setTextColor(textColor)
                b.setTypeface(b.typeface, Typeface.NORMAL)
            }
        }
    }

    private fun selectMascot(m: Mascot) {
        PetStore.apply(PetStore.prefs(this), Bundle().apply {
            putString(PetProtocol.KEY_MASCOT, m.id)
        })
        refreshUi()
    }

    /** Saves the current choices (pet enabled) and restarts Zalo so they take effect. */
    private fun applyToZalo() {
        PetStore.apply(PetStore.prefs(this), Bundle().apply {
            putBoolean(PetProtocol.KEY_ENABLED, true)
        })
        refreshUi()
        restartZalo("Đã áp dụng — đang buộc dừng và mở lại Zalo…")
    }

    private fun restartZalo(message: String) {
        if (packageManager.getLaunchIntentForPackage(PetProtocol.TARGET_PACKAGE) == null) {
            toast("Không tìm thấy Zalo (com.zing.zalo) trên máy")
            return
        }
        toast(message)
        Thread {
            val stopped = forceStopZalo()
            try {
                Thread.sleep(700)
            } catch (_: InterruptedException) {
            }
            var opened = false
            runOnUiThread {
                val launch = packageManager.getLaunchIntentForPackage(PetProtocol.TARGET_PACKAGE)
                if (launch != null) {
                    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
                    try {
                        startActivity(launch)
                        opened = true
                    } catch (t: Throwable) {
                        opened = false
                    }
                }
                val msg = when {
                    opened && stopped -> "Đã buộc dừng và mở lại Zalo"
                    opened -> "Đã mở lại Zalo (chưa buộc dừng được — cần quyền root hoặc Zalo chưa chạy nền)"
                    else -> "Không mở được Zalo"
                }
                toast(msg)
            }
        }.apply { name = "ZaloPet-restart" }.start()
    }

    private fun forceStopZalo(): Boolean {
        if (runSu("am force-stop ${PetProtocol.TARGET_PACKAGE}")) return true
        return try {
            val am = getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return false
            am.killBackgroundProcesses(PetProtocol.TARGET_PACKAGE)
            true
        } catch (t: Throwable) {
            false
        }
    }

    /** Runs a command as root when su is available; returns true on exit code 0. */
    private fun runSu(command: String): Boolean {
        return try {
            val process = ProcessBuilder("su", "-c", command)
                .redirectErrorStream(true)
                .start()
            val finished = process.waitFor(6, TimeUnit.SECONDS)
            if (!finished) {
                process.destroy()
                false
            } else {
                process.exitValue() == 0
            }
        } catch (t: Throwable) {
            false
        }
    }

    private fun showPreviewStage(stage: String) {
        previewStage = stage
        preview.evaluateJavascript("window.PetStage && window.PetStage.set('$stage')", null)
    }

    private fun loadPreview(mascot: Mascot) {
        previewStage = "idle"
        val html = PetHtml.build(mascot.id) { stage -> readAssetText("stickers/${mascot.id}/$stage.svg") }
        preview.loadDataWithBaseURL("https://zalopet.local/", html, "text/html", "utf-8", null)
    }

    // ------------------------------------------------------------------------- helpers

    private fun readAssetText(name: String): String? = try {
        assets.open(name).bufferedReader(Charsets.UTF_8).use { it.readText() }
    } catch (t: Throwable) {
        null
    }

    private fun smallButton(label: String): Button = Button(this).apply {
        text = label
        textSize = 12f
        isAllCaps = false
        minHeight = 0
        minWidth = 0
        minimumHeight = 0
        minimumWidth = 0
        stateListAnimator = null
        setTextColor(textColor)
        background = rounded(rowBg, 12, Color.parseColor("#334155"))
        setPadding(dp(6), 0, dp(6), 0)
    }

    private fun rounded(fill: Int, radiusDp: Int, stroke: Int? = null): GradientDrawable =
        GradientDrawable().apply {
            cornerRadius = dp(radiusDp).toFloat()
            setColor(fill)
            if (stroke != null) setStroke(dp(1), stroke)
        }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

    private fun Context.toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    private fun toast(msg: String) = applicationContext.toast(msg)
}
