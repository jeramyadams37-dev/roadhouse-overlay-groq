package com.atothei.roadhouse.overlay

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity

/**
 * First-run setup wizard (v20). One step per permission or thing the
 * driver used to have to hunt for in Settings, in the order they hit
 * them: overlay permission, screen reading, microphone, notification
 * access, the Groq key, and the optional stores / cost-per-mile extras.
 * Each step says why in one line, jumps straight to the system screen
 * or prompt that grants it, and re-detects live status on return
 * (SetupChecks). Leaving mid-way is fine — the main screen and Settings
 * keep a "Setup: X of Y done" entry point until every step is resolved
 * (SetupState), and existing users who already granted everything are
 * detected complete and never see any of it.
 *
 * The wizard only opens screens and prompts. It never grants anything
 * itself and never accepts or declines offers — same rule as the rest
 * of the app.
 */
class SetupActivity : AppCompatActivity() {

    private data class StepInfo(
        val title: String,
        val why: String,
        val actionLabel: String
    )

    private lateinit var progressView: TextView
    private lateinit var titleView: TextView
    private lateinit var bodyView: TextView
    private lateinit var statusView: TextView
    private lateinit var keyInput: EditText
    private lateinit var actionButton: Button
    private lateinit var skipButton: Button
    private lateinit var backButton: Button
    private lateinit var nextButton: Button
    private var index = 0
    private var showingComplete = false

