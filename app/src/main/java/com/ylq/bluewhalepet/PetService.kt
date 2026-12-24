package com.ylq.bluewhalepet

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * v5: elastic animation + hide-and-seek at the screen edge.
 *
 * 老大 said v4 still felt stiff, so: faster frame loop (~50 ms), pose
 * crossfades instead of hard cuts, a spring (overshoot squash & stretch)
 * on every pose change, bigger multi-frequency idle motion with phase-lagged
 * sway (body vs. tail/hair illusion), single/double/half blinks, bouncier
 * walk/dance, micro-actions every 5-12 s, and a new peek behaviour: she runs
 * to a screen edge, slides half off-screen and peeks out, then pops back.
 * Dragging her to an edge and letting go also makes her peek; tapping the
 * peeking half makes her jump out.
 */
class PetService : Service() {

    private enum class Mode {
        IDLE, MICRO, SEQUENCE, WALK, DANCE, CARRY_PICKUP, CARRY_WALK, DRAG, FALL, SLEEP, PEEK
    }

    private lateinit var windowManager: WindowManager
    private var overlayView: LinearLayout? = null
    private var petImage: ImageView? = null
    private var petImageBack: ImageView? = null
    private var carriedIcon: ImageView? = null
    private var bubble: TextView? = null
    private var emotion: TextView? = null
    private var nameLabel: TextView? = null
    private var params: WindowManager.LayoutParams? = null
    private val handler = Handler(Looper.getMainLooper())
    private var moveAnimator: ValueAnimator? = null
    private var voice: PetVoice? = null
    private var voiceEnabled = true

    private var mode = Mode.IDLE
    private var lastInteractionAt = System.currentTimeMillis()
    private var sleeping = false
    private var walking = false
    private var carrying = false
    private var carriedPackage: String? = null
    private var droppedView: ImageView? = null
    private var recentPokes = 0
    private var lastPokeAt = 0L
    private var petSizePx = 0

    // Animation engine state.
    private val bitmaps = HashMap<Int, Bitmap>()
    private var currentRes = 0
    private var flip = 1f
    private var frameIndex = 0
    private var lastFrameAt = 0L
    private var sequence: List<Pair<Int, Long>> = emptyList()
    private var sequenceIndex = 0
    private var sequenceFrameEndAt = 0L
    private var sequenceDone: (() -> Unit)? = null
    private var sequenceToken = 0
    private var nextBlinkAt = 0L
    private var blinkUntil = 0L
    private var nextMicroAt = 0L
    private var microUntil = 0L
    private var nextSleepSwapAt = 0L
    private var sleepPoseSit = false
    private var blinkWindows: List<LongRange> = emptyList()
    private var halfBlinkUntil = 0L
    private var impulse = 0f          // spring squash/stretch amount
    private var impulseVelocity = 0f
    private var lastTickAt = 0L
    private var peekSide = 0          // -1 left edge, +1 right edge, 0 none
    private var peekUntil = 0L
    private var peekHolding = false
    private var peekReturnX = 0
    private var peekToken = 0
    private var dragVelocityX = 0f
    private var dragVelocityY = 0f
    private var fallVelocity = 0f
    private var fallTargetY = 0
    private var startedAt = System.currentTimeMillis()

    private val tapLines = listOf(
        "嘿嘿，摸摸头，充电完成！" to R.raw.voice_tap,
        "好开心呀！" to R.raw.voice_happy,
        "主人，今天也要开心哦～" to R.raw.voice_hello,
        "我在看着你呢，陪你一起加油！" to R.raw.voice_wave
    )

    private val walkFrames = listOf(
        R.drawable.pet_walk1, R.drawable.pet_walk2,
        R.drawable.pet_walk3, R.drawable.pet_walk4
    )
    private val danceFrames = listOf(
        R.drawable.pet_dance1, R.drawable.pet_dance2,
        R.drawable.pet_dance3, R.drawable.pet_dance4
    )

    private val frameLoop = object : Runnable {
        override fun run() {
            if (overlayView == null) return
            tick()
            handler.postDelayed(this, if (sleeping) 500L else 50L)
        }
    }

    private val idleCheck = object : Runnable {
        override fun run() {
            if (overlayView == null) return
            if (!sleeping && !carrying &&
                System.currentTimeMillis() - lastInteractionAt > 90_000
            ) {
                fallAsleep()
            }
            handler.postDelayed(this, 10_000)
        }
    }

    private val carryRunnable = object : Runnable {
        override fun run() {
            if (overlayView == null) return
            if (!sleeping && !carrying && !walking && mode == Mode.IDLE) {
                carryAwayApp()
            }
            handler.postDelayed(this, Random.nextLong(60_000, 120_000))
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        createNotificationChannel()
        isRunning = true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_REFRESH_SETTINGS -> {
                // Live-apply name/voice settings; never create the overlay here.
                if (overlayView != null) applySettings()
            }
            ACTION_DANCE -> {
                ensureOverlay()
                lastInteractionAt = System.currentTimeMillis()
                wakeUp()
                dance()
            }
            ACTION_SLEEP -> {
                ensureOverlay()
                fallAsleep()
            }
            ACTION_GREET -> {
                ensureOverlay()
                lastInteractionAt = System.currentTimeMillis()
                wakeUp()
                playSequence(
                    listOf(
                        R.drawable.pet_wave to 420L,
                        R.drawable.pet_bow to 700L,
                        R.drawable.pet_wave to 420L,
                        R.drawable.pet_heart to 800L
                    )
                )
                showEmotion("★", Color.rgb(240, 180, 60), 1_800)
                showBubble("主人，我在这里哦～", 3_000, R.raw.voice_wave)
            }
            ACTION_CARRY -> {
                ensureOverlay()
                lastInteractionAt = System.currentTimeMillis()
                wakeUp()
                handler.postDelayed({ carryAwayApp() }, 350)
            }
            else -> ensureOverlay()
        }
        return START_STICKY
    }

    private fun ensureOverlay() {
        startAsForeground()
        if (overlayView == null) showOverlay()
    }

    override fun onDestroy() {
        isRunning = false
        handler.removeCallbacksAndMessages(null)
        moveAnimator?.cancel()
        voice?.shutdown()
        voice = null
        overlayView?.let { runCatching { windowManager.removeView(it) } }
        overlayView = null
        removeDroppedIcon()
        bitmaps.values.forEach { runCatching { it.recycle() } }
        bitmaps.clear()
        super.onDestroy()
    }

    // ------------------------------------------------------------------ setup

