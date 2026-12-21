package com.atothei.roadhouse.overlay

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import kotlin.math.abs

/**
 * First-launch tutorial (v15). Tap/swipe through, big touch targets.
 * Shown once when Prefs tutorial_seen is absent; restartable anytime
 * from Settings. Finishing or skipping marks it seen.
 */
class TutorialActivity : AppCompatActivity() {

    private data class Step(
        val title: String,
        val body: String,
        val actionLabel: String? = null,
        val action: (() -> Unit)? = null
    )

    private lateinit var titleView: TextView
    private lateinit var bodyView: TextView
    private lateinit var dotsView: TextView
    private lateinit var actionButton: Button
    private lateinit var floorInput: EditText
    private lateinit var backButton: Button
    private lateinit var nextButton: Button
    private var index = 0
    private var touchX = 0f

    private val permLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { }

    private val steps: List<Step> by lazy {
        listOf(
            Step(
                "Welcome to RoadHouse Overlay",
                "Your hands-free co-pilot for Spark, DoorDash, and Instacart.\n\n" +
                    "It reads offer screens, speaks the real pay math out loud, and gives a TAKE or SKIP verdict against your $/mile floor — so you never do math while driving.\n\n" +
                    "It never accepts or declines an offer for you. That tap is always yours."
            ),
            Step(
                "Permissions",
                "Overlay needs a few permissions to work:\n\n" +
                    "• Draw over other apps — shows the floating bubble\n" +
                    "• Accessibility — reads offer screens (read-only, never clicks)\n" +
                    "• Microphone — voice commands\n" +
                    "• Location — miles to your saved stores\n" +
                    "• Notifications — keeps the overlay alive\n\n" +
                    "Tap below to grant mic, location, and notifications. Overlay and accessibility are on the main screen if you still need them.",
                "Grant mic, location & notifications"
            ) {
                val perms = mutableListOf(
                    Manifest.permission.RECORD_AUDIO,
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                )
                if (Build.VERSION.SDK_INT >= 33) perms.add(Manifest.permission.POST_NOTIFICATIONS)
                permLauncher.launch(perms.toTypedArray())
            },
            Step(
                "Set your $/mile floor",
                "This is your line. Offers at or above it get a TAKE, below it a SKIP.\n\n" +
                    "Many drivers use $1.50–$2.00 a mile. You can change it anytime in Settings.\n\n" +
                    "Type your floor below, then tap Next to save it."
            ),
            Step(
                "Voice: offline first, Groq backup",
                "Voice commands run on your phone (offline model) — download the model once in Settings so it works in dead zones.\n\n" +
                    "A free Groq API key in Settings acts as backup when the offline model hears nothing usable. Your key stays on your phone."
            ),
            Step(
                "My stores & merchants",
                "In Settings → My stores & merchants, tap \"Find stores & restaurants near me.\" It searches about 15 miles around you — grocery and department stores plus DoorDash merchants like restaurants and fast food.\n\n" +
                    "Tap to save your regulars: Walmarts, Meijer, Aldi, Casey's, Dollar General, your DoorDash spots. Save every chain location you pick up from.\n\n" +
                    "Then Overlay adds your real road miles to that store onto the delivery miles — deadhead counts."
            ),
            Step(
                "The bubble",
                "The chrome CB-mic bubble floats over your delivery apps.\n\n" +
                    "• Tap — talk to it\n" +
                    "• Long-press — check the offer on screen right now\n" +
                    "• Drag to the X — dismiss it\n\n" +
                    "It snaps to the screen edge and remembers where you left it."
            ),
            Step(
                "Offer announcements",
                "When an offer appears, you'll hear something like:\n\n" +
                    "\"Spark offer. Base $20.21, tip $6.62, incentive $5.00. Grand total $31.83. 6.2 miles to store, 14.9 delivery miles, 21.1 total miles, $1.51 a mile on total. Below your $2.00 floor. Skip it.\"\n\n" +
                    "Verdict is always on the grand total over total miles. If the miles read looks wrong, it says \"Miles unclear\" instead of a fake verdict."
            ),
            Step(
                "Talk to it",
                "Try:\n\n" +
                    "• \"Open Facebook\" / \"Open YouTube\" — opens any app, works offline\n" +
                    "• \"Check this offer\"\n" +
                    "• \"Took it\" — logs the delivery\n" +
                    "• \"End of shift summary\" — earnings, mileage, tax tally\n" +
                    "• \"Weather\" / \"Gas near me\" / \"Remind me…\""
            ),
            Step(
                "Earnings",
                "Tap Earnings on the main screen for your numbers — today and this week: gross, miles, cost per mile, profit and margin, all figured from your delivery log on this phone.\n\n" +
                    "The week view has a goal bar: your gross against your weekly goal — $600 unless you change it in Settings. There's a daily goal in Settings too.\n\n" +
                    "Overlay also reads the delivery app's screens to keep those numbers honest: when it sees you accepted an offer, the trip is logged as accepted at the offer value, and when the app shows the trip complete — with final pay, when it shows it — your earnings update to the real number. Offers you only saw never count, and it never taps anything for you."
            ),
            Step(
                "Your data stays yours",
                "Offer log, earnings, and mileage live on your phone — never sent to a backend.\n\n" +
                    "Location is one-shot at offer time to figure store miles, never continuous tracking.\n\n" +
                    "Restart this tutorial anytime: Settings → Restart tutorial.\n\n" +
                    "Built by a driver, for drivers. Good hunting."
            )
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (20 * resources.displayMetrics.density).toInt()

        titleView = TextView(this).apply {
            textSize = 26f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        bodyView = TextView(this).apply {
            textSize = 18f
            setPadding(0, pad / 2, 0, 0)
            setLineSpacing(0f, 1.25f)
        }
        floorInput = EditText(this).apply {
            hint = "Floor $/mile (e.g. 2.00)"
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or
                android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
            textSize = 20f
            setText(String.format(java.util.Locale.US, "%.2f", Prefs.getFloor(this@TutorialActivity)))
        }
        actionButton = Button(this).apply {
            textSize = 18f
            minHeight = (56 * resources.displayMetrics.density).toInt()
            setOnClickListener { steps[index].action?.invoke() }
        }
        dotsView = TextView(this).apply {
            textSize = 20f
            gravity = Gravity.CENTER
        }
        backButton = Button(this).apply {
            text = "Back"
            textSize = 18f
            minHeight = (56 * resources.displayMetrics.density).toInt()
            setOnClickListener { if (index > 0) { index--; render() } }
        }
        nextButton = Button(this).apply {
            textSize = 18f
            minHeight = (56 * resources.displayMetrics.density).toInt()
            setOnClickListener { advance() }
        }
        val skipButton = Button(this).apply {
            text = "Skip tutorial"
            textSize = 16f
            setOnClickListener { finishTutorial() }
        }

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
            addView(titleView)
            addView(bodyView)
            addView(floorInput, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = pad })
            addView(actionButton, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = pad })
        }
        val scroll = ScrollView(this).apply {
            addView(content)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }
        val nav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(pad, pad / 2, pad, pad / 2)
            addView(backButton, LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(nextButton, LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = pad / 2 })
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(scroll)
            addView(dotsView)
            addView(nav)
            addView(skipButton)
        }
        setContentView(root)
        render()
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        when (ev.action) {
            MotionEvent.ACTION_DOWN -> touchX = ev.x
            MotionEvent.ACTION_UP -> {
                val dx = ev.x - touchX
                if (abs(dx) > 120) {
                    if (dx < 0 && index < steps.lastIndex) { saveFloorIfOnStep(); index++; render() }
                    else if (dx > 0 && index > 0) { index--; render() }
                }
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    private fun saveFloorIfOnStep() {
        if (index == 2) {
            val v = floorInput.text.toString().toDoubleOrNull()
            if (v != null && v > 0) {
                Prefs.setFloor(this, v)
                Toast.makeText(this, "Floor set to $${String.format(java.util.Locale.US, "%.2f", v)}/mile", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun advance() {
        saveFloorIfOnStep()
        if (index < steps.lastIndex) {
            index++
            render()
        } else {
            finishTutorial()
        }
    }

    private fun finishTutorial() {
        Prefs.setTutorialSeen(this, true)
        finish()
    }

    private fun render() {
        val step = steps[index]
        titleView.text = step.title
        bodyView.text = step.body
        floorInput.visibility = if (index == 2) android.view.View.VISIBLE else android.view.View.GONE
        if (step.actionLabel != null) {
            actionButton.text = step.actionLabel
            actionButton.visibility = android.view.View.VISIBLE
        } else {
            actionButton.visibility = android.view.View.GONE
        }
        dotsView.text = steps.indices.joinToString(" ") { if (it == index) "●" else "○" }
        backButton.isEnabled = index > 0
        nextButton.text = if (index == steps.lastIndex) "Finish" else "Next"
    }
}
