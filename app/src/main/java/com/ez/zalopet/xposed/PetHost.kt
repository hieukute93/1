package com.ez.zalopet.xposed

import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.animation.DecelerateInterpolator
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import com.ez.zalopet.shared.Mascot
import com.ez.zalopet.shared.MascotCatalog
import com.ez.zalopet.shared.PetHtml
import com.ez.zalopet.shared.PetProtocol
import java.io.File
import java.util.Random
import java.util.concurrent.Executors
import java.util.zip.ZipFile
import kotlin.math.hypot

/**
 * The floating pet view: a transparent WebView rendering the KuroLab SVG mascot
 * (its embedded CSS keyframe animations run as-is) plus a small level/affection badge.
 *
 * Inside Zalo the pet acts on its own: a timed loop cycles through the stages
 * (typing / thinking / done / pet / action) plus reactions to Zalo events, and
 * after every user interaction it wanders to a new spot (slide + hop; the KuroLab
 * stickers have no walk frames).
 *
 * Gestures:
 *  - tap            -> pet interaction (stage "pet", +1 affection), then wander off
 *  - double-tap     -> open the ZaloPet app
 *  - long-press     -> interaction menu (feed / pet / perform / mascot / settings /
 *                      hide); when KEY_HOLD_TO_OPEN is on, long-press opens the
 *                      ZaloPet app instead
 *  - drag & drop    -> move; release docks to the nearest side
 */
class PetHost(private val activity: Activity, initial: PetState) : FrameLayout(activity), PetListener {
    private val handler = Handler(Looper.getMainLooper())
    private val web = WebView(activity)
    private val badge = TextView(activity)
    private val io = Executors.newSingleThreadExecutor { r ->
        Thread(r, "ZaloPet-host").apply { isDaemon = true }
    }

    private var state: PetState = initial
    private var mascot: Mascot? = null
    private var catalog: List<Mascot> = emptyList()
    private var loadedMascot: String? = null
    private var pageReady = false
    private var pendingStage: String? = null
    private var currentStage = "idle"
    private var disposed = false

    // gesture state
    private val touchSlop = ViewConfiguration.get(activity).scaledTouchSlop
    private var downRawX = 0f
    private var downRawY = 0f
    private var startTx = 0f
    private var startTy = 0f
    private var dragging = false
    private var longFired = false
    private var dockedLeft = false

    /** When true a long-press opens the ZaloPet app; otherwise it opens the interaction menu. */
    private var holdToOpen = false

    private val holdRunnable = Runnable {
        if (!disposed && !dragging && !longFired) {
            longFired = true
            if (holdToOpen) {
                PetLog.i("hold-to-open: opening ZaloPet")
                openSettingsApp()
            } else {
                PetLog.i("hold: opening interaction menu")
                openMenu()
            }
        }
    }

    // tap / double-tap state
    private var lastTapUpMs = 0L
    private var secondTapDown = false
    private val pendingTapRunnable = Runnable {
        if (!disposed && !dragging && !longFired) handlePet()
    }

    // wandering (relocate after an interaction)
    private var wanderSet: AnimatorSet? = null
    private val wanderRunnable = Runnable { if (!disposed) wander() }

    // autonomous behaviour
    private val rng = Random()
    private var lastAutoStage: String? = null

    private val autoRunnable = object : Runnable {
        override fun run() {
            if (disposed) return
            if (!pageReady || currentStage != "idle") {
                handler.postDelayed(this, 1500L)
                return
            }
            val (stage, duration) = nextAutoAction()
            lastAutoStage = stage
            showStage(stage, duration)
            PetLog.i("auto stage: $stage (${duration}ms)")
            handler.postDelayed(this, duration + 4000L + rng.nextInt(6000))
        }
    }

