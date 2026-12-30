package com.ez.zalopet.xposed

import android.animation.Animator
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.app.Activity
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
import java.util.Locale
import java.util.Random
import java.util.concurrent.Executors
import java.util.zip.ZipFile
import kotlin.math.abs
import kotlin.math.hypot

/**
 * The floating pet view: a transparent WebView rendering the KuroLab SVG mascot
 * (its embedded CSS keyframe animations run as-is) plus a small level/affection badge.
 *
 * Inside Zalo the pet acts on its own: a timed loop cycles through all 48 stages
 * plus reactions to Zalo events, and after every expression change it wanders to
 * a new spot (slide + hop; the KuroLab stickers have no walk frames).
 *
 * Gestures:
 *  - single tap     -> pet interaction (stage "pet", +1 affection)
 *  - double tap     -> travel: the pet plays a random movement sticker (walk / run /
 *                      fly / teleport / ...) and slides to a new spot while it plays
 *  - long-press     -> open the ZaloPet app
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

    // Normalized position: 0 = right/bottom dock edge, 1 = left/top edge.
    // Saved through the provider so the pet reappears where it was left.
    private var fracX = initial.posX.coerceIn(0f, 1f)
    private var fracY = initial.posY.coerceIn(0f, 1f)
    private var positionApplied = false

    /** Long-press (500ms) opens the ZaloPet app. */
    private val holdRunnable = Runnable {
        if (!disposed && !dragging && !longFired) {
            longFired = true
            PetLog.i("hold: opening ZaloPet")
            openSettingsApp()
        }
    }

    // tap / double-tap state
    private var lastTapUpMs = 0L
    private var lastTapX = 0f
    private var lastTapY = 0f
    private var secondTapDown = false

    /** Single tap: pet the pet (stage "pet", +1 affection). */
    private val pendingTapRunnable = Runnable {
        if (disposed || dragging || longFired) return@Runnable
        PetLog.i("single-tap: pet")
        handlePet()
    }

    // wandering (relocate after an interaction)
    private var wanderSet: AnimatorSet? = null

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
            scheduleWander(duration + 300L)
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

        sharedFracX?.let { fracX = it.coerceIn(0f, 1f) }
        sharedFracY?.let { fracY = it.coerceIn(0f, 1f) }
        PetEventBus.register(this)
        applyState(initial)
        PetLog.i("gestures v4: 1tap=pet, 2tap=travel, hold=open app (pos saved x=${fmt(fracX)} y=${fmt(fracY)})")
        handler.postDelayed(autoRunnable, 3500L)
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

    private fun fmt(v: Float): String = String.format(Locale.US, "%.2f", v)

    // ---------------------------------------------------------------- state / rendering

    fun applyState(st: PetState) {
        if (disposed) return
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
        if (stage in PetProtocol.WIDE_STAGES) {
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
        // Keep the normalized spot instead of snapping to an edge when the
        // sticker aspect ratio changes (e.g. `action` is 2.4x wider).
        applyPositionFromFrac()
    }

    // ---------------------------------------------------------------- position

    private fun minTranslateX(): Float {
        val p = parent as? View ?: return 0f
        val lp = layoutParams as? FrameLayout.LayoutParams ?: return 0f
        if (p.width <= 0) return 0f
        return -(p.width - width - lp.rightMargin).coerceAtLeast(0).toFloat()
    }

    private fun minTranslateY(): Float {
        val p = parent as? View ?: return 0f
        val lp = layoutParams as? FrameLayout.LayoutParams ?: return 0f
        if (p.height <= 0) return 0f
        return -(p.height - height - lp.bottomMargin).coerceAtLeast(0).toFloat()
    }

    private fun applyPositionFromFrac() {
        if (disposed) return
        val p = parent as? View ?: return
        if (p.width <= 0 || p.height <= 0 || width <= 0 || height <= 0) return
        translationX = minTranslateX() * fracX
        translationY = minTranslateY() * fracY
        positionApplied = true
    }

    private fun positionToFrac() {
        val mx = minTranslateX()
        val my = minTranslateY()
        if (mx < -1f) fracX = (translationX / mx).coerceIn(0f, 1f)
        if (my < -1f) fracY = (translationY / my).coerceIn(0f, 1f)
    }

    private fun persistPosition() {
        sharedFracX = fracX
        sharedFracY = fracY
        val ctx = activity.applicationContext ?: return
        val extras = Bundle().apply {
            putFloat(PetProtocol.KEY_POS_X, fracX)
            putFloat(PetProtocol.KEY_POS_Y, fracY)
        }
        PetClient.mutateAsync(ctx, "set", extras = extras)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        if (!positionApplied) applyPositionFromFrac()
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
        post {
            if (!disposed) {
                showStage("typing", 1500L)
                scheduleWander(1800L)
            }
        }
    }

    override fun onDone() {
        post {
            if (!disposed) {
                showStage("done", 2300L)
                scheduleWander(2600L)
            }
        }
    }

    override fun onPet() {
        post {
            if (!disposed) {
                showStage("pet", 2600L)
                scheduleWander(2900L)
            }
        }
    }

    // ---------------------------------------------------------------- autonomous behaviour

    /**
     * Picks the next automatic stage (any of the 48) and how long it should play (ms).
     * Never repeats the current stage; wide/action gags get a longer slot.
     */
    private fun nextAutoAction(): Pair<String, Long> {
        val pool = PetProtocol.STAGES.filter { it != currentStage && it != lastAutoStage }
        val stage = pool[rng.nextInt(pool.size)]
        return stage to stageDuration(stage)
    }

    /** Play length per stage: known beats keep their timing, expressions get 3-5s. */
    private fun stageDuration(stage: String): Long = when (stage) {
        "typing" -> 1600L
        "thinking" -> 2600L
        "done" -> 2400L
        "pet" -> 2600L
        "action" -> 9000L
        "loading" -> 4000L
        "walk", "run", "patrol", "skate", "surf", "fly", "hover", "jetpack",
        "rocket", "teleport", "wormhole", "portal", "cloud-ride", "broom" -> 4500L
        else -> 3000L + rng.nextInt(2000)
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
        PetClient.mutateAsync(activity.applicationContext, "pet") { st ->
            post {
                if (!disposed) {
                    state = st
                    updateBadge()
                }
            }
        }
    }

    /**
     * Double-tap: the pet travels to a new spot while playing a random movement
     * sticker (teleport = near-instant warp, run/fly = quick dash, walk = stroll).
     */
    private fun handleTravel() {
        val stage = TRAVEL_STAGES[rng.nextInt(TRAVEL_STAGES.size)]
        val (delayMs, slideMs) = when (stage) {
            "teleport" -> 150L to 280L
            "run", "fly" -> 320L to 750L
            else -> 350L to 950L // walk
        }
        // Keep the travel pose up a moment after arriving, then back to idle.
        val duration = delayMs + slideMs + 900L
        PetLog.i("travel: $stage (delay=${delayMs}ms slide=${slideMs}ms)")
        showStage(stage, duration)
        scheduleWander(delayMs, slideMs, moveY = true)
    }

    // ---------------------------------------------------------------- wandering

    private var wanderSlideMs: Long? = null
    private var wanderMoveY = false
    private val wanderRunnable = Runnable { if (!disposed) wander(wanderSlideMs, wanderMoveY) }

    private fun scheduleWander(delayMs: Long, slideMs: Long? = null, moveY: Boolean = false) {
        handler.removeCallbacks(wanderRunnable)
        wanderSlideMs = slideMs
        wanderMoveY = moveY
        handler.postDelayed(wanderRunnable, delayMs)
    }

    /**
     * Slides the pet to a new random spot. The KuroLab stickers have no walking
     * frames, so this is the movement stand-in. [slideMs] overrides the slide
     * duration (short = warp, long = stroll); [moveY] also picks a new height
     * (used by double-tap travel so the pet visibly goes somewhere else).
     */
    private fun wander(slideMs: Long? = null, moveY: Boolean = false) {
        if (disposed) return
        val p = parent as? View ?: return
        if (p.width <= 0 || p.height <= 0 || width <= 0 || height <= 0) return
        val minX = minTranslateX()
        val minY = minTranslateY()
        val canX = minX <= -dp(24)
        val canY = minY <= -dp(24)
        if (!canX && !canY) return

        val curFracX = if (minX < -1f) (translationX / minX).coerceIn(0f, 1f) else 0f
        val curFracY = if (minY < -1f) (translationY / minY).coerceIn(0f, 1f) else 0f

        // New horizontal spot: at least 28% of the range away from the current one.
        var targetFracX = curFracX
        if (canX) {
            var tries = 0
            do {
                targetFracX = rng.nextFloat()
                tries++
            } while (abs(targetFracX - curFracX) < 0.28f && tries < 16)
            if (abs(targetFracX - curFracX) < 0.28f) {
                targetFracX = when {
                    curFracX > 0.66f -> rng.nextFloat() * 0.3f
                    curFracX < 0.33f -> 0.7f + rng.nextFloat() * 0.3f
                    else -> if (rng.nextBoolean()) rng.nextFloat() * 0.2f else 0.8f + rng.nextFloat() * 0.2f
                }
            }
        }
        // New vertical spot on travel: at least 20% of the range away.
        var targetFracY = curFracY
        if (moveY && canY) {
            var tries = 0
            do {
                targetFracY = rng.nextFloat()
                tries++
            } while (abs(targetFracY - curFracY) < 0.2f && tries < 16)
            if (abs(targetFracY - curFracY) < 0.2f) {
                targetFracY = if (curFracY > 0.5f) 0.1f + rng.nextFloat() * 0.2f else 0.7f + rng.nextFloat() * 0.2f
            }
        }

        val fromX = translationX
        val fromY = translationY
        val targetX = minX * targetFracX
        val targetY = if (moveY && canY) minY * targetFracY else fromY
        val dist = abs(targetX - fromX) + abs(targetY - fromY)
        if (dist < dp(16)) return

        val slide = ObjectAnimator.ofFloat(this, "translationX", fromX, targetX).apply {
            duration = slideMs ?: ((350L + (dist * 2f).toLong()).coerceAtMost(1100L))
        }
        val vertical: Animator? = when {
            moveY && canY -> ObjectAnimator.ofFloat(this, "translationY", fromY, targetY).apply {
                duration = slide.duration
            }
            canY -> ObjectAnimator.ofFloat(this, "translationY", fromY, fromY - dp(12), fromY).apply {
                duration = 320L
            }
            else -> null
        }
        wanderSet?.cancel()
        val set = AnimatorSet().apply {
            if (vertical != null) playTogether(slide, vertical) else play(slide)
            interpolator = DecelerateInterpolator()
        }
        wanderSet = set
        set.start()
        fracX = targetFracX
        fracY = if (moveY && canY) targetFracY else curFracY
        persistPosition()
        PetLog.i(
            "wander: x=${fromX.toInt()}->${targetX.toInt()} y=${fromY.toInt()}->${targetY.toInt()} " +
                "(frac x=${fmt(fracX)} y=${fmt(fracY)})"
        )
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
                // A second press within the double-tap window (and near the first
                // tap, since the pet is small) cancels the pending single-tap
                // action so the pair is recognized as a double-tap.
                val now = SystemClock.uptimeMillis()
                val withinTime = lastTapUpMs > 0L && now - lastTapUpMs <= DOUBLE_TAP_MS
                val withinSpace = hypot(
                    (ev.rawX - lastTapX).toDouble(),
                    (ev.rawY - lastTapY).toDouble()
                ) <= dp(56).toDouble()
                secondTapDown = withinTime && withinSpace
                handler.removeCallbacks(pendingTapRunnable)
                handler.postDelayed(holdRunnable, HOLD_MS)
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = ev.rawX - downRawX
                val dy = ev.rawY - downRawY
                if (!dragging && hypot(dx.toDouble(), dy.toDouble()) > touchSlop) {
                    dragging = true
                    lastTapUpMs = 0L
                    handler.removeCallbacks(holdRunnable)
                }
                if (dragging) {
                    val p = parent as? View
                    if (p != null && p.width > 0 && p.height > 0) {
                        val minX = minTranslateX()
                        val minY = minTranslateY()
                        translationX = (startTx + dx).coerceIn(minX, 0f)
                        translationY = (startTy + dy).coerceIn(minY, 0f)
                    }
                }
            }
            MotionEvent.ACTION_UP -> {
                handler.removeCallbacks(holdRunnable)
                if (dragging) {
                    dragging = false
                    positionToFrac()
                    snapToEdge()
                } else if (!longFired) {
                    performClick()
                    if (secondTapDown) {
                        lastTapUpMs = 0L
                        handler.removeCallbacks(pendingTapRunnable)
                        PetLog.i("double-tap: travel")
                        handleTravel()
                    } else {
                        lastTapUpMs = SystemClock.uptimeMillis()
                        lastTapX = ev.rawX
                        lastTapY = ev.rawY
                        handler.postDelayed(pendingTapRunnable, DOUBLE_TAP_MS + 30L)
                        PetLog.i("tap: waiting for 2nd tap")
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
        if (p.width <= 0) return
        val minX = minTranslateX()
        val minY = minTranslateY()
        val dockLeft = fracX > 0.5f
        fracX = if (dockLeft) 1f else 0f
        if (minY < -1f) fracY = (translationY / minY).coerceIn(0f, 1f)
        persistPosition()
        animate()
            .translationX(if (dockLeft) minX else 0f)
            .setDuration(180L)
            .setInterpolator(DecelerateInterpolator())
            .start()
        PetLog.i("pet moved: x=${translationX.toInt()} y=${translationY.toInt()} (frac x=${fmt(fracX)} y=${fmt(fracY)})")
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
        private const val DOUBLE_TAP_MS = 450L

        /** Stickers used for the double-tap travel. */
        private val TRAVEL_STAGES = listOf("teleport", "run", "fly", "walk")

        /** Last known position inside the Zalo process, shared across re-attach. */
        @Volatile
        private var sharedFracX: Float? = null

        @Volatile
        private var sharedFracY: Float? = null
    }
}