    private val micLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            render()
        }

    private fun info(step: SetupStep): StepInfo = when (step) {
        SetupStep.OVERLAY -> StepInfo(
            "Draw over other apps",
            "So the bubble can float over Spark, DoorDash, and Instacart " +
                "while you drive.",
            "Allow overlay permission"
        )
        SetupStep.SCREEN_READING -> StepInfo(
            "Screen reading",
            "So the Overlay can read the offer on your delivery screen " +
                "and do the pay math. It only reads — it never taps or " +
                "clicks anything for you.",
            "Open Accessibility settings"
        )
        SetupStep.MICROPHONE -> StepInfo(
            "Microphone",
            "So you can talk to the Overlay hands-free — \"check this " +
                "offer\", \"took it\", \"end of shift\" — without touching " +
                "the phone.",
            "Allow microphone"
        )
        SetupStep.NOTIFICATIONS -> StepInfo(
            "Notification access",
            "So the Overlay can read your notifications aloud when you " +
                "ask — \"read my notifications\". Optional: the app works " +
                "without it, and nothing is read until you ask.",
            "Open notification settings"
        )
        SetupStep.GROQ_KEY -> StepInfo(
            "Your Groq key",
            "Powers the AI answers (\"Ask about this screen\"). The key " +
                "is free from Groq, lives only on this phone, and is " +
                "stored encrypted — it is never sent anywhere but Groq. " +
                "Get one at console.groq.com, then paste it here. You " +
                "can also skip this and add it later in Settings.",
            "Save key"
        )
        SetupStep.EXTRAS -> StepInfo(
            "Your stores & cost per mile",
            "Saved local stores plus your cost per mile make the miles " +
                "and profit math exact. Both have sensible defaults, so " +
                "this is optional — set them now in Settings, or finish " +
                "later anytime.",
            "Open Settings"
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Prefs.setSetupWizardLaunched(this)

        val pad = (20 * resources.displayMetrics.density).toInt()
        val btnHeight = (56 * resources.displayMetrics.density).toInt()

        progressView = TextView(this).apply { textSize = 16f }
        titleView = TextView(this).apply {
            textSize = 26f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(0, pad / 2, 0, 0)
        }
        bodyView = TextView(this).apply {
            textSize = 18f
            setPadding(0, pad / 2, 0, 0)
            setLineSpacing(0f, 1.25f)
        }
        statusView = TextView(this).apply {
            textSize = 18f
            setPadding(0, pad / 2, 0, 0)
        }
        keyInput = EditText(this).apply {
            hint = "Groq API key (starts with gsk_)"
            inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_VARIATION_PASSWORD
            textSize = 18f
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        }
        actionButton = Button(this).apply {
            textSize = 18f
            minHeight = btnHeight
            setOnClickListener { runStepAction() }
        }
        skipButton = Button(this).apply {
            textSize = 16f
            setOnClickListener { skipCurrentStep() }
        }
        backButton = Button(this).apply {
            text = "Back"
            textSize = 18f
            minHeight = btnHeight
            setOnClickListener { if (index > 0) { index--; render() } }
        }
        nextButton = Button(this).apply {
            textSize = 18f
            minHeight = btnHeight
            setOnClickListener { advance() }
        }
        val laterButton = Button(this).apply {
            text = "Finish later"
            textSize = 16f
            setOnClickListener { finish() }
        }

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
            addView(progressView)
            addView(titleView)
            addView(bodyView)
            addView(statusView)
            addView(keyInput, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = pad })
            addView(actionButton, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = pad })
            addView(skipButton, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = pad / 2 })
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
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f
            ).apply { leftMargin = pad / 2 })
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(scroll)
            addView(nav)
            addView(laterButton)
        }
        setContentView(root)

        // Resume where the driver left off: first unresolved step.
        val detected = SetupChecks.detectedSteps(this)
        val skipped = Prefs.getSetupSkippedSteps(this)
        val next = SetupState.nextStep(detected, skipped)
        index = if (next != null) SetupState.STEPS.indexOf(next) else 0
        render()
    }

    override fun onResume() {
        super.onResume()
        // Returning from a system settings screen: status is re-detected.
        render()
    }

    private fun detected(): Set<SetupStep> = SetupChecks.detectedSteps(this)

    private fun skipped(): Set<SetupStep> = Prefs.getSetupSkippedSteps(this)

    private fun render() {
        val det = detected()
        val skip = skipped()
        if (SetupState.isComplete(det, skip)) {
            renderComplete(det, skip)
            return
        }
        showingComplete = false
        val step = SetupState.STEPS[index]
        val stepInfo = info(step)
        val resolved = SetupState.isResolved(step, det, skip)
        val wasSkipped = step in skip && step !in det

        progressView.text = "Setup — ${SetupState.doneCount(det, skip)} of " +
            "${SetupState.totalCount()} done"
        titleView.text = stepInfo.title
        bodyView.text = stepInfo.why
        statusView.text = when {
            step in det -> "Status: done ✓"
            wasSkipped -> "Status: skipped — you can still do this in Settings"
            else -> "Status: still needed"
        }
        keyInput.visibility = if (step == SetupStep.GROQ_KEY) View.VISIBLE else View.GONE
        if (step == SetupStep.GROQ_KEY && keyInput.text.isBlank()) {
            keyInput.setText(Prefs.getApiKey(this))
        }
        actionButton.text = stepInfo.actionLabel
        skipButton.visibility =
            if (step in SetupState.SKIPPABLE && !resolved) View.VISIBLE else View.GONE
        skipButton.text = when (step) {
            SetupStep.EXTRAS -> "Finish later in Settings"
            SetupStep.GROQ_KEY -> "Skip — add it later in Settings"
            else -> "Skip this step"
        }
        backButton.isEnabled = index > 0
        nextButton.text =
            if (index == SetupState.STEPS.lastIndex) "Finish" else "Next"
    }

    private fun renderComplete(det: Set<SetupStep>, skip: Set<SetupStep>) {
        // The wizard is done for this driver: mark it so the entry
        // points disappear and it never nags again.
        showingComplete = true
        Prefs.setSetupWizardDone(this)
        progressView.text = "Setup — ${SetupState.doneCount(det, skip)} of " +
            "${SetupState.totalCount()} done"
        titleView.text = "Setup complete"
        bodyView.text = "Everything the Overlay needs is in place. " +
            "Start the overlay, switch to your delivery app, and tap " +
            "the mic bubble to talk to it."
        statusView.text = "Status: done ✓"
        keyInput.visibility = View.GONE
        actionButton.text = "Start overlay"
        skipButton.visibility = View.GONE
        backButton.isEnabled = false
        nextButton.text = "Done"
    }

    private fun runStepAction() {
        val det = detected()
        val skip = skipped()
        if (SetupState.isComplete(det, skip)) {
            startOverlayFromWizard()
            return
        }
        when (SetupState.STEPS[index]) {
            SetupStep.OVERLAY -> {
                if (!Settings.canDrawOverlays(this)) {
                    startActivity(
                        Intent(
                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:$packageName")
                        )
                    )
                }
            }
            SetupStep.SCREEN_READING -> {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                Toast.makeText(
                    this,
                    "Find RoadHouse Overlay Groq in the list and turn it on.",
                    Toast.LENGTH_LONG
                ).show()
            }
            SetupStep.MICROPHONE -> {
                val perms = mutableListOf(Manifest.permission.RECORD_AUDIO)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    perms.add(Manifest.permission.POST_NOTIFICATIONS)
                }
                micLauncher.launch(perms.toTypedArray())
            }
            SetupStep.NOTIFICATIONS -> {
                startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                Toast.makeText(
                    this,
                    "Find RoadHouse Overlay Groq in the list and turn it on " +
                        "to hear notifications read aloud.",
                    Toast.LENGTH_LONG
                ).show()
            }
            SetupStep.GROQ_KEY -> {
                val key = keyInput.text.toString().trim()
                if (key.isBlank()) {
                    Toast.makeText(
                        this, "Paste your Groq key first.", Toast.LENGTH_SHORT
                    ).show()
                    return
                }
                // Stored exactly the way Settings stores it today.
                Prefs.setApiKey(this, key)
                Toast.makeText(this, "Key saved.", Toast.LENGTH_SHORT).show()
                render()
            }
            SetupStep.EXTRAS -> {
                startActivity(Intent(this, SettingsActivity::class.java))
            }
        }
    }

    private fun skipCurrentStep() {
        val step = SetupState.STEPS[index]
        if (step !in SetupState.SKIPPABLE) return
        Prefs.setSetupStepSkipped(this, step)
        advance()
    }

    private fun advance() {
        if (showingComplete) {
            finish()
            return
        }
        if (index < SetupState.STEPS.lastIndex) {
            index++
            render()
        } else {
            // Last step but setup still incomplete: leave; the entry
            // points on the main screen and in Settings resume it.
            finish()
        }
    }

    private fun startOverlayFromWizard() {
        if (!Settings.canDrawOverlays(this) ||
            !SetupChecks.isScreenReadingEnabled(this)
        ) {
            Toast.makeText(
                this,
                "Overlay permission and screen reading need to be on first.",
                Toast.LENGTH_LONG
            ).show()
            render()
            return
        }
        OverlayService.start(this)
        Prefs.setOnboardingDone(this)
        Prefs.setSetupWizardDone(this)
        Toast.makeText(
            this,
            "RoadHouse Overlay Groq is on. Switch to your delivery app " +
                "and tap the mic button.",
            Toast.LENGTH_LONG
        ).show()
        finish()
    }
}
