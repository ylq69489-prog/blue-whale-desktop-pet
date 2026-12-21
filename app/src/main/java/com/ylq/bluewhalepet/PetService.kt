package com.ylq.bluewhalepet

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs
import kotlin.random.Random

class PetService : Service() {

    private lateinit var windowManager: WindowManager
    private var overlayView: LinearLayout? = null
    private var petImage: ImageView? = null
    private var bubble: TextView? = null
    private var params: WindowManager.LayoutParams? = null
    private val handler = Handler(Looper.getMainLooper())
    private var bobAnimator: ObjectAnimator? = null
    private var lastInteractionAt = System.currentTimeMillis()
    private var sleeping = false
    private var walking = false

    private val phrases = listOf(
        "主人，今天也要开心哦～",
        "摸摸头，充电完成！",
        "我在看着你工作呢",
        "要不要休息一下？",
        "鲸鱼尾巴摇摇～",
        "你点我啦，好开心！",
        "记得喝水哦",
        "陪你一起加油！"
    )

    private val idlePhrases = listOf(
        "散步散步～",
        "今天的云像棉花糖",
        "偷偷看你一眼",
        "尾巴有点痒痒的",
        "哼哼小曲～"
    )

    private val idleRunnable = object : Runnable {
        override fun run() {
            if (overlayView == null) return
            val idleFor = System.currentTimeMillis() - lastInteractionAt
            if (idleFor > 90_000 && !sleeping) {
                fallAsleep()
            } else if (!sleeping && Random.nextFloat() < 0.55f) {
                showBubble(idlePhrases.random(), 2_800)
                walkALittle()
            }
            handler.postDelayed(this, Random.nextLong(18_000, 32_000))
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        startAsForeground()
        if (overlayView == null) {
            showOverlay()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        bobAnimator?.cancel()
        overlayView?.let { view ->
            runCatching { windowManager.removeView(view) }
        }
        overlayView = null
        super.onDestroy()
    }

    private fun showOverlay() {
        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        val sizeDp = prefs.getInt(KEY_PET_SIZE_DP, DEFAULT_SIZE_DP)
        val sizePx = dp(sizeDp)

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
            maxWidth = dp(190)
        }

        petImage = ImageView(this).apply {
            setImageResource(R.drawable.pet)
            adjustViewBounds = true
            contentDescription = "蓝鲸桌宠"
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
            addView(petImage, LinearLayout.LayoutParams(sizePx, (sizePx * 1.04f).toInt()))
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
        showBubble("我来啦！点点我试试～", 3_200)
        handler.postDelayed(idleRunnable, 18_000)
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
                        moved = true
                        handler.removeCallbacks(longPressRunnable)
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
                            onDoubleTap()
                            lastTapAt = 0L
                        } else {
                            onTap()
                            lastTapAt = now
                        }
                    } else if (moved) {
                        lastInteractionAt = now
                        wakeUp()
                        showBubble("这里也不错～", 1_800)
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun onTap() {
        lastInteractionAt = System.currentTimeMillis()
        wakeUp()
        petImage?.let { image ->
            image.animate()
                .scaleX(1.10f)
                .scaleY(0.90f)
                .setDuration(110)
                .withEndAction {
                    image.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(180)
                        .start()
                }
                .start()
        }
        showBubble(phrases.random() + " ♥", 2_600)
    }

    private fun onDoubleTap() {
        lastInteractionAt = System.currentTimeMillis()
        wakeUp()
        petImage?.let { image ->
            ObjectAnimator.ofFloat(image, View.ROTATION, image.rotation, image.rotation + 360f).apply {
                duration = 650
                interpolator = AccelerateDecelerateInterpolator()
                start()
            }
        }
        showBubble("转圈圈！晕乎乎的～", 2_600)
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

    private fun walkALittle() {
        val root = overlayView ?: return
        val layoutParams = params ?: return
        val image = petImage ?: return
        if (walking || sleeping) return
        walking = true

        val direction = if (Random.nextBoolean()) 1 else -1
        val distance = dp(Random.nextInt(45, 95)) * direction
        val fromX = layoutParams.x
        val toX = clampX(fromX + distance)
        image.scaleX = if (toX >= fromX) 1f else -1f

        val animator = ValueAnimator.ofInt(fromX, toX).apply {
            duration = 1_400
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener { animation ->
                layoutParams.x = animation.animatedValue as Int
                runCatching { windowManager.updateViewLayout(root, layoutParams) }
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    walking = false
                    image.scaleX = 1f
                }
            })
        }
        animator.start()
    }

    private fun fallAsleep() {
        sleeping = true
        petImage?.animate()
            ?.rotation(6f)
            ?.scaleX(0.96f)
            ?.scaleY(0.96f)
            ?.setDuration(500)
            ?.start()
        showBubble("Zzz… 先眯一会儿", 4_000)
    }

    private fun wakeUp() {
        if (!sleeping) return
        sleeping = false
        petImage?.animate()
            ?.rotation(0f)
            ?.scaleX(1f)
            ?.scaleY(1f)
            ?.setDuration(300)
            ?.start()
    }

    private fun showBubble(message: String, durationMs: Long) {
        val view = bubble ?: return
        view.text = message
        view.animate().cancel()
        view.animate().alpha(1f).setDuration(180).start()
        handler.postDelayed({
            view.animate().alpha(0f).setDuration(350).start()
        }, durationMs)
    }

    private fun clampX(x: Int): Int {
        val width = resources.displayMetrics.widthPixels
        return x.coerceIn(0, (width - dp(90)).coerceAtLeast(0))
    }

    private fun clampY(y: Int): Int {
        val height = resources.displayMetrics.heightPixels
        return y.coerceIn(0, (height - dp(150)).coerceAtLeast(0))
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            "蓝鲸桌宠",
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
            .setContentTitle("蓝鲸桌宠正在陪你")
            .setContentText("点这里打开设置，或让她先休息")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .addAction(
                Notification.Action.Builder(
                    android.R.drawable.ic_menu_close_clear_cancel,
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
        const val PREFS_NAME = "blue_whale_pet"
        const val KEY_PET_SIZE_DP = "pet_size_dp"
        const val DEFAULT_SIZE_DP = 140
        private const val CHANNEL_ID = "blue_whale_pet"
        private const val NOTIFICATION_ID = 2001
    }
}
