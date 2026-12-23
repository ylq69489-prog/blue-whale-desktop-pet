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
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private lateinit var statusText: TextView
    private lateinit var sizeText: TextView
    private var speechRecognizer: SpeechRecognizer? = null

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
            text = "小肥鱼桌宠"
            textSize = 30f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(35, 63, 105))
            gravity = Gravity.CENTER
        })

        root.addView(TextView(this).apply {
            text = "一只小肥鱼OvO，把她放到屏幕上陪你吧"
            textSize = 16f
            setTextColor(Color.rgb(92, 116, 145))
            gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, dp(8))
        })

        root.addView(ImageView(this).apply {
            setImageResource(R.drawable.pet)
            adjustViewBounds = true
            contentDescription = "小肥鱼桌宠"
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
        root.addView(primaryButton("2. 启动桌宠") { startPet(PetService.ACTION_START) })
        root.addView(primaryButton("让她抱走一个软件") { startPet(PetService.ACTION_CARRY) })
        root.addView(primaryButton("开始知识抢答") {
            startActivity(Intent(this, QuizActivity::class.java))
        })
        root.addView(secondaryButton("语音叫她") { startVoiceCommand() })
        root.addView(secondaryButton("关闭桌宠") {
            stopService(Intent(this, PetService::class.java))
            Toast.makeText(this, "桌宠先休息啦", Toast.LENGTH_SHORT).show()
        })

        root.addView(Switch(this).apply {
            text = "可爱女声（她说话时会出声）"
            textSize = 16f
            setTextColor(Color.rgb(35, 63, 105))
            isChecked = prefs.getBoolean(PetService.KEY_VOICE_ENABLED, true)
            setPadding(0, dp(18), 0, dp(6))
            setOnCheckedChangeListener { _, checked ->
                prefs.edit().putBoolean(PetService.KEY_VOICE_ENABLED, checked).apply()
                refreshPetSettings()
                Toast.makeText(
                    this@MainActivity,
                    if (checked) "可爱女声已开启" else "可爱女声已关闭",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }, LinearLayout.LayoutParams(-1, -2))

        val nameSwitch = Switch(this).apply {
            text = "显示名字牌"
            textSize = 16f
            setTextColor(Color.rgb(35, 63, 105))
            isChecked = prefs.getBoolean(PetService.KEY_NAME_LABEL_ENABLED, true)
            setPadding(0, dp(6), 0, dp(6))
        }
        root.addView(nameSwitch, LinearLayout.LayoutParams(-1, -2))

        val nameInput = EditText(this).apply {
            hint = "给她起个名字"
            setText(prefs.getString(PetService.KEY_PET_NAME, PetService.DEFAULT_PET_NAME))
            setSelection(text.length)
            textSize = 16f
            setTextColor(Color.rgb(35, 63, 105))
            setHintTextColor(Color.rgb(150, 170, 195))
            background = roundedBackground(Color.WHITE, Color.rgb(170, 205, 240))
            setPadding(dp(14), dp(10), dp(14), dp(10))
            maxLines = 1
        }
        root.addView(nameInput, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(4)
            bottomMargin = dp(4)
        })

        root.addView(primaryButton("保存名字") {
            val name = nameInput.text.toString().trim()
            prefs.edit()
                .putString(PetService.KEY_PET_NAME, name)
                .putBoolean(PetService.KEY_NAME_LABEL_ENABLED, name.isNotEmpty())
                .apply()
            nameSwitch.isChecked = name.isNotEmpty()
            refreshPetSettings()
            Toast.makeText(
                this,
                if (name.isEmpty()) "名字已取消，名字牌不显示啦" else "名字改好啦：$name",
                Toast.LENGTH_SHORT
            ).show()
        })
        root.addView(secondaryButton("取消名字（不显示）") {
            nameInput.setText("")
            prefs.edit()
                .putString(PetService.KEY_PET_NAME, "")
                .putBoolean(PetService.KEY_NAME_LABEL_ENABLED, false)
                .apply()
            nameSwitch.isChecked = false
            refreshPetSettings()
            Toast.makeText(this, "名字牌已取消显示", Toast.LENGTH_SHORT).show()
        })

        nameSwitch.setOnCheckedChangeListener { _, checked ->
            prefs.edit().putBoolean(PetService.KEY_NAME_LABEL_ENABLED, checked).apply()
            refreshPetSettings()
            Toast.makeText(
                this@MainActivity,
                if (checked) "名字牌已显示" else "名字牌已隐藏",
                Toast.LENGTH_SHORT
            ).show()
        }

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
            text = "玩法：她会持续眨眼呼吸，时不时伸懒腰、抱尾巴、比心、思考、鞠躬、害羞偷看，走路和跳舞都是逐帧动画。名字可以在上面修改或取消显示，保存后立刻生效。拖动她可以换位置；点一下她会开心说话，戳太多次会生气；连点两下跳舞；长按打开设置。她还会自己抱走一个软件的图标跑到屏幕另一边放下，点那个图标就能打开对应软件。点「语音叫她」后可以说：小肥鱼、跳舞、睡觉、抢答、抱走软件。"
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

    override fun onDestroy() {
        speechRecognizer?.destroy()
        speechRecognizer = null
        super.onDestroy()
    }

    /** Applies name/voice settings to the running overlay without restarting it. */
    private fun refreshPetSettings() {
        if (!PetService.isRunning) return
        val intent = Intent(this, PetService::class.java)
            .setAction(PetService.ACTION_REFRESH_SETTINGS)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(intent)
            } else {
                startService(intent)
            }
        }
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

    private fun startPet(action: String) {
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
        val intent = Intent(this, PetService::class.java).setAction(action)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }
        Toast.makeText(this, "她来啦，去桌面看看", Toast.LENGTH_SHORT).show()
        moveTaskToBack(true)
    }

    private fun startVoiceCommand() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1002)
            Toast.makeText(this, "允许录音后，再点一次「语音叫她」", Toast.LENGTH_LONG).show()
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            Toast.makeText(this, "这台手机没有可用的语音识别服务", Toast.LENGTH_LONG).show()
            return
        }
        speechRecognizer?.destroy()
        val recognizer = SpeechRecognizer.createSpeechRecognizer(this)
        speechRecognizer = recognizer
        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                Toast.makeText(
                    this@MainActivity,
                    "我在听，说：小肥鱼 / 跳舞 / 睡觉 / 抢答 / 抱走软件",
                    Toast.LENGTH_LONG
                ).show()
            }

            override fun onResults(results: Bundle?) {
                val heard = results
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                    .orEmpty()
                handleVoiceCommand(heard)
            }

            override fun onError(error: Int) {
                Toast.makeText(this@MainActivity, "没听清，再试一次吧", Toast.LENGTH_SHORT).show()
            }

            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() = Unit
            override fun onPartialResults(partialResults: Bundle?) = Unit
            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
            )
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "zh-CN")
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
        }
        runCatching { recognizer.startListening(intent) }
            .onFailure {
                Toast.makeText(this, "语音识别启动失败，再试一次吧", Toast.LENGTH_SHORT).show()
            }
    }

    private fun handleVoiceCommand(heard: String) {
        when {
            heard.contains("抢答") || heard.contains("答题") || heard.contains("知识") -> {
                Toast.makeText(this, "好，开始知识抢答！", Toast.LENGTH_SHORT).show()
                startActivity(Intent(this, QuizActivity::class.java))
            }
            heard.contains("抱走") || heard.contains("软件") || heard.contains("抱") -> {
                startPet(PetService.ACTION_CARRY)
            }
            heard.contains("跳舞") || heard.contains("转圈") || heard.contains("舞蹈") -> {
                startPet(PetService.ACTION_DANCE)
            }
            heard.contains("睡觉") || heard.contains("休息") || heard.contains("晚安") -> {
                startPet(PetService.ACTION_SLEEP)
            }
            heard.contains("小肥鱼") || heard.contains("肥鱼") || heard.contains("过来") -> {
                startPet(PetService.ACTION_GREET)
            }
            heard.isBlank() -> {
                Toast.makeText(this, "没听清，再试一次吧", Toast.LENGTH_SHORT).show()
            }
            else -> {
                Toast.makeText(this, "听到「$heard」，她还不懂这个指令", Toast.LENGTH_LONG).show()
                startPet(PetService.ACTION_GREET)
            }
        }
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
