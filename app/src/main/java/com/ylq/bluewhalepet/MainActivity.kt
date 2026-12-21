package com.ylq.bluewhalepet

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private lateinit var statusText: TextView
    private lateinit var sizeText: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val prefs = getSharedPreferences(PetService.PREFS_NAME, MODE_PRIVATE)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(28), dp(24), dp(32))
            setBackgroundColor(Color.rgb(234, 244, 255))
        }

        root.addView(TextView(this).apply {
            text = "蓝鲸桌宠"
            textSize = 30f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(35, 63, 105))
            gravity = Gravity.CENTER
        })

        root.addView(TextView(this).apply {
            text = "把她放到手机屏幕上陪你吧"
            textSize = 16f
            setTextColor(Color.rgb(92, 116, 145))
            gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, dp(8))
        })

        root.addView(ImageView(this).apply {
            setImageResource(R.drawable.pet)
            adjustViewBounds = true
            contentDescription = "蓝发鲸鱼女仆桌宠"
        }, LinearLayout.LayoutParams(dp(240), dp(250)))

        statusText = TextView(this).apply {
            textSize = 15f
            setTextColor(Color.rgb(35, 63, 105))
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = roundedBackground(Color.WHITE, Color.rgb(170, 205, 240))
        }
        root.addView(statusText, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(8)
            bottomMargin = dp(16)
        })

        root.addView(primaryButton("1. 允许悬浮窗") { requestOverlayPermission() })
        root.addView(primaryButton("2. 启动桌宠") { startPet() })
        root.addView(secondaryButton("关闭桌宠") {
            stopService(Intent(this, PetService::class.java))
            Toast.makeText(this, "桌宠先休息啦", Toast.LENGTH_SHORT).show()
        })

        sizeText = TextView(this).apply {
            textSize = 16f
            setTextColor(Color.rgb(35, 63, 105))
            setPadding(0, dp(22), 0, dp(4))
        }
        root.addView(sizeText)

        val currentSize = prefs.getInt(PetService.KEY_PET_SIZE_DP, PetService.DEFAULT_SIZE_DP)
        updateSizeText(currentSize)
        root.addView(SeekBar(this).apply {
            max = 140
            progress = currentSize - 90
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    val size = progress + 90
                    updateSizeText(size)
                    prefs.edit().putInt(PetService.KEY_PET_SIZE_DP, size).apply()
                }

                override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                    Toast.makeText(
                        this@MainActivity,
                        "大小已保存，重新启动桌宠后生效",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            })
        }, LinearLayout.LayoutParams(-1, -2))

        root.addView(TextView(this).apply {
            text = "玩法：拖动她可以换位置；点一下会说话；连点两下会转圈；长按会打开这个设置页。放着不管时，她会自己散步、冒泡，久了还会打瞌睡。"
            textSize = 15f
            setTextColor(Color.rgb(92, 116, 145))
            setLineSpacing(0f, 1.25f)
            setPadding(0, dp(20), 0, 0)
        })

        setContentView(ScrollView(this).apply { addView(root) })
    }

    override fun onResume() {
        super.onResume()
        updateStatus()
    }

    private fun updateStatus() {
        statusText.text = if (Settings.canDrawOverlays(this)) {
            "悬浮窗权限已开启，可以启动桌宠啦"
        } else {
            "还没有悬浮窗权限，先点下面的第 1 步"
        }
    }

    private fun updateSizeText(sizeDp: Int) {
        sizeText.text = "桌宠大小：$sizeDp"
    }

    private fun requestOverlayPermission() {
        if (Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "悬浮窗权限已经开启", Toast.LENGTH_SHORT).show()
            return
        }
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:$packageName")
        )
        startActivity(intent)
    }

    private fun startPet() {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "先允许悬浮窗，她才能出现在其他应用上方", Toast.LENGTH_LONG).show()
            requestOverlayPermission()
            return
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1001)
        }
        val intent = Intent(this, PetService::class.java).setAction(PetService.ACTION_START)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }
        Toast.makeText(this, "她来啦，去桌面看看", Toast.LENGTH_SHORT).show()
        moveTaskToBack(true)
    }

    private fun primaryButton(label: String, action: () -> Unit): Button {
        return Button(this).apply {
            text = label
            textSize = 17f
            setTextColor(Color.WHITE)
            background = roundedBackground(Color.rgb(74, 128, 190), Color.rgb(74, 128, 190))
            setOnClickListener { action() }
            layoutParams = LinearLayout.LayoutParams(-1, dp(54)).apply {
                topMargin = dp(6)
                bottomMargin = dp(6)
            }
        }
    }

    private fun secondaryButton(label: String, action: () -> Unit): Button {
        return Button(this).apply {
            text = label
            textSize = 17f
            setTextColor(Color.rgb(35, 63, 105))
            background = roundedBackground(Color.WHITE, Color.rgb(170, 205, 240))
            setOnClickListener { action() }
            layoutParams = LinearLayout.LayoutParams(-1, dp(54)).apply {
                topMargin = dp(6)
                bottomMargin = dp(6)
            }
        }
    }

    private fun roundedBackground(fill: Int, stroke: Int): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(18).toFloat()
            setColor(fill)
            setStroke(dp(1), stroke)
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
