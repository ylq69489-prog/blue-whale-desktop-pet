package com.ylq.bluewhalepet

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ObjectAnimator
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
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random

class PetService : Service() {

    private enum class State { IDLE, BLINK, HAPPY, SURPRISED, ANGRY, SLEEPY, WAVE, WALK, CARRY, DANCE }

    private lateinit var windowManager: WindowManager
    private var overlayView: LinearLayout? = null
    private var petFrame: FrameLayout? = null
    private var petImage: ImageView? = null
    private var carriedIcon: ImageView? = null
    private var bubble: TextView? = null
    private var emotion: TextView? = null
    private var nameLabel: TextView? = null
    private var params: WindowManager.LayoutParams? = null
    private val handler = Handler(Looper.getMainLooper())
    private var bobAnimator: ObjectAnimator? = null
    private var swayAnimator: ObjectAnimator? = null
    private var moveAnimator: ValueAnimator? = null
    private var voice: PetVoice? = null
    private var voiceEnabled = true
    private var state = State.IDLE
    private var revertRunnable: Runnable? = null
    private var danceToken = 0
    private var lastInteractionAt = System.currentTimeMillis()
    private var sleeping = false
    private var walking = false
    private var carrying = false
    private var carriedPackage: String? = null
    private var droppedView: ImageView? = null
    private var droppedPackage: String? = null
    private var recentPokes = 0
    private var lastPokeAt = 0L
    private var petSizePx = 0

    // Bubble line paired with the matching cute-voice clip.
    private val tapLines = listOf(
        "嘿嘿，摸摸头，充电完成！" to R.raw.voice_tap,
        "好开心呀！" to R.raw.voice_happy,
        "主人，今天也要开心哦～" to R.raw.voice_hello,
        "我在看着你呢，陪你一起加油！" to R.raw.voice_wave
    )

    private val idlePhrases = listOf(
        "散步散步～",
        "今天的云像棉花糖",
        "偷偷看你一眼",
        "尾巴有点痒痒的",
        "哼哼小曲～",
        "要不要来一局知识抢答？"
    )

    private val idleRunnable = object : Runnable {
        override fun run() {
            if (overlayView == null) return
            val idleFor = System.currentTimeMillis() - lastInteractionAt
            if (idleFor > 90_000 && !sleeping && !carrying) {
                fallAsleep()
            } else if (!sleeping && !carrying && !walking) {
                when (Random.nextFloat()) {
                    in 0f..0.18f -> {
                        setSprite(R.drawable.pet_wave, State.WAVE, 2_200)
                        showBubble("主人，记得喝水哦～", 3_000, R.raw.voice_water)
                    }
                    in 0.18f..0.30f -> {
                        setSprite(R.drawable.pet_surprised, State.SURPRISED, 1_600)
                        showEmotion("！", Color.rgb(240, 160, 40), 1_600)
                        showBubble("哇！吓我一跳！", 2_200, R.raw.voice_surprised)
                    }
                    else -> {
                        showBubble(idlePhrases.random(), 2_800)
                        walkALittle()
                    }
                }
            }
            handler.postDelayed(this, Random.nextLong(18_000, 32_000))
        }
    }

    private val blinkRunnable = object : Runnable {
        override fun run() {
            if (overlayView == null) return
            if (!sleeping && state == State.IDLE) {
                setSprite(R.drawable.pet_blink, State.BLINK, 160)
            }
            handler.postDelayed(this, Random.nextLong(2_500, 4_500))
        }
    }