    private fun showOverlay() {
        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        val sizeDp = prefs.getInt(KEY_PET_SIZE_DP, DEFAULT_SIZE_DP)
        petSizePx = dp(sizeDp)
        voiceEnabled = prefs.getBoolean(KEY_VOICE_ENABLED, true)
        if (voice == null) voice = PetVoice(this)
        preloadBitmaps()

        bubble = TextView(this).apply {
            text = "我来啦！"
            textSize = 15f
            setTextColor(Color.rgb(35, 63, 105))
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(16).toFloat()
                setColor(Color.argb(242, 255, 255, 255))
                setStroke(dp(1), Color.rgb(140, 185, 230))
            }
            alpha = 0f
            maxWidth = dp(210)
        }

        emotion = TextView(this).apply {
            text = ""
            textSize = 26f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(240, 160, 40))
            gravity = Gravity.CENTER
            alpha = 0f
            setShadowLayer(4f, 0f, 2f, Color.argb(120, 255, 255, 255))
        }

        petImageBack = ImageView(this).apply {
            contentDescription = null
            alpha = 0f
        }
        petImage = ImageView(this).apply {
            contentDescription = "小肥鱼桌宠"
        }

        carriedIcon = ImageView(this).apply {
            visibility = View.GONE
            contentDescription = "被抱走的软件"
            setOnClickListener { launchApp(carriedPackage) }
        }

        nameLabel = TextView(this).apply {
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(4), dp(12), dp(4))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(12).toFloat()
                setColor(Color.argb(220, 74, 128, 190))
            }
        }

        val frame = FrameLayout(this).apply {
            addView(
                petImageBack,
                FrameLayout.LayoutParams(petSizePx, (petSizePx * 600f / 560f).toInt(), Gravity.CENTER)
            )
            addView(
                petImage,
                FrameLayout.LayoutParams(petSizePx, (petSizePx * 600f / 560f).toInt(), Gravity.CENTER)
            )
            addView(
                carriedIcon,
                FrameLayout.LayoutParams(
                    (petSizePx * 0.54f).toInt(),
                    (petSizePx * 0.54f).toInt(),
                    Gravity.TOP or Gravity.CENTER_HORIZONTAL
                ).apply { topMargin = dp(1) }
            )
            addView(
                emotion,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.TOP or Gravity.END
                )
            )
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            addView(
                bubble,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            )
            addView(
                frame,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            )
            addView(
                nameLabel,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(2) }
            )
        }

        val layoutParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(24)
            y = dp(220)
        }

        overlayView = root
        params = layoutParams
        attachTouch(root, layoutParams)
        windowManager.addView(root, layoutParams)
        applySettings()

        startedAt = System.currentTimeMillis()
        lastInteractionAt = startedAt
        nextBlinkAt = startedAt + 2_500
        nextMicroAt = startedAt + Random.nextLong(6_000, 12_000)
        setSprite(R.drawable.pet_wave)
        mode = Mode.SEQUENCE
        playSequence(
            listOf(
                R.drawable.pet_wave to 450L,
                R.drawable.pet_jump to 300L,
                R.drawable.pet_land to 300L,
                R.drawable.pet_heart to 800L
            )
        )
        showEmotion("★", Color.rgb(240, 180, 60), 2_000)
        showBubble("主人好呀！小肥鱼来陪你啦～", 3_400, R.raw.voice_hello)
        handler.post(frameLoop)
        handler.postDelayed(idleCheck, 10_000)
        handler.postDelayed(carryRunnable, Random.nextLong(60_000, 120_000))
    }

    /** Re-reads name + voice preferences and applies them to the live overlay. */
    private fun applySettings() {
        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        voiceEnabled = prefs.getBoolean(KEY_VOICE_ENABLED, true)
        val name = prefs.getString(KEY_PET_NAME, DEFAULT_PET_NAME)?.trim().orEmpty()
        val showName = prefs.getBoolean(KEY_NAME_LABEL_ENABLED, true) && name.isNotEmpty()
        nameLabel?.text = name
        nameLabel?.visibility = if (showName) View.VISIBLE else View.GONE
    }

    private fun preloadBitmaps() {
        val ids = intArrayOf(
            R.drawable.pet_idle, R.drawable.pet_blink, R.drawable.pet_happy,
            R.drawable.pet_surprised, R.drawable.pet_angry, R.drawable.pet_sleepy,
            R.drawable.pet_wave, R.drawable.pet_walk, R.drawable.pet_carry,
            R.drawable.pet_walk1, R.drawable.pet_walk2,
            R.drawable.pet_walk3, R.drawable.pet_walk4,
            R.drawable.pet_dance1, R.drawable.pet_dance2,
            R.drawable.pet_dance3, R.drawable.pet_dance4,
            R.drawable.pet_stretch, R.drawable.pet_sit, R.drawable.pet_shy,
            R.drawable.pet_heart, R.drawable.pet_think, R.drawable.pet_bow,
            R.drawable.pet_jump, R.drawable.pet_land, R.drawable.pet_run
        )
        val targetW = petSizePx.coerceAtLeast(1)
        val targetH = (petSizePx * 600f / 560f).toInt().coerceAtLeast(1)
        for (id in ids) {
            if (bitmaps.containsKey(id)) continue
            val decoded = runCatching {
                BitmapFactory.decodeResource(resources, id)
            }.getOrNull() ?: continue
            val scaled = if (decoded.width == targetW && decoded.height == targetH) {
                decoded
            } else {
                Bitmap.createScaledBitmap(decoded, targetW, targetH, true).also {
                    if (it !== decoded) decoded.recycle()
                }
            }
            bitmaps[id] = scaled
        }
    }

    /**
     * Pose change with a short crossfade (no hard cuts) and a spring impulse
     * so she squashes then overshoots into the new pose. Blink/walk frames
     * pass impulse=false because they have their own motion.
     */
    private fun setSprite(resId: Int, fadeMs: Long = 130L, impulseKick: Boolean = true) {
        if (resId == currentRes) return
        val prevRes = currentRes
        currentRes = resId
        val front = petImage ?: return
        val back = petImageBack
        if (back != null && prevRes != 0 && fadeMs > 0) {
            val prevBitmap = bitmaps[prevRes]
            if (prevBitmap != null && !prevBitmap.isRecycled) {
                back.setImageBitmap(prevBitmap)
            } else {
                back.setImageResource(prevRes)
            }
            back.alpha = 1f
            front.animate().cancel()
            front.alpha = 0f
            front.animate().alpha(1f).setDuration(fadeMs)
                .withEndAction { back.alpha = 0f }
                .start()
        } else {
            front.alpha = 1f
            back?.alpha = 0f
        }
        val bitmap = bitmaps[resId]
        if (bitmap != null && !bitmap.isRecycled) {
            front.setImageBitmap(bitmap)
        } else {
            front.setImageResource(resId)
        }
        if (impulseKick) impulseVelocity += 1.15f
    }

    /** Single, double or half blink, scheduled like a real character. */
    private fun scheduleBlink(now: Long) {
        blinkWindows = when (Random.nextFloat()) {
            in 0f..0.55f -> listOf(now..now + 150)                       // single
            in 0.55f..0.82f -> listOf(now..now + 140, now + 270..now + 410) // double
            else -> {                                                     // half
                halfBlinkUntil = now + 110
                listOf(now..now + 90)
            }
        }
        nextBlinkAt = now + Random.nextLong(1_800, 4_000)
    }

    private fun isBlinking(now: Long): Boolean = blinkWindows.any { now in it }

    // ------------------------------------------------------------- frame loop

    private fun tick() {
        val image = petImage ?: return
        val now = System.currentTimeMillis()
        val t = (now - startedAt) / 1000.0
        val dt = if (lastTickAt == 0L) 0.05f
            else ((now - lastTickAt) / 1000f).coerceIn(0.01f, 0.12f)
        lastTickAt = now

        when (mode) {
            Mode.IDLE -> {
                if (now >= nextBlinkAt) scheduleBlink(now)
                setSprite(
                    if (isBlinking(now)) R.drawable.pet_blink else R.drawable.pet_idle,
                    fadeMs = 60L, impulseKick = false
                )
                // Layered breathing: slow breath + faster secondary wobble,
                // sway and tilt phase-lagged so tail/hair seem to follow.
                val breath = sin(t * 2.6) + 0.35 * sin(t * 5.3 + 1.3)
                val halfSquash = if (now < halfBlinkUntil) 0.05f else 0f
                image.scaleY = (1f + 0.030f * breath).toFloat() - halfSquash
                image.scaleX = flip * (1f - 0.017f * breath +
                    0.009f * sin(t * 1.7)).toFloat()
                image.translationY = (-dp(7) * (0.5 + 0.5 * sin(t * 2.6 - 0.6)) -
                    dp(2) * sin(t * 5.3)).toFloat()
                image.translationX = (dp(6) * sin(t * 1.15) +
                    dp(2) * sin(t * 2.9 + 2.0)).toFloat()
                image.rotation = (3.4 * sin(t * 1.15 - 0.9) +
                    1.2 * sin(t * 3.7)).toFloat()
                if (now >= nextMicroAt) startMicroAction()
            }
            Mode.MICRO -> {
                val hop = currentRes == R.drawable.pet_jump ||
                    currentRes == R.drawable.pet_happy
                val bounceAmp = if (hop) dp(14) else dp(5)
                val bounceFreq = if (hop) 9.0 else 3.4
                image.translationY = (-abs(sin(t * bounceFreq)) * bounceAmp).toFloat()
                image.scaleY = 1f - 0.04f * abs(cos(t * bounceFreq)).toFloat() +
                    0.015f * sin(t * 3.0).toFloat()
                image.scaleX = flip * (1f + 0.025f * abs(cos(t * bounceFreq)).toFloat())
                image.translationX = (dp(3) * sin(t * 2.2 - 0.7)).toFloat()
                image.rotation = (3.2 * sin(t * 2.2 - 0.9) +
                    1.0 * sin(t * 5.1)).toFloat()
                if (now >= microUntil) endMicroAction()
            }
            Mode.SEQUENCE, Mode.DANCE -> {
                advanceSequence(now)
                val bounce = if (mode == Mode.DANCE) {
                    -abs(sin(t * 9.0)) * dp(16)
                } else {
                    -abs(sin(t * 7.0)) * dp(9)
                }
                image.translationY = bounce.toFloat()
                val freq = if (mode == Mode.DANCE) 9.0 else 7.0
                image.rotation = if (mode == Mode.DANCE) {
                    (9.0 * sin(t * 9.0 - 0.5)).toFloat()
                } else {
                    (4.5 * sin(t * 7.0 - 0.5)).toFloat()
                }
                val squash = abs(cos(t * freq)).toFloat()
                image.scaleY = 1f - 0.055f * squash
                image.scaleX = flip * (1f + 0.04f * squash)
                image.translationX = (dp(3) * sin(t * freq * 0.5)).toFloat()
            }
            Mode.WALK, Mode.CARRY_WALK -> {
                if (now - lastFrameAt >= 130) {
                    lastFrameAt = now
                    frameIndex = (frameIndex + 1) % walkFrames.size
                    setSprite(walkFrames[frameIndex], fadeMs = 70L, impulseKick = false)
                }
                val bob = -abs(sin(t * 10.5)) * dp(11)
                image.translationY = bob.toFloat()
                image.rotation = (5.0 * sin(t * 10.5 - 0.6)).toFloat()
                val stepSquash = abs(cos(t * 10.5)).toFloat()
                image.scaleY = 1f - 0.045f * stepSquash
                image.scaleX = flip * (1f + 0.03f * stepSquash)
                image.translationX = 0f
                if (mode == Mode.CARRY_WALK) {
                    carriedIcon?.translationY = (bob * 0.75).toFloat()
                    carriedIcon?.rotation = (4.0 * sin(t * 10.5 - 1.1)).toFloat()
                }
            }
            Mode.CARRY_PICKUP -> {
                // Squat-lift wobble while picking the icon up / putting it down.
                image.scaleY = 1f - 0.05f * abs(sin(t * 6.0)).toFloat()
                image.scaleX = flip * (1f + 0.03f * abs(sin(t * 6.0)).toFloat())
                image.translationY = 0f
                image.rotation = (2.0 * sin(t * 6.0)).toFloat()
            }
            Mode.DRAG -> {
                image.rotation = (dragVelocityX * 0.012f).coerceIn(-18f, 18f)
                val stretch = 1f + (abs(dragVelocityY) / 9000f).coerceAtMost(0.12f)
                image.scaleY = stretch
                image.scaleX = flip * (2f - stretch).coerceAtLeast(0.9f)
                image.translationY = 0f
            }
            Mode.FALL -> {
                val layoutParams = params
                val root = overlayView
                if (layoutParams != null && root != null) {
                    fallVelocity += dp(140).toFloat() // gravity per tick
                    var newY = layoutParams.y + (fallVelocity * 0.14f).toInt()
                    if (newY >= fallTargetY) {
                        newY = fallTargetY
                        layoutParams.y = newY
                        runCatching { windowManager.updateViewLayout(root, layoutParams) }
                        landAfterFall()
                    } else {
                        layoutParams.y = newY
                        runCatching { windowManager.updateViewLayout(root, layoutParams) }
                    }
                }
                image.rotation *= 0.8f
            }
            Mode.SLEEP -> {
                if (now >= nextSleepSwapAt) {
                    sleepPoseSit = !sleepPoseSit
                    setSprite(if (sleepPoseSit) R.drawable.pet_sit else R.drawable.pet_sleepy)
                    nextSleepSwapAt = now + Random.nextLong(5_000, 8_000)
                    showEmotion("Zzz", Color.rgb(120, 150, 200), 3_200)
                }
                image.scaleX = flip
                image.scaleY = 1f + 0.025f * sin(t * 1.2).toFloat()
                image.translationY = (-dp(2) * (0.5 + 0.5 * sin(t * 1.2))).toFloat()
                image.rotation = (1.2 * sin(t * 0.9)).toFloat()
            }
            Mode.PEEK -> {
                // Half hidden at the edge: lean in, bob, blink shyly.
                if (peekHolding) {
                    if (now >= nextBlinkAt) scheduleBlink(now)
                    setSprite(
                        if (isBlinking(now)) R.drawable.pet_blink else R.drawable.pet_shy,
                        fadeMs = 60L, impulseKick = false
                    )
                    val breath = sin(t * 2.8)
                    image.scaleY = (1f + 0.025f * breath).toFloat()
                    image.scaleX = flip * (1f - 0.014f * breath).toFloat()
                    image.translationY = (-dp(5) * (0.5 + 0.5 * sin(t * 2.8 - 0.6))).toFloat()
                    image.translationX = (dp(3) * sin(t * 1.6) * -peekSide).toFloat()
                    image.rotation = (peekSide * -5.0 + 2.4 * sin(t * 1.6 - 0.8)).toFloat()
                    if (now >= peekUntil) exitPeek(popOut = Random.nextFloat() < 0.6f)
                } else {
                    // Running / sliding toward the edge.
                    image.translationY = (-abs(sin(t * 10.5)) * dp(9)).toFloat()
                    image.rotation = (4.0 * sin(t * 10.5 - 0.6)).toFloat()
                    image.scaleY = 1f - 0.04f * abs(cos(t * 10.5)).toFloat()
                    image.scaleX = flip * (1f + 0.03f * abs(cos(t * 10.5)).toFloat())
                }
            }
        }

        // Spring overshoot layered over every mode (pose-change squash).
        val springAccel = -170f * impulse - 13f * impulseVelocity
        impulseVelocity += springAccel * dt
        impulse = (impulse + impulseVelocity * dt).coerceIn(-0.14f, 0.14f)
        if (abs(impulse) > 0.001f || abs(impulseVelocity) > 0.01f) {
            image.scaleY *= 1f + impulse
            image.scaleX *= 1f - impulse * 0.65f
            image.translationY -= impulse * dp(7)
        }
        // Keep the crossfade layer glued to the front layer.
        petImageBack?.let { back ->
            back.scaleX = image.scaleX
            back.scaleY = image.scaleY
            back.translationX = image.translationX
            back.translationY = image.translationY
            back.rotation = image.rotation
        }
    }

    private fun playSequence(
        frames: List<Pair<Int, Long>>,
        dance: Boolean = false,
        onDone: (() -> Unit)? = null
    ) {
        sequenceToken++
        sequence = frames
        sequenceIndex = 0
        sequenceDone = onDone
        mode = if (dance) Mode.DANCE else Mode.SEQUENCE
        if (frames.isNotEmpty()) {
            setSprite(frames[0].first)
            sequenceFrameEndAt = System.currentTimeMillis() + frames[0].second
        }
    }

    private fun advanceSequence(now: Long) {
        if (sequence.isEmpty() || now < sequenceFrameEndAt) return
        sequenceIndex++
        if (sequenceIndex >= sequence.size) {
            val done = sequenceDone
            sequence = emptyList()
            sequenceDone = null
            mode = Mode.IDLE
            flip = 1f
            nextMicroAt = now + Random.nextLong(5_000, 12_000)
            setSprite(R.drawable.pet_idle)
            done?.invoke()
        } else {
            setSprite(sequence[sequenceIndex].first)
            sequenceFrameEndAt = now + sequence[sequenceIndex].second
        }
    }

    private fun cancelSequence() {
        sequenceToken++
        sequence = emptyList()
        sequenceDone = null
    }

    // ------------------------------------------------------------ micro-actions

    private fun startMicroAction() {
        val layoutParams = params
        val screenWidth = resources.displayMetrics.widthPixels
        val nearEdge = layoutParams != null &&
            (layoutParams.x < dp(24) || layoutParams.x > screenWidth - dp(190))
        val now = System.currentTimeMillis()

        // Sometimes hide at the screen edge and peek out (老大's request).
        if (Random.nextFloat() < 0.20f) {
            startPeek(if (Random.nextBoolean()) -1 else 1)
            return
        }
        // Occasionally take a little walk instead of a pose.
        if (!nearEdge && Random.nextFloat() < 0.28f) {
            showBubble(listOf("散步散步～", "去那边看看", "哼哼小曲～").random(), 2_400)
            walkALittle()
            nextMicroAt = now + Random.nextLong(7_000, 14_000)
            return
        }

        data class Micro(
            val res: Int, val durationMs: Long, val bubble: String?,
            val voiceRes: Int?, val symbol: String?
        )
        val options = mutableListOf(
            Micro(R.drawable.pet_stretch, 1_700, "伸个懒腰～", null, null),
            Micro(R.drawable.pet_sit, 3_200, "抱着尾巴休息一下", null, "♥"),
            Micro(R.drawable.pet_heart, 2_200, "比心给你～", R.raw.voice_happy, "♥"),
            Micro(R.drawable.pet_think, 2_600, "想一想今天吃什么呢", null, "？"),
            Micro(R.drawable.pet_bow, 1_900, "主人好～", R.raw.voice_wave, "★"),
            Micro(R.drawable.pet_shy, 2_200, "偷偷看你一眼", null, "♥"),
            Micro(R.drawable.pet_wave, 1_600, "主人，记得喝水哦～", R.raw.voice_water, "★"),
            Micro(R.drawable.pet_surprised, 1_500, "哇！吓我一跳！", R.raw.voice_surprised, "！"),
            Micro(R.drawable.pet_blink, 1_200, "嘿嘿～", null, "★"),
            Micro(R.drawable.pet_happy, 1_800, "今天心情超好！", R.raw.voice_happy, "★"),
            Micro(R.drawable.pet_jump, 1_100, "蹦一下！", null, "★"),
            Micro(R.drawable.pet_happy, 2_400, "哼哼～小曲时间", null, "♪")
        )
        if (nearEdge) {
            // Peek shyly from the screen edge more often.
            repeat(3) {
                options.add(Micro(R.drawable.pet_shy, 2_400, "我躲在这里哦", null, "♥"))
            }
        }
        val micro = options.random()
        mode = Mode.MICRO
        microUntil = now + micro.durationMs
        setSprite(micro.res)
        micro.symbol?.let { showEmotion(it, Color.rgb(240, 140, 170), micro.durationMs) }
        micro.bubble?.let { showBubble(it, micro.durationMs + 700, micro.voiceRes) }
    }

    private fun endMicroAction() {
        mode = Mode.IDLE
        flip = 1f
        setSprite(R.drawable.pet_idle)
        nextMicroAt = System.currentTimeMillis() + Random.nextLong(5_000, 12_000)
    }

    // ------------------------------------------------------- hide at the edge

    private fun edgeInsideX(side: Int): Int =
        if (side < 0) 0 else clampX(resources.displayMetrics.widthPixels)

    /** X where only about half of her shows past the screen edge. */
    private fun peekHiddenX(side: Int): Int {
        val rootWidth = overlayView?.width?.takeIf { it > 0 } ?: dp(170)
        val screenWidth = resources.displayMetrics.widthPixels
        return if (side < 0) {
            -rootWidth / 2 + (petSizePx * 0.12f).toInt()
        } else {
            screenWidth - rootWidth / 2 - (petSizePx * 0.12f).toInt()
        }
    }

    private fun animateX(toX: Int, durationMs: Long, overshoot: Float, onDone: () -> Unit) {
        val root = overlayView ?: return
        val layoutParams = params ?: return
        val fromX = layoutParams.x
        moveAnimator?.cancel()
        moveAnimator = ValueAnimator.ofInt(fromX, toX).apply {
            duration = durationMs
            interpolator = if (overshoot > 0f) OvershootInterpolator(overshoot)
                else DecelerateInterpolator()
            addUpdateListener { animation ->
                layoutParams.x = animation.animatedValue as Int
                runCatching { windowManager.updateViewLayout(root, layoutParams) }
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) = onDone()
            })
            start()
        }
    }

    /**
     * Run to a screen edge, slide half off-screen and peek out for a few
     * seconds. With alreadyAtEdge (dragged there) she slides straight out.
     */
    private fun startPeek(side: Int, alreadyAtEdge: Boolean = false) {
        val layoutParams = params ?: return
        if (carrying || sleeping || peekSide != 0) return
        cancelSequence()
        val token = ++peekToken
        peekSide = side
        peekHolding = false
        peekReturnX = layoutParams.x
        mode = Mode.PEEK
        flip = if (side < 0) -1f else 1f
        setSprite(R.drawable.pet_run)
        if (Random.nextFloat() < 0.6f) {
            showBubble(listOf("躲猫猫～", "你找不到我哦", "藏起来啦").random(), 2_200)
        }
        val slideOut = {
            if (token == peekToken && peekSide == side && mode == Mode.PEEK) {
                setSprite(R.drawable.pet_shy)
                animateX(peekHiddenX(side), 650, overshoot = 0.7f) {
                    if (token == peekToken && peekSide == side && mode == Mode.PEEK) {
                        peekHolding = true
                        peekUntil = System.currentTimeMillis() +
                            Random.nextLong(3_500, 6_500)
                        nextBlinkAt = System.currentTimeMillis() + 900
                        nameLabel?.visibility = View.GONE
                        showEmotion("♥", Color.rgb(240, 140, 170), 1_600)
                    }
                }
            }
        }
        if (alreadyAtEdge) {
            slideOut()
        } else {
            val insideX = edgeInsideX(side)
            val distance = abs(insideX - layoutParams.x)
            val duration = (distance * 1.1f).toLong().coerceIn(700, 2_400)
            animateX(insideX, duration, overshoot = 0f) { slideOut() }
        }
    }

    /** Pop back inside: jump out if tapped, or stroll back on her own. */
    private fun exitPeek(popOut: Boolean) {
        val side = peekSide
        if (side == 0) return
        val token = ++peekToken
        peekSide = 0
        peekHolding = false
        applySettings() // restore name label
        flip = 1f
        mode = Mode.PEEK // keep peek transforms while sliding in
        setSprite(if (popOut) R.drawable.pet_jump else R.drawable.pet_run)
        animateX(edgeInsideX(side), 520, overshoot = 1.1f) {
            if (token != peekToken) return@animateX
            if (popOut) {
                playSequence(
                    listOf(
                        R.drawable.pet_jump to 300L,
                        R.drawable.pet_land to 300L,
                        R.drawable.pet_heart to 750L,
                        R.drawable.pet_wave to 650L
                    )
                )
                showEmotion("★ ♥", Color.rgb(240, 120, 160), 2_000)
                showBubble("被你发现啦！", 2_400, R.raw.voice_happy)
            } else {
                val backX = clampX(peekReturnX)
                mode = Mode.WALK
                frameIndex = 0
                lastFrameAt = 0L
                flip = if (backX >= edgeInsideX(side)) 1f else -1f
                setSprite(walkFrames[0], fadeMs = 70L, impulseKick = false)
                animateX(backX, 1_600, overshoot = 0.4f) {
                    if (token == peekToken) {
                        flip = 1f
                        if (mode == Mode.WALK) mode = Mode.IDLE
                        nextMicroAt = System.currentTimeMillis() +
                            Random.nextLong(5_000, 12_000)
                        setSprite(R.drawable.pet_idle)
                    }
                }
            }
        }
    }

    /** Abort peeking and snap back inside (drag, dance, carry, sleep). */
    private fun cancelPeek() {
        if (peekSide == 0) return
        peekToken++
        val side = peekSide
        peekSide = 0
        peekHolding = false
        moveAnimator?.cancel()
        params?.let { layoutParams ->
            layoutParams.x = edgeInsideX(side)
            overlayView?.let { root ->
                runCatching { windowManager.updateViewLayout(root, layoutParams) }
            }
        }
        flip = 1f
        applySettings()
    }

    // ------------------------------------------------------------------ touch

    private fun attachTouch(root: View, layoutParams: WindowManager.LayoutParams) {
        var downRawX = 0f
        var downRawY = 0f
        var startX = 0
        var startY = 0
        var downAt = 0L
        var lastTapAt = 0L
        var moved = false
        var longPressHandled = false
        var lastMoveX = 0f
        var lastMoveY = 0f
        var lastMoveAt = 0L

        val longPressRunnable = Runnable {
            longPressHandled = true
            showBubble("打开设置啦", 1_600)
            startActivity(
                Intent(this, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }

        root.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startX = layoutParams.x
                    startY = layoutParams.y
                    downAt = System.currentTimeMillis()
                    moved = false
                    longPressHandled = false
                    lastMoveX = event.rawX
                    lastMoveY = event.rawY
                    lastMoveAt = downAt
                    dragVelocityX = 0f
                    dragVelocityY = 0f
                    handler.postDelayed(longPressRunnable, 650)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downRawX
                    val dy = event.rawY - downRawY
                    if (abs(dx) > dp(8) || abs(dy) > dp(8)) {
                        if (!moved) {
                            moved = true
                            handler.removeCallbacks(longPressRunnable)
                            if (peekSide != 0) cancelPeek()
                            if (carrying || walking) cancelMovement()
                            cancelSequence()
                            mode = Mode.DRAG
                            setSprite(R.drawable.pet_shy)
                        }
                    }
                    if (moved) {
                        val now = System.currentTimeMillis()
                        val dt = (now - lastMoveAt).coerceAtLeast(1)
                        dragVelocityX = (event.rawX - lastMoveX) / dt * 1000f
                        dragVelocityY = (event.rawY - lastMoveY) / dt * 1000f
                        lastMoveX = event.rawX
                        lastMoveY = event.rawY
                        lastMoveAt = now
                        if (abs(dragVelocityX) > 900f) {
                            flip = if (dragVelocityX >= 0) 1f else -1f
                            setSprite(R.drawable.pet_run)
                        } else if (abs(dragVelocityX) < 350f) {
                            setSprite(R.drawable.pet_shy)
                        }
                        layoutParams.x = clampX(startX + dx.toInt())
                        layoutParams.y = clampY(startY + dy.toInt())
                        runCatching { windowManager.updateViewLayout(root, layoutParams) }
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    handler.removeCallbacks(longPressRunnable)
                    val now = System.currentTimeMillis()
                    if (!moved && !longPressHandled && now - downAt < 350) {
                        if (now - lastTapAt < 380) {
                            dance()
                            lastTapAt = 0L
                        } else {
                            onTap()
                            lastTapAt = now
                        }
                    } else if (moved) {
                        lastInteractionAt = now
                        val wasSleeping = sleeping
                        wakeUp(stretch = false)
                        val screenWidth = resources.displayMetrics.widthPixels
                        if (!wasSleeping && dragVelocityY <= 900f &&
                            layoutParams.x <= dp(20)
                        ) {
                            // Dropped at the left edge: hide and peek out.
                            flip = 1f
                            startPeek(-1, alreadyAtEdge = true)
                        } else if (!wasSleeping && dragVelocityY <= 900f &&
                            layoutParams.x >= screenWidth - dp(175)
                        ) {
                            flip = 1f
                            startPeek(1, alreadyAtEdge = true)
                        } else if (dragVelocityY > 900f) {
                            // Flung downward: small gravity fall, then land.
                            mode = Mode.FALL
                            setSprite(R.drawable.pet_run)
                            fallVelocity = dragVelocityY.coerceAtMost(2_400f)
                            val drop = dp(150)
                            fallTargetY = clampY(layoutParams.y + drop)
                            if (fallTargetY <= layoutParams.y) landAfterFall()
                        } else {
                            playSequence(
                                listOf(
                                    R.drawable.pet_land to 320L,
                                    R.drawable.pet_wave to 700L,
                                    R.drawable.pet_heart to 700L
                                )
                            )
                            showBubble(
                                if (wasSleeping) "哈～被你抱醒啦" else "这里也不错～",
                                1_900
                            )
                        }
                        if (peekSide == 0) flip = 1f
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun landAfterFall() {
        mode = Mode.SEQUENCE
        playSequence(
            listOf(
                R.drawable.pet_land to 380L,
                R.drawable.pet_surprised to 500L,
                R.drawable.pet_heart to 800L
            )
        )
        showEmotion("★", Color.rgb(240, 180, 60), 1_400)
        showBubble("哎哟，落地啦！", 2_000, R.raw.voice_surprised)
    }

    private fun onTap() {
        if (mode == Mode.PEEK && peekHolding) {
            lastInteractionAt = System.currentTimeMillis()
            exitPeek(popOut = true)
            return
        }
        if (carrying || walking) return
        val now = System.currentTimeMillis()
        lastInteractionAt = now
        val wasSleeping = sleeping
        wakeUp(stretch = false)
        recentPokes = if (now - lastPokeAt < 2_500) recentPokes + 1 else 1
        lastPokeAt = now

        when {
            wasSleeping -> {
                playSequence(
                    listOf(
                        R.drawable.pet_stretch to 800L,
                        R.drawable.pet_surprised to 600L,
                        R.drawable.pet_heart to 800L
                    )
                )
                showEmotion("！", Color.rgb(240, 160, 40), 1_800)
                showBubble("哈～睡醒啦！", 2_400, R.raw.voice_wave)
            }
            recentPokes >= 5 -> {
                recentPokes = 0
                playSequence(
                    listOf(
                        R.drawable.pet_angry to 500L,
                        R.drawable.pet_surprised to 350L,
                        R.drawable.pet_angry to 700L,
                        R.drawable.pet_shy to 700L
                    )
                )
                showEmotion("💢", Color.rgb(230, 90, 90), 2_200)
                showBubble("哼，别一直戳我啦！", 2_600, R.raw.voice_angry)
            }
            recentPokes == 3 -> {
                playSequence(
                    listOf(
                        R.drawable.pet_jump to 280L,
                        R.drawable.pet_surprised to 700L,
                        R.drawable.pet_shy to 700L
                    )
                )
                showEmotion("？", Color.rgb(240, 160, 40), 1_800)
                showBubble("哇！吓我一跳！", 2_200, R.raw.voice_surprised)
            }
            else -> {
                playSequence(
                    listOf(
                        R.drawable.pet_jump to 300L,
                        R.drawable.pet_land to 300L,
                        R.drawable.pet_heart to 650L,
                        R.drawable.pet_happy to 650L
                    )
                )
                showEmotion(listOf("★", "♥", "★ ♥").random(), Color.rgb(240, 120, 160), 1_800)
                val (line, clip) = tapLines.random()
                showBubble(line, 2_800, clip)
            }
        }
    }

    private fun dance() {
        if (carrying || walking) return
        cancelPeek()
        lastInteractionAt = System.currentTimeMillis()
        wakeUp(stretch = false)
        showEmotion("★ ♥ ★", Color.rgb(240, 120, 160), 4_200)
        showBubble("一起来跳舞吧！", 3_400, R.raw.voice_dance)
        val frames = mutableListOf<Pair<Int, Long>>()
        repeat(3) {
            for (res in danceFrames) frames.add(res to 190L)
            frames.add(R.drawable.pet_jump to 220L)
            frames.add(R.drawable.pet_land to 220L)
        }
        frames.add(R.drawable.pet_bow to 700L)
        frames.add(R.drawable.pet_heart to 800L)
        playSequence(frames, dance = true)
    }

    // ---------------------------------------------------------------- movement

    private fun walkALittle() {
        val layoutParams = params ?: return
        if (walking || carrying || sleeping) return
        val direction = if (Random.nextBoolean()) 1 else -1
        val toX = clampX(layoutParams.x + dp(Random.nextInt(60, 130)) * direction)
        movePetTo(toX, 1_600, carry = false) {
            playSequence(
                listOf(
                    R.drawable.pet_land to 300L,
                    R.drawable.pet_think to 800L
                )
            )
        }
    }

    /** Walks horizontally cycling walk1-4, flipping by direction. */
    private fun movePetTo(toX: Int, durationMs: Long, carry: Boolean, onDone: () -> Unit) {
        val root = overlayView ?: return
        val layoutParams = params ?: return
        walking = true
        cancelSequence()
        mode = if (carry) Mode.CARRY_WALK else Mode.WALK
        frameIndex = 0
        lastFrameAt = 0L
        setSprite(walkFrames[0])
        val fromX = layoutParams.x
        flip = if (toX >= fromX) 1f else -1f
        moveAnimator?.cancel()
        moveAnimator = ValueAnimator.ofInt(fromX, toX).apply {
            duration = durationMs
            // A little overshoot when strolling; steady when carrying an app.
            interpolator = if (carry) AccelerateDecelerateInterpolator()
                else OvershootInterpolator(0.55f)
            addUpdateListener { animation ->
                layoutParams.x = animation.animatedValue as Int
                runCatching { windowManager.updateViewLayout(root, layoutParams) }
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    walking = false
                    flip = 1f
                    carriedIcon?.translationY = 0f
                    if (mode == Mode.WALK || mode == Mode.CARRY_WALK) mode = Mode.IDLE
                    onDone()
                }

                override fun onAnimationCancel(animation: Animator) {
                    walking = false
                    flip = 1f
                    carriedIcon?.translationY = 0f
                }
            })
            start()
        }
    }

    private fun cancelMovement() {
        cancelPeek()
        moveAnimator?.cancel()
        moveAnimator = null
        walking = false
        flip = 1f
        carriedIcon?.translationY = 0f
        if (carrying) {
            carrying = false
            carriedIcon?.visibility = View.GONE
            carriedPackage = null
            playSequence(
                listOf(
                    R.drawable.pet_land to 320L,
                    R.drawable.pet_surprised to 700L
                )
            )
            showBubble("哎呀，先放下啦", 1_800)
        }
    }

    /**
     * Simulation of carrying a desktop app away: an overlay cannot remove real
     * launcher icons, so she picks a real installed app, holds its real icon
     * overhead, walks across the screen, and puts it down. Tapping the icon
     * launches that app.
     */
    private fun carryAwayApp() {
        if (overlayView == null || carrying || walking || sleeping) return
        cancelPeek()
        val layoutParams = params ?: return
        val app = pickRandomApp()
        if (app == null) {
            playSequence(
                listOf(
                    R.drawable.pet_think to 700L,
                    R.drawable.pet_surprised to 800L
                )
            )
            showBubble("咦，没有找到可以抱的软件呢", 2_600)
            return
        }
        val (pkg, label, icon) = app
        carrying = true
        carriedPackage = pkg
        cancelSequence()
        mode = Mode.CARRY_PICKUP
        setSprite(R.drawable.pet_carry)
        carriedIcon?.setImageDrawable(icon)
        carriedIcon?.visibility = View.VISIBLE
        showEmotion("★", Color.rgb(240, 180, 60), 2_400)
        showBubble("嘿咻嘿咻，把「$label」抱走啦！", 3_800, R.raw.voice_carry)

        val screenWidth = resources.displayMetrics.widthPixels
        val targetX = if (layoutParams.x < screenWidth / 2) clampX(screenWidth) else 0
        handler.postDelayed({
            if (!carrying) return@postDelayed
            movePetTo(targetX, 4_600, carry = true) {
                if (carrying) putDownApp(label)
            }
        }, 800)
    }

    private fun putDownApp(label: String) {
        mode = Mode.CARRY_PICKUP
        setSprite(R.drawable.pet_carry)
        handler.postDelayed({
            carrying = false
            val pkg = carriedPackage
            carriedIcon?.visibility = View.GONE
            carriedPackage = null
            playSequence(
                listOf(
                    R.drawable.pet_land to 320L,
                    R.drawable.pet_heart to 800L,
                    R.drawable.pet_bow to 700L
                )
            )
            showEmotion("♥", Color.rgb(240, 120, 160), 2_200)
            showBubble("呼，轻轻放好啦！点图标就能打开「$label」哦", 3_800, R.raw.voice_putdown)
            if (pkg != null) showDroppedIcon(pkg)
        }, 650)
    }

    private fun pickRandomApp(): Triple<String, String, android.graphics.drawable.Drawable>? {
        val pm = packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved: List<ResolveInfo> = runCatching {
            if (Build.VERSION.SDK_INT >= 33) {
                pm.queryIntentActivities(
                    intent,
                    PackageManager.ResolveInfoFlags.of(0L)
                )
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(intent, 0)
            }
        }.getOrDefault(emptyList())
        val candidates = resolved
            .map { it.activityInfo.packageName }
            .distinct()
            .filter { it != packageName }
            .filter { pm.getLaunchIntentForPackage(it) != null }
        if (candidates.isEmpty()) return null
        val pkg = candidates.random()
        return runCatching {
            val info = pm.getApplicationInfo(pkg, 0)
            val label = pm.getApplicationLabel(info).toString()
            Triple(pkg, label, pm.getApplicationIcon(info))
        }.getOrNull()
    }

    private fun showDroppedIcon(pkg: String) {
        removeDroppedIcon()
        val layoutParams = params ?: return
        val icon = runCatching { packageManager.getApplicationIcon(pkg) }.getOrNull() ?: return
        val size = dp(58)
        val view = ImageView(this).apply {
            setImageDrawable(icon)
            contentDescription = "被小肥鱼放下的软件"
            setOnClickListener {
                launchApp(pkg)
                removeDroppedIcon()
            }
        }
        val dropParams = WindowManager.LayoutParams(
            size,
            size,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = clampX(layoutParams.x + dp(36))
            y = clampY(layoutParams.y + dp(58))
        }
        droppedView = view
        runCatching { windowManager.addView(view, dropParams) }
        handler.postDelayed({
            if (droppedView === view) {
                view.animate().alpha(0f).setDuration(600)
                    .withEndAction { if (droppedView === view) removeDroppedIcon() }
                    .start()
            }
        }, 9_000)
    }

    private fun removeDroppedIcon() {
        droppedView?.let { runCatching { windowManager.removeView(it) } }
        droppedView = null
    }

    private fun launchApp(pkg: String?) {
        if (pkg == null) return
        val intent = packageManager.getLaunchIntentForPackage(pkg)
        if (intent == null) {
            Toast.makeText(this, "这个软件打不开啦", Toast.LENGTH_SHORT).show()
            return
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { startActivity(intent) }
            .onFailure { Toast.makeText(this, "这个软件打不开啦", Toast.LENGTH_SHORT).show() }
    }

    // ------------------------------------------------------------------- sleep

    private fun fallAsleep() {
        if (sleeping) return
        cancelPeek()
        if (carrying || walking) cancelMovement()
        cancelSequence()
        sleeping = true
        mode = Mode.SLEEP
        sleepPoseSit = false
        setSprite(R.drawable.pet_sleepy)
        nextSleepSwapAt = System.currentTimeMillis() + 6_000
        showEmotion("Zzz", Color.rgb(120, 150, 200), 4_000)
        showBubble("好困呀，先眯一会儿～", 4_000, R.raw.voice_sleepy)
    }

    private fun wakeUp(stretch: Boolean = true) {
        if (!sleeping) return
        sleeping = false
        mode = Mode.IDLE
        flip = 1f
        if (stretch) {
            playSequence(
                listOf(
                    R.drawable.pet_stretch to 900L,
                    R.drawable.pet_wave to 600L
                )
            )
            showBubble("哈～睡醒啦！", 2_200, R.raw.voice_wave)
        } else {
            setSprite(R.drawable.pet_idle)
        }
        nextMicroAt = System.currentTimeMillis() + Random.nextLong(5_000, 12_000)
    }

    // ------------------------------------------------------------------- misc

    private fun showEmotion(symbol: String, color: Int, durationMs: Long) {
        val view = emotion ?: return
        view.text = symbol
        view.setTextColor(color)
        view.animate().cancel()
        view.scaleX = 0.6f
        view.scaleY = 0.6f
        view.animate().alpha(1f).scaleX(1.15f).scaleY(1.15f).setDuration(200)
            .withEndAction {
                view.animate().scaleX(1f).scaleY(1f).setDuration(150).start()
            }
            .start()
        handler.postDelayed({
            if (view.text == symbol) {
                view.animate().alpha(0f).setDuration(350).start()
            }
        }, durationMs)
    }

    private fun showBubble(message: String, durationMs: Long, voiceRes: Int? = null) {
        val view = bubble ?: return
        view.text = message
        view.animate().cancel()
        view.animate().alpha(1f).setDuration(180).start()
        handler.postDelayed({
            if (view.text == message) {
                view.animate().alpha(0f).setDuration(350).start()
            }
        }, durationMs)
        if (voiceRes != null && voiceEnabled) {
            if (voice == null) voice = PetVoice(this)
            voice?.play(voiceRes)
        }
    }

    private fun clampX(x: Int): Int {
        val width = resources.displayMetrics.widthPixels
        return x.coerceIn(0, (width - dp(150)).coerceAtLeast(0))
    }

    private fun clampY(y: Int): Int {
        val height = resources.displayMetrics.heightPixels
        return y.coerceIn(0, (height - dp(220)).coerceAtLeast(0))
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            "小肥鱼桌宠",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "桌宠运行状态"
        }
        manager.createNotificationChannel(channel)
    }

    private fun startAsForeground() {
        val openIntent = PendingIntent.getActivity(
            this,
            1,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, PetService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }

        val notification = builder
            .setContentTitle("小肥鱼正在陪你")
            .setContentText("点这里打开设置，或让她先休息")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(this, android.R.drawable.ic_menu_close_clear_cancel),
                    "关闭桌宠",
                    stopIntent
                ).build()
            )
            .build()

        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        const val ACTION_START = "com.ylq.bluewhalepet.START"
        const val ACTION_STOP = "com.ylq.bluewhalepet.STOP"
        const val ACTION_DANCE = "com.ylq.bluewhalepet.DANCE"
        const val ACTION_SLEEP = "com.ylq.bluewhalepet.SLEEP"
        const val ACTION_GREET = "com.ylq.bluewhalepet.GREET"
        const val ACTION_CARRY = "com.ylq.bluewhalepet.CARRY"
        const val ACTION_REFRESH_SETTINGS = "com.ylq.bluewhalepet.REFRESH_SETTINGS"
        const val PREFS_NAME = "blue_whale_pet"
        const val KEY_PET_SIZE_DP = "pet_size_dp"
        const val KEY_VOICE_ENABLED = "voice_enabled"
        const val KEY_NAME_LABEL_ENABLED = "name_label_enabled"
        const val KEY_PET_NAME = "pet_name"
        const val DEFAULT_PET_NAME = "一只小肥鱼OvO"
        const val DEFAULT_SIZE_DP = 140

        @Volatile
        var isRunning: Boolean = false
            private set

        private const val CHANNEL_ID = "blue_whale_pet"
        private const val NOTIFICATION_ID = 2001
    }
}