    init {
        clipChildren = false
        isClickable = true
        setBackgroundColor(Color.TRANSPARENT)

        web.setBackgroundColor(Color.TRANSPARENT)
        web.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        web.settings.apply {
            javaScriptEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            domStorageEnabled = false
            databaseEnabled = false
            loadsImagesAutomatically = true
            builtInZoomControls = false
            displayZoomControls = false
            setSupportZoom(false)
            mediaPlaybackRequiresUserGesture = false
        }
        web.isVerticalScrollBarEnabled = false
        web.isHorizontalScrollBarEnabled = false
        web.overScrollMode = View.OVER_SCROLL_NEVER
        web.isFocusable = false
        web.isFocusableInTouchMode = false
        web.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO)
        web.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                if (disposed) return
                pageReady = true
                pendingStage?.let { stage ->
                    pendingStage = null
                    pushStage(stage)
                }
            }
        }
        addView(web, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        badge.setTextColor(Color.WHITE)
        badge.textSize = 10f
        badge.gravity = Gravity.CENTER
        badge.setPadding(dp(7), dp(2), dp(7), dp(2))
        badge.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO)
        badge.isClickable = false
        val blp = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
        blp.bottomMargin = dp(1)
        addView(badge, blp)

        // Keep the pet above the navigation bar / cutout regardless of Zalo's own insets handling.
        setOnApplyWindowInsetsListener { v, insets ->
            try {
                val bottom: Int
                val right: Int
                if (Build.VERSION.SDK_INT >= 30) {
                    val i = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                    bottom = i.bottom
                    right = i.right
                } else {
                    @Suppress("DEPRECATION")
                    bottom = insets.systemWindowInsetBottom
                    @Suppress("DEPRECATION")
                    right = insets.systemWindowInsetRight
                }
                val lp = v.layoutParams as? FrameLayout.LayoutParams
                if (lp != null) {
                    val m = dp(8)
                    val nb = m + bottom
                    val nr = m + right
                    if (lp.bottomMargin != nb || lp.rightMargin != nr) {
                        lp.bottomMargin = nb
                        lp.rightMargin = nr
                        v.layoutParams = lp
                    }
                }
            } catch (t: Throwable) {
                PetLog.w("insets", t)
            }
            insets
        }

        PetEventBus.register(this)
        applyState(initial)
        handler.postDelayed(autoRunnable, 3500L)
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

    // ---------------------------------------------------------------- state / rendering

    fun applyState(st: PetState) {
        if (disposed) return
        holdToOpen = st.holdToOpen
        val sizeChanged = st.sizeDp != state.sizeDp
        state = st
        if (sizeChanged) updateSize(currentStage)
        updateBadge()
        if (st.mascot != loadedMascot) loadMascot(st.mascot)
    }

    private fun updateBadge() {
        val accent = mascot?.accentColor ?: 0xFF22C55E.toInt()
        badge.text = "Lv${state.level} ♥${state.affection}"
        badge.background = GradientDrawable().apply {
            cornerRadius = dp(9).toFloat()
            setColor(0xB3000000.toInt())
            setStroke(dp(1), (accent and 0x00FFFFFF) or 0x99000000.toInt())
        }
    }

    private fun loadMascot(id: String) {
        loadedMascot = id
        io.execute {
            val apkPath = resolveModuleApk(activity, state.moduleApk)
            val list = MascotCatalog.load(readModuleText(apkPath, "assets/mascots.json"))
            val m = MascotCatalog.find(list, id)
            var found = 0
            val html = PetHtml.build(m.id) { stage ->
                val text = readModuleText(apkPath, "assets/stickers/${m.id}/$stage.svg")
                if (text != null) found++
                text
            }
            PetLog.i("mascot ${m.id} loaded: $found/${PetProtocol.STAGES.size} stages, apk=${apkPath ?: "null"}")
            handler.post {
                if (disposed) return@post
                if (found == 0) toast("ZaloPet: thiếu sticker (${m.id}) — kiểm tra lại bản cài")
                catalog = list
                mascot = m
                pageReady = false
                pendingStage = currentStage
                try {
                    web.loadDataWithBaseURL(BASE_URL, html, "text/html", "utf-8", null)
                } catch (t: Throwable) {
                    PetLog.w("web load failed", t)
                }
                updateBadge()
                updateSize(currentStage)
            }
        }
    }

    private fun resolveModuleApk(ctx: Context, fromState: String? = null): String? {
        if (!fromState.isNullOrEmpty()) {
            try {
                if (File(fromState).exists()) return fromState
            } catch (_: Throwable) {
            }
        }
        try {
            val c = ctx.createPackageContext(PetProtocol.MODULE_PACKAGE, Context.CONTEXT_IGNORE_SECURITY)
            c.applicationInfo?.sourceDir?.let { return it }
        } catch (t: Throwable) {
            PetLog.w("createPackageContext failed: ${t.message}")
        }
        try {
            ctx.packageManager.getPackageInfo(PetProtocol.MODULE_PACKAGE, 0).applicationInfo?.sourceDir?.let { return it }
        } catch (t: Throwable) {
            PetLog.w("getPackageInfo failed: ${t.message}")
        }
        return try {
            val loc = PetHost::class.java.protectionDomain?.codeSource?.location ?: return null
            val f = File(loc.toURI())
            if (f.exists()) f.absolutePath else null
        } catch (t: Throwable) {
            null
        }
    }

    private fun readZipText(apkPath: String?, entry: String): String? {
        if (apkPath == null) return null
        return try {
            ZipFile(apkPath).use { zip ->
                val e = zip.getEntry(entry) ?: return null
                zip.getInputStream(e).use { it.readBytes().toString(Charsets.UTF_8) }
            }
        } catch (t: Throwable) {
            PetLog.w("read asset $entry failed: ${t.message}")
            null
        }
    }

    /**
     * Reads an asset from the module APK. Falls back to the module's class loader
     * resources, because Android 11+ package visibility may hide com.ez.zalopet from
     * Zalo's package manager, and the code-source path is not guaranteed either.
     */
    private fun readModuleText(apkPath: String?, entry: String): String? {
        readZipText(apkPath, entry)?.let { return it }
        try {
            val loader = PetHost::class.java.classLoader
            for (candidate in listOf(entry, "/$entry")) {
                val stream = loader?.getResourceAsStream(candidate) ?: continue
                stream.use { return it.readBytes().toString(Charsets.UTF_8) }
            }
        } catch (t: Throwable) {
            PetLog.w("read resource $entry failed: ${t.message}")
        }
        PetLog.w("module asset not found: $entry")
        return null
    }

    private fun updateSize(stage: String) {
        val base = dp(state.sizeDp)
        val w: Int
        val h: Int
        if (stage == "action") {
            w = (base * 2.4f).toInt()
            h = (base * 0.88f).toInt()
        } else {
            w = base
            h = base
        }
        val lp = layoutParams as? FrameLayout.LayoutParams ?: run {
            // Before first layout: store nothing, attach() supplies the initial size.
            return
        }
        if (lp.width == w && lp.height == h) return
        lp.width = w
        lp.height = h
        layoutParams = lp
        val parentW = (parent as? View)?.width ?: 0
        if (parentW > 0) {
            val minX = -(parentW - w - lp.rightMargin).coerceAtLeast(0).toFloat()
            translationX = if (dockedLeft) minX else 0f
        }
    }

    // ---------------------------------------------------------------- stage machine

    private fun showStage(stage: String, revertMs: Long, fallback: String = "idle") {
        if (disposed) return
        val target = if (PetProtocol.STAGES.contains(stage)) stage else "idle"
        currentStage = target
        updateSize(target)
        if (pageReady) pushStage(target) else pendingStage = target
        handler.removeCallbacks(resetRunnable)
        if (revertMs > 0L) {
            resetRunnable = Runnable {
                if (!disposed && currentStage == target) {
                    currentStage = fallback
                    updateSize(fallback)
                    if (pageReady) pushStage(fallback) else pendingStage = fallback
                }
            }
            handler.postDelayed(resetRunnable, revertMs)
        }
    }

    private var resetRunnable: Runnable = Runnable { }

    private fun pushStage(name: String) {
        try {
            web.evaluateJavascript("window.PetStage && window.PetStage.set('$name')", null)
        } catch (t: Throwable) {
            PetLog.w("evaluateJavascript failed", t)
        }
    }

    override fun onTyping() {
        post { if (!disposed) showStage("typing", 1500L) }
    }

    override fun onDone() {
        post { if (!disposed) showStage("done", 2300L) }
    }

    override fun onPet() {
        post { if (!disposed) showStage("pet", 2600L) }
    }

    // ---------------------------------------------------------------- autonomous behaviour

    /** Picks the next automatic stage and how long it should play (ms). */
    private fun nextAutoAction(): Pair<String, Long> {
        val pool = listOf(
            "typing" to 1600L,
            "thinking" to 2600L,
            "done" to 2400L,
            "pet" to 2600L,
            "action" to 9000L
        )
        var pick = pool[rng.nextInt(pool.size)]
        // Avoid repeating the same stage twice in a row.
        if (pick.first == lastAutoStage) pick = pool[(pool.indexOf(pick) + 1) % pool.size]
        return pick
    }

    private fun toast(msg: String) {
        try {
            Toast.makeText(activity.applicationContext, msg, Toast.LENGTH_SHORT).show()
        } catch (_: Throwable) {
        }
    }

    private fun openSettingsApp() {
        try {
            val intent = activity.packageManager.getLaunchIntentForPackage(PetProtocol.MODULE_PACKAGE)
            if (intent == null) {
                toast("Không tìm thấy app ZaloPet")
                return
            }
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            activity.startActivity(intent)
        } catch (t: Throwable) {
            PetLog.w("open settings failed", t)
            toast("Không mở được ZaloPet")
        }
    }

    // ---------------------------------------------------------------- interactions

    private fun handlePet() {
        showStage("pet", 2600L)
        scheduleWander(2700L)
        PetClient.mutateAsync(activity.applicationContext, "pet") { st ->
            post {
                if (!disposed) {
                    state = st
                    updateBadge()
                }
            }
        }
    }

    private fun handleFeed() {
        PetClient.mutateAsync(activity.applicationContext, "feed") { st ->
            post {
                if (disposed) return@post
                state = st
                updateBadge()
                if (st.fed) {
                    showStage("done", 2400L)
                    scheduleWander(2600L)
                    toast("Pet đã ăn no! ♥ +${PetProtocol.FEED_AFFECTION}")
                } else {
                    val mins = ((st.nextFeedInMs + 59_999L) / 60_000L).coerceAtLeast(1L)
                    showStage("thinking", 2600L)
                    scheduleWander(2800L)
                    toast("Pet chưa đói — thử lại sau $mins phút")
                }
            }
        }
    }

    private fun handlePerform() {
        showStage("action", 9000L)
        scheduleWander(9400L)
    }

    private fun handleNextMascot() {
        val next = MascotCatalog.next(catalog, state.mascot)
        val extras = Bundle().apply { putString(PetProtocol.KEY_MASCOT, next.id) }
        PetClient.mutateAsync(activity.applicationContext, "set", null, extras) { st ->
            post {
                if (disposed) return@post
                state = st
                loadMascot(next.id)
                toast("Đã đổi linh vật: ${next.sparkle} ${next.name}")
            }
        }
    }

    private fun handleHide() {
        val extras = Bundle().apply { putBoolean(PetProtocol.KEY_ENABLED, false) }
        PetClient.mutateAsync(activity.applicationContext, "set", null, extras) { st ->
            post {
                if (disposed) return@post
                state = st
                toast("Đã ẩn pet. Bật lại trong ZaloPet rồi khởi động lại Zalo.")
                PetController.hideForSession(activity)
            }
        }
    }

    private fun openMenu() {
        if (disposed || activity.isFinishing) return
        val title = "ZaloPet • ${mascot?.name ?: state.mascot}"
        val items = arrayOf(
            "🍱 Cho ăn",
            "💖 Vuốt ve",
            "🎬 Biểu diễn",
            "🔄 Đổi linh vật",
            "⚙️ Mở cài đặt ZaloPet",
            "🙈 Ẩn pet (phiên này)"
        )
        try {
            AlertDialog.Builder(activity)
                .setTitle(title)
                .setItems(items) { _, which ->
                    when (which) {
                        0 -> handleFeed()
                        1 -> handlePet()
                        2 -> handlePerform()
                        3 -> handleNextMascot()
                        4 -> openSettingsApp()
                        5 -> handleHide()
                    }
                }
                .setNegativeButton("Đóng", null)
                .show()
        } catch (t: Throwable) {
            PetLog.w("menu failed", t)
        }
    }

    // ---------------------------------------------------------------- wandering

    private fun scheduleWander(delayMs: Long) {
        handler.removeCallbacks(wanderRunnable)
        handler.postDelayed(wanderRunnable, delayMs)
    }

    /**
     * Slides the pet to a new random spot with a small hop. The KuroLab stickers
     * have no walking frames, so this is a stand-in for "pet walks away".
     */
    private fun wander() {
        if (disposed) return
        val p = parent as? View ?: return
        val lp = layoutParams as? FrameLayout.LayoutParams ?: return
        val minX = -(p.width - width - lp.rightMargin).coerceAtLeast(0).toFloat()
        if (minX < dp(24)) return
        var target = minX * rng.nextFloat()
        if (kotlin.math.abs(target - translationX) < dp(24)) {
            target = if (translationX > minX / 2f) minX * 0.15f else minX * 0.85f
        }
        val dist = kotlin.math.abs(target - translationX)
        if (dist < dp(16)) return
        val fromX = translationX
        val slide = ObjectAnimator.ofFloat(this, "translationX", fromX, target).apply {
            duration = (350L + (dist * 2f).toLong()).coerceAtMost(1100L)
        }
        val hopY = translationY
        val hop = ObjectAnimator.ofFloat(this, "translationY", hopY, hopY - dp(12), hopY).apply {
            duration = 320L
        }
        wanderSet?.cancel()
        wanderSet = AnimatorSet().apply {
            playTogether(slide, hop)
            interpolator = DecelerateInterpolator()
            start()
        }
        dockedLeft = target < minX / 2f
        PetLog.i("wander: x=${fromX.toInt()} -> ${target.toInt()}")
    }

    // ---------------------------------------------------------------- touch handling

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (disposed) return false
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                animate().cancel()
                wanderSet?.cancel()
                downRawX = ev.rawX
                downRawY = ev.rawY
                startTx = translationX
                startTy = translationY
                dragging = false
                longFired = false
                // A second touch within the double-tap window cancels the pending
                // single-tap action so the pair can be recognized as a double-tap.
                val now = SystemClock.uptimeMillis()
                secondTapDown = lastTapUpMs > 0L && now - lastTapUpMs < DOUBLE_TAP_MS
                handler.removeCallbacks(pendingTapRunnable)
                handler.postDelayed(holdRunnable, HOLD_MS)
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = ev.rawX - downRawX
                val dy = ev.rawY - downRawY
                if (!dragging && hypot(dx.toDouble(), dy.toDouble()) > touchSlop) {
                    dragging = true
                    handler.removeCallbacks(holdRunnable)
                }
                if (dragging) {
                    val p = parent as? View
                    val lp = layoutParams as? FrameLayout.LayoutParams
                    if (p != null && lp != null) {
                        val minX = -(p.width - width - lp.rightMargin).coerceAtLeast(0).toFloat()
                        val minY = -(p.height - height - lp.bottomMargin).coerceAtLeast(0).toFloat()
                        translationX = (startTx + dx).coerceIn(minX, 0f)
                        translationY = (startTy + dy).coerceIn(minY, 0f)
                    }
                }
            }
            MotionEvent.ACTION_UP -> {
                handler.removeCallbacks(holdRunnable)
                if (dragging) {
                    dragging = false
                    snapToEdge()
                    PetLog.i("pet moved: x=${translationX.toInt()} y=${translationY.toInt()}")
                } else if (!longFired) {
                    performClick()
                    if (secondTapDown) {
                        lastTapUpMs = 0L
                        PetLog.i("double-tap: opening ZaloPet")
                        openSettingsApp()
                    } else {
                        lastTapUpMs = SystemClock.uptimeMillis()
                        handler.postDelayed(pendingTapRunnable, DOUBLE_TAP_MS)
                    }
                }
                secondTapDown = false
            }
            MotionEvent.ACTION_CANCEL -> {
                handler.removeCallbacks(holdRunnable)
                handler.removeCallbacks(pendingTapRunnable)
                dragging = false
                secondTapDown = false
            }
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    private fun snapToEdge() {
        val p = parent as? View ?: return
        val lp = layoutParams as? FrameLayout.LayoutParams ?: return
        val minX = -(p.width - width - lp.rightMargin).coerceAtLeast(0).toFloat()
        dockedLeft = translationX < minX / 2f
        animate()
            .translationX(if (dockedLeft) minX else 0f)
            .setDuration(180L)
            .setInterpolator(DecelerateInterpolator())
            .start()
    }

    // ---------------------------------------------------------------- lifecycle

    fun dispose() {
        if (disposed) return
        disposed = true
        handler.removeCallbacksAndMessages(null)
        wanderSet?.cancel()
        PetEventBus.unregister(this)
        io.shutdownNow()
        try {
            removeAllViews()
            web.stopLoading()
            web.destroy()
        } catch (t: Throwable) {
            PetLog.w("web destroy", t)
        }
        try {
            (parent as? ViewGroup)?.removeView(this)
        } catch (_: Throwable) {
        }
    }

    companion object {
        private const val BASE_URL = "https://zalopet.local/"
        private const val HOLD_MS = 500L
        private const val DOUBLE_TAP_MS = 300L
    }
}
