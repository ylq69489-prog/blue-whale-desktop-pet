package com.ylq.bluewhalepet

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class QuizActivity : Activity() {

    private lateinit var scoreText: TextView
    private lateinit var questionText: TextView
    private lateinit var bubbleText: TextView
    private lateinit var emotionText: TextView
    private lateinit var optionContainer: LinearLayout
    private lateinit var petImage: ImageView

    private val handler = Handler(Looper.getMainLooper())
    private var voice: PetVoice? = null
    private var voiceEnabled = true

    private var questions: List<QuizQuestion> = emptyList()
    private var index = 0
    private var score = 0
    private var streak = 0
    private var answered = false
    private var finished = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences(PetService.PREFS_NAME, MODE_PRIVATE)
        voiceEnabled = prefs.getBoolean(PetService.KEY_VOICE_ENABLED, true)
        if (voiceEnabled) voice = PetVoice(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(24), dp(24), dp(32))
            setBackgroundColor(Color.rgb(234, 244, 255))
        }

        root.addView(TextView(this).apply {
            text = "小肥鱼知识抢答"
            textSize = 28f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(35, 63, 105))
            gravity = Gravity.CENTER
        })

        scoreText = TextView(this).apply {
            textSize = 17f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(74, 128, 190))
            gravity = Gravity.CENTER
            setPadding(0, dp(10), 0, dp(4))
        }
        root.addView(scoreText)

        emotionText = TextView(this).apply {
            text = "？"
            textSize = 34f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(240, 160, 40))
            gravity = Gravity.CENTER
        }
        root.addView(emotionText)

        petImage = ImageView(this).apply {
            setImageResource(R.drawable.pet)
            adjustViewBounds = true
            contentDescription = "小肥鱼"
        }
        root.addView(petImage, LinearLayout.LayoutParams(dp(190), dp(198)))

        root.addView(TextView(this).apply {
            text = "一只小肥鱼OvO"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(dp(14), dp(5), dp(14), dp(5))
            background = roundedBackground(Color.rgb(74, 128, 190), Color.rgb(74, 128, 190))
        })

        bubbleText = TextView(this).apply {
            textSize = 17f
            setTextColor(Color.rgb(35, 63, 105))
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(12), dp(16), dp(12))
            background = roundedBackground(Color.WHITE, Color.rgb(140, 185, 230))
        }
        root.addView(bubbleText, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(14)
            bottomMargin = dp(10)
        })

        questionText = TextView(this).apply {
            textSize = 21f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(35, 63, 105))
            gravity = Gravity.CENTER
            setLineSpacing(0f, 1.2f)
            setPadding(dp(8), dp(8), dp(8), dp(12))
        }
        root.addView(questionText, LinearLayout.LayoutParams(-1, -2))

        optionContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        root.addView(optionContainer, LinearLayout.LayoutParams(-1, -2))

        root.addView(secondaryButton("重新开始") { startGame() })
        root.addView(secondaryButton("回到设置") { finish() })

        setContentView(ScrollView(this).apply { addView(root) })
        startGame()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        voice?.shutdown()
        voice = null
        super.onDestroy()
    }

    private fun startGame() {
        questions = QuizQuestions.all.shuffled().take(QUESTIONS_PER_GAME)
        index = 0
        score = 0
        streak = 0
        finished = false
        showQuestion(first = true)
    }

    private fun showQuestion(first: Boolean = false) {
        answered = false
        val q = questions[index]
        updateScore()
        emotionText.text = "？"
        emotionText.setTextColor(Color.rgb(240, 160, 40))
        bubbleText.text = if (first) "知识抢答开始啦！" else "下一题来啦！"
        questionText.text = "第 ${index + 1} 题：${q.question}"
        optionContainer.removeAllViews()
        q.options.forEachIndexed { i, option ->
            optionContainer.addView(optionButton("${'A' + i}. $option") { onAnswer(i) })
        }
        petImage.setImageResource(R.drawable.pet_wave)
        bouncePet()
        if (first && voiceEnabled) voice?.play(R.raw.voice_quiz)
    }

    private fun onAnswer(chosen: Int) {
        if (answered || finished) return
        answered = true
        val q = questions[index]
        val correct = chosen == q.correctIndex
        if (correct) {
            streak++
            val gained = 10 + if (streak >= 3) 5 else 0
            score += gained
            emotionText.text = "★ ♥ ★"
            emotionText.setTextColor(Color.rgb(240, 120, 160))
            bubbleText.text = if (streak >= 3) {
                "答对啦！连对 $streak 题，+$gained 分，太厉害了！"
            } else {
                "答对啦！+$gained 分！"
            }
            petImage.setImageResource(R.drawable.pet_happy)
            celebratePet()
        } else {
            streak = 0
            score = (score - 5).coerceAtLeast(0)
            emotionText.text = "！"
            emotionText.setTextColor(Color.rgb(230, 90, 90))
            bubbleText.text = "答错啦，正确答案是 ${'A' + q.correctIndex}. ${q.options[q.correctIndex]}，扣 5 分，下一题加油！"
            petImage.setImageResource(R.drawable.pet_surprised)
            shakePet()
        }
        updateScore()
        if (voiceEnabled) voice?.play(if (correct) R.raw.voice_correct else R.raw.voice_wrong)
        handler.postDelayed({
            index++
            if (index >= questions.size) finishGame() else showQuestion()
        }, 2_200)
    }

    private fun finishGame() {
        finished = true
        val prefs = getSharedPreferences(PetService.PREFS_NAME, MODE_PRIVATE)
        val best = prefs.getInt(KEY_BEST_SCORE, 0)
        val isRecord = score > best
        if (isRecord) prefs.edit().putInt(KEY_BEST_SCORE, score).apply()
        emotionText.text = "★ ♥ ★"
        emotionText.setTextColor(Color.rgb(240, 120, 160))
        questionText.text = "抢答结束！"
        bubbleText.text = "你得了 $score 分！" +
            if (isRecord) " 新纪录，太棒啦！" else " 最高纪录是 $best 分，再来一局挑战一下吧！"
        optionContainer.removeAllViews()
        updateScore()
        petImage.setImageResource(R.drawable.pet_happy)
        celebratePet()
        if (voiceEnabled) voice?.play(R.raw.voice_happy)
    }

    private fun updateScore() {
        val best = getSharedPreferences(PetService.PREFS_NAME, MODE_PRIVATE)
            .getInt(KEY_BEST_SCORE, 0)
        scoreText.text = "得分：$score    连对：$streak    最高纪录：$best"
    }

    private fun bouncePet() {
        petImage.animate().scaleX(1.08f).scaleY(0.92f).setDuration(120)
            .withEndAction {
                petImage.animate().scaleX(1f).scaleY(1f).setDuration(200).start()
            }.start()
    }

    private fun celebratePet() {
        petImage.animate().rotationBy(360f).setDuration(650).start()
        bouncePet()
    }

    private fun shakePet() {
        petImage.animate().rotation(-7f).setDuration(90)
            .withEndAction {
                petImage.animate().rotation(7f).setDuration(90)
                    .withEndAction {
                        petImage.animate().rotation(0f).setDuration(90).start()
                    }.start()
            }.start()
    }

    private fun optionButton(label: String, action: () -> Unit): Button {
        return Button(this).apply {
            text = label
            textSize = 18f
            setTextColor(Color.rgb(35, 63, 105))
            background = roundedBackground(Color.WHITE, Color.rgb(140, 185, 230))
            setOnClickListener { action() }
            layoutParams = LinearLayout.LayoutParams(-1, dp(56)).apply {
                topMargin = dp(6)
                bottomMargin = dp(6)
            }
        }
    }

    private fun secondaryButton(label: String, action: () -> Unit): Button {
        return Button(this).apply {
            text = label
            textSize = 16f
            setTextColor(Color.rgb(74, 128, 190))
            background = roundedBackground(Color.rgb(234, 244, 255), Color.rgb(170, 205, 240))
            setOnClickListener { action() }
            layoutParams = LinearLayout.LayoutParams(-1, dp(50)).apply {
                topMargin = dp(8)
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

    companion object {
        private const val QUESTIONS_PER_GAME = 10
        private const val KEY_BEST_SCORE = "quiz_best_score"
    }
}