    private val carryRunnable = object : Runnable {
        override fun run() {
            if (overlayView == null) return
            if (!sleeping && !carrying && !walking && state == State.IDLE) {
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
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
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
                setSprite(R.drawable.pet_wave, State.WAVE, 2_400)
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
        handler.removeCallbacksAndMessages(null)
        bobAnimator?.cancel()
        swayAnimator?.cancel()
        moveAnimator?.cancel()
        voice?.shutdown()
        voice = null
        overlayView?.let { runCatching { windowManager.removeView(it) } }
        overlayView = null
        removeDroppedIcon()
        super.onDestroy()
    }

    private fun showOverlay() {
        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        val sizeDp = prefs.getInt(KEY_PET_SIZE_DP, DEFAULT_SIZE_DP)
        petSizePx = dp(sizeDp)
        voiceEnabled = prefs.getBoolean(KEY_VOICE_ENABLED, true)
        if (voice == null) voice = PetVoice(this)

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

        petImage = ImageView(this).apply {
            setImageResource(R.drawable.pet_wave)
            adjustViewBounds = true
            contentDescription = "小肥鱼桌宠"
        }
        state = State.WAVE

        carriedIcon = ImageView(this).apply {
            visibility = View.GONE
            contentDescription = "被抱走的软件"
            setOnClickListener { launchApp(carriedPackage) }
        }

        nameLabel = TextView(this).apply {
            text = "一只小肥鱼OvO"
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
            visibility = if (prefs.getBoolean(KEY_NAME_LABEL_ENABLED, true)) {
                View.VISIBLE
            } else {
                View.GONE
            }
        }

        val frame = FrameLayout(this).apply {
            addView(
                petImage,
                FrameLayout.LayoutParams(petSizePx, (petSizePx * 1.07f).toInt(), Gravity.CENTER)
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
        petFrame = frame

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
        startBobbing()
        startSwaying()
        showEmotion("★", Color.rgb(240, 180, 60), 2_000)
        showBubble("主人好呀！小肥鱼来陪你啦～", 3_400, R.raw.voice_hello)
        handler.postDelayed({
            if (state == State.WAVE) setSprite(R.drawable.pet_idle, State.IDLE)
        }, 2_600)
        handler.postDelayed(idleRunnable, 18_000)
        handler.postDelayed(blinkRunnable, 2_800)
        handler.postDelayed(carryRunnable, Random.nextLong(60_000, 120_000))
    }

    private fun attachTouch(root: View, layoutParams: WindowManager.LayoutParams) {
        var downRawX = 0f
        var downRawY = 0f
        var startX = 0
        var startY = 0
        var downAt = 0L
        var lastTapAt = 0L
        var moved = false
        var longPressHandled = false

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
                            if (carrying || walking) cancelMovement()
                        }
                    }
                    if (moved) {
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
                        wakeUp()
                        setSprite(R.drawable.pet_wave, State.WAVE, 1_800)
                        showBubble("这里也不错～", 1_800)
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun onTap() {
        if (carrying) return
        val now = System.currentTimeMillis()
        lastInteractionAt = now
        danceToken++
        val wasSleeping = sleeping
        wakeUp()
        recentPokes = if (now - lastPokeAt < 2_500) recentPokes + 1 else 1
        lastPokeAt = now
        bounce()

        when {
            wasSleeping -> {
                setSprite(R.drawable.pet_surprised, State.SURPRISED, 1_800)
                showEmotion("！", Color.rgb(240, 160, 40), 1_800)
                showBubble("哇！吓我一跳！", 2_400, R.raw.voice_surprised)
            }
            recentPokes >= 5 -> {
                recentPokes = 0
                setSprite(R.drawable.pet_angry, State.ANGRY, 2_400)
                showEmotion("💢", Color.rgb(230, 90, 90), 2_200)
                shakePet()
                showBubble("哼，别一直戳我啦！", 2_600, R.raw.voice_angry)
            }
            recentPokes == 3 -> {
                setSprite(R.drawable.pet_surprised, State.SURPRISED, 1_800)
                showEmotion("？", Color.rgb(240, 160, 40), 1_800)
                showBubble("哇！吓我一跳！", 2_200, R.raw.voice_surprised)
            }
            else -> {
                setSprite(R.drawable.pet_happy, State.HAPPY, 1_900)
                showEmotion(listOf("★", "♥", "★ ♥").random(), Color.rgb(240, 120, 160), 1_800)
                val (line, clip) = tapLines.random()
                showBubble(line, 2_800, clip)
            }
        }
    }

    private fun dance() {
        if (carrying) return
        lastInteractionAt = System.currentTimeMillis()
        wakeUp()
        val token = ++danceToken
        showEmotion("★ ♥ ★", Color.rgb(240, 120, 160), 3_200)
        showBubble("一起来跳舞吧！", 3_200, R.raw.voice_dance)
        val frames = listOf(
            R.drawable.pet_happy,
            R.drawable.pet_wave,
            R.drawable.pet_blink,
            R.drawable.pet_happy,
            R.drawable.pet_wave,
            R.drawable.pet_idle
        )
        frames.forEachIndexed { i, res ->
            handler.postDelayed({
                if (token != danceToken || carrying || sleeping) return@postDelayed
                setSprite(res, State.DANCE)
                petImage?.animate()?.cancel()
                petImage?.animate()
                    ?.rotation(if (i % 2 == 0) -8f else 8f)
                    ?.translationY(-dp(14).toFloat())
                    ?.setDuration(220)
                    ?.withEndAction {
                        petImage?.animate()?.rotation(0f)?.translationY(0f)?.setDuration(220)?.start()
                    }
                    ?.start()
                if (i == frames.lastIndex) {
                    handler.postDelayed({
                        if (token == danceToken && state == State.DANCE) {
                            setSprite(R.drawable.pet_idle, State.IDLE)
                        }
                    }, 500)
                }
            }, i * 480L)
        }
    }

    private fun bounce() {
        val image = petImage ?: return
        image.animate().cancel()
        image.animate().scaleX(1.10f).scaleY(0.90f).setDuration(110)
            .withEndAction {
                image.animate().scaleX(0.97f).scaleY(1.05f).setDuration(130)
                    .withEndAction {
                        image.animate().scaleX(1f).scaleY(1f).setDuration(160).start()
                    }.start()
            }.start()
    }

    private fun shakePet() {
        val image = petImage ?: return
        image.animate().rotation(-7f).setDuration(90)
            .withEndAction {
                image.animate().rotation(7f).setDuration(90)
                    .withEndAction {
                        image.animate().rotation(0f).setDuration(90).start()
                    }.start()
            }.start()
    }

    private fun startBobbing() {
        val image = petImage ?: return
        bobAnimator = ObjectAnimator.ofFloat(image, View.TRANSLATION_Y, 0f, -dp(7).toFloat(), 0f).apply {
            duration = 2_200
            repeatCount = ValueAnimator.INFINITE
            interpolator = AccelerateDecelerateInterpolator()
            start()
        }
    }

    private fun startSwaying() {
        val image = petImage ?: return
        swayAnimator = ObjectAnimator.ofFloat(image, View.TRANSLATION_X, -dp(3).toFloat(), dp(3).toFloat()).apply {
            duration = 2_800
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = AccelerateDecelerateInterpolator()
            start()
        }
    }

    private fun walkALittle() {
        val layoutParams = params ?: return
        if (walking || carrying || sleeping) return
        val direction = if (Random.nextBoolean()) 1 else -1
        val toX = clampX(layoutParams.x + dp(Random.nextInt(50, 110)) * direction)
        movePetTo(toX, 1_700, carry = false) {
            setSprite(R.drawable.pet_idle, State.IDLE)
        }
    }

    /** Walks the pet horizontally with step bobbing and direction flip. */
    private fun movePetTo(toX: Int, durationMs: Long, carry: Boolean, onDone: () -> Unit) {
        val root = overlayView ?: return
        val layoutParams = params ?: return
        val image = petImage ?: return
        walking = true
        setSprite(
            if (carry) R.drawable.pet_carry else R.drawable.pet_walk,
            if (carry) State.CARRY else State.WALK
        )
        val fromX = layoutParams.x
        image.scaleX = if (toX >= fromX) 1f else -1f
        bobAnimator?.pause()
        swayAnimator?.pause()
        val steps = (durationMs / 320).coerceAtLeast(2)
        moveAnimator?.cancel()
        moveAnimator = ValueAnimator.ofInt(fromX, toX).apply {
            duration = durationMs
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener { animation ->
                layoutParams.x = animation.animatedValue as Int
                val fraction = animation.animatedFraction
                image.translationY =
                    (-abs(sin(fraction * Math.PI * steps)) * dp(8)).toFloat()
                runCatching { windowManager.updateViewLayout(root, layoutParams) }
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    walking = false
                    image.scaleX = 1f
                    image.translationY = 0f
                    bobAnimator?.resume()
                    swayAnimator?.resume()
                    onDone()
                }

                override fun onAnimationCancel(animation: Animator) {
                    walking = false
                    image.scaleX = 1f
                    image.translationY = 0f
                    bobAnimator?.resume()
                    swayAnimator?.resume()
                }
            })
            start()
        }
    }

    private fun cancelMovement() {
        moveAnimator?.cancel()
        moveAnimator = null
        walking = false
        if (carrying) {
            carrying = false
            carriedIcon?.visibility = View.GONE
            carriedPackage = null
            setSprite(R.drawable.pet_surprised, State.SURPRISED, 1_600)
            showBubble("哎呀，先放下啦", 1_800)
        } else if (!sleeping) {
            setSprite(R.drawable.pet_idle, State.IDLE)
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
        val layoutParams = params ?: return
        val app = pickRandomApp()
        if (app == null) {
            setSprite(R.drawable.pet_surprised, State.SURPRISED, 1_800)
            showBubble("咦，没有找到可以抱的软件呢", 2_600)
            return
        }
        val (pkg, label, icon) = app
        carrying = true
        carriedPackage = pkg
        danceToken++
        carriedIcon?.setImageDrawable(icon)
        carriedIcon?.visibility = View.VISIBLE
        showEmotion("★", Color.rgb(240, 180, 60), 2_400)
        showBubble("嘿咻嘿咻，把「$label」抱走啦！", 3_600, R.raw.voice_carry)

        val screenWidth = resources.displayMetrics.widthPixels
        val targetX = if (layoutParams.x < screenWidth / 2) clampX(screenWidth) else 0
        handler.postDelayed({
            if (!carrying) return@postDelayed
            movePetTo(targetX, 4_200, carry = true) {
                if (carrying) putDownApp(label)
            }
        }, 700)
    }

    private fun putDownApp(label: String) {
        carrying = false
        val pkg = carriedPackage
        carriedIcon?.visibility = View.GONE
        carriedPackage = null
        setSprite(R.drawable.pet_happy, State.HAPPY, 2_200)
        showEmotion("♥", Color.rgb(240, 120, 160), 2_200)
        showBubble("呼，轻轻放好啦！点图标就能打开「$label」哦", 3_600, R.raw.voice_putdown)
        if (pkg != null) showDroppedIcon(pkg)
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
        droppedPackage = pkg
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
        droppedPackage = null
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

    private fun fallAsleep() {
        if (sleeping) return
        if (carrying || walking) cancelMovement()
        sleeping = true
        danceToken++
        setSprite(R.drawable.pet_sleepy, State.SLEEPY)
        showEmotion("Zzz", Color.rgb(120, 150, 200), 4_000)
        showBubble("好困呀，先眯一会儿～", 4_000, R.raw.voice_sleepy)
    }

    private fun wakeUp() {
        if (!sleeping) return
        sleeping = false
        setSprite(R.drawable.pet_idle, State.IDLE)
    }

    private fun setSprite(resId: Int, newState: State, revertAfterMs: Long = 0) {
        revertRunnable?.let { handler.removeCallbacks(it) }
        revertRunnable = null
        state = newState
        petImage?.setImageResource(resId)
        if (revertAfterMs > 0) {
            val runnable = Runnable {
                if (state == newState && !sleeping && !carrying && !walking) {
                    state = State.IDLE
                    petImage?.setImageResource(R.drawable.pet_idle)
                }
            }
            revertRunnable = runnable
            handler.postDelayed(runnable, revertAfterMs)
        }
    }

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
        return y.coerceIn(0, (height - dp(200)).coerceAtLeast(0))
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
        const val PREFS_NAME = "blue_whale_pet"
        const val KEY_PET_SIZE_DP = "pet_size_dp"
        const val KEY_VOICE_ENABLED = "voice_enabled"
        const val KEY_NAME_LABEL_ENABLED = "name_label_enabled"
        const val DEFAULT_SIZE_DP = 140
        private const val CHANNEL_ID = "blue_whale_pet"
        private const val NOTIFICATION_ID = 2001
    }
}
