package com.atothei.roadhouse.overlay

import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import org.json.JSONArray
import org.json.JSONObject

/**
 * Foreground service that owns the floating mic button and the answer card.
 * - Tap the button: start a voice listening session.
 * - Long-press the button: instant offer check, no talking needed.
 * - Drag the button: move it; it snaps to the nearest edge and the
 *   spot is remembered. Drag it onto the X that appears at the bottom
 *   to remove the overlay (relaunch from the app to bring it back).
 * The answer card is a WebView (file:///android_asset/overlay.html) with the
 * RoadHouse JS bridge; it is focusable while shown so its buttons work, and
 * non-focusable while hidden so the delivery app underneath stays usable.
 */
class OverlayService : Service(), VoiceManager.Listener, VoiceCommandHandler.Output {

    companion object {
        const val ACTION_START = "com.atothei.roadhouse.overlay.groq.START"
        const val ACTION_STOP = "com.atothei.roadhouse.overlay.groq.STOP"
        private const val CHANNEL_ID = "roadhouse_overlay_groq"
        private const val NOTIF_ID = 1001

        @Volatile
        var isRunning = false
            private set

        fun start(context: android.content.Context) {
            val intent = Intent(context, OverlayService::class.java).setAction(ACTION_START)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: android.content.Context) {
            context.stopService(Intent(context, OverlayService::class.java))
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private lateinit var windowManager: WindowManager
    private var buttonView: View? = null
    private var buttonParams: WindowManager.LayoutParams? = null
    private var cardView: WebView? = null
    private var cardParams: WindowManager.LayoutParams? = null
    private var cardReady = false
    private var removeTargetView: View? = null
    private var bubblePulse: ObjectAnimator? = null
    private var pendingCard: Triple<String, String, List<String>>? = null
    private lateinit var voice: VoiceManager
    private lateinit var commands: VoiceCommandHandler

    override fun onBind(intent: Intent?): android.os.IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        voice = VoiceManager(this).also {
            it.listener = this
            it.initTts()
        }
        commands = VoiceCommandHandler(this).also { it.output = this }
        // Ask questions can cover the driver's own logged data, not just
        // the current screen (v1.0.19): GroqClient pulls this digest when
        // a question is asked. Computed on-device; see DriverDataDigest.
        GroqClient.dataContextProvider = { DriverDataDigest.forAsk(this) }
        // Opt-in "speak new offers" watch: the accessibility service calls
        // back here when a fresh offer appears; we speak it (local math
        // only — never a model call) and remember the check so "took it"
        // works hands-free. An offer always wins over a conversation:
        // chatting pauses and the offer is spoken instead.
        ScreenReaderService.onNewOffer = { spoken, record ->
            mainHandler.post {
                commands.pauseConversation()
                speak(spoken)
                commands.noteCheckedOffer(record)
            }
        }
        // Arrival notes: when the delivery app shows arrival at an address
        // with stored notes, speak them (explicit notes only).
        ScreenReaderService.onArrivalNotes = { message ->
            mainHandler.post { speak(message) }
        }
        // Take-me-home arrival: offer the end-of-shift summary, never end it.
        ScreenReaderService.onHomeArrival = {
            mainHandler.post { commands.offerShiftSummary() }
        }
        // Accept-tap auto-logging: when the driver taps Accept on a fresh
        // checked offer, the delivery is logged; say so once.
        ScreenReaderService.onAcceptTapLogged = { message ->
            mainHandler.post {
                speak(message)
                showCard("Delivery logged", message, listOf("hide"))
            }
        }
        // Trip detection: an acceptance or completion read from the
        // delivery app's screen was logged; say so once.
        ScreenReaderService.onTripDetected = { message ->
            mainHandler.post {
                speak(message)
                showCard("Trip update", message, listOf("hide"))
            }
        }
        ScreenReaderService.setSpeakOffers(Prefs.isSpeakNewOffers(this))
        ScreenReaderService.setAcceptTapLogging(Prefs.isAcceptTapLogging(this))
        createNotificationChannel()
        startForeground(NOTIF_ID, buildNotification())
        addFloatingButton()
        isRunning = true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        ScreenReaderService.onNewOffer = null
        ScreenReaderService.onArrivalNotes = null
        ScreenReaderService.onHomeArrival = null
        ScreenReaderService.onAcceptTapLogged = null
        ScreenReaderService.onTripDetected = null
        ScreenReaderService.setSpeakOffers(false)
        ScreenReaderService.setAcceptTapLogging(false)
        bubblePulse?.cancel()
        bubblePulse = null
        removeViews()
        voice.destroy()
        isRunning = false
    }

    // ---- foreground notification ----

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "RoadHouse Overlay Groq",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Keeps the RoadHouse Overlay Groq button alive while you drive."
            }
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager)
                .createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("RoadHouse Overlay Groq is on")
            .setContentText("Tap the mic button over any app to talk to RoadHouse.")
            .setSmallIcon(R.drawable.ic_mic)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .build()
    }

    // ---- floating button ----

    private fun buttonSizePx(): Int {
        val dp = when (Prefs.getOverlaySize(this)) {
            "small" -> 56
            "large" -> 88
            else -> 72
        }
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, dp.toFloat(), resources.displayMetrics
        ).toInt()
    }

    private fun addFloatingButton() {
        val size = buttonSizePx()
        val button = ImageButton(this).apply {
            // Chrome CB mic badge (Jeramy's pick, Option 12): the PNG is
            // already a circular badge, so no amber disc behind it.
            setImageResource(R.drawable.ic_bubble_cb)
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(0, 0, 0, 0)
            background = null
            contentDescription = getString(R.string.overlay_button_description)
            setOnClickListener { onMicTapped() }
            setOnLongClickListener {
                commands.handle("check this offer")
                true
            }
        }
        val params = WindowManager.LayoutParams(
            size, size,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            val savedX = Prefs.getBubbleX(this@OverlayService)
            val savedY = Prefs.getBubbleY(this@OverlayService)
            if (savedX >= 0 && savedY >= 0) {
                val (sx, sy) = BubbleDragLogic.snap(
                    savedX, savedY, size,
                    resources.displayMetrics.widthPixels,
                    resources.displayMetrics.heightPixels
                )
                x = sx; y = sy
            } else {
                x = resources.displayMetrics.widthPixels - size - 32
                y = resources.displayMetrics.heightPixels / 3
            }
        }
        makeDraggable(button, params)
        buttonView = button
        buttonParams = params
        windowManager.addView(button, params)
    }

    /**
     * Drag to move; a tap (under the movement threshold) still fires the
     * click, and a stationary long-press still runs the offer check.
     * While dragging, an X remove target shows at bottom center:
     * release over it to stop the overlay; release anywhere else and
     * the bubble snaps to the nearest edge and saves its spot.
     * The touch listener must return false on ACTION_UP for a tap, or
     * the View never sees the UP and performClick() never runs. UP is
     * consumed only after a real drag, so dragging never fires a
     * click; a drag also cancels any pending long-press.
     */
    private fun makeDraggable(view: View, params: WindowManager.LayoutParams) {
        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var moved = false
        view.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    startX = params.x
                    startY = params.y
                    moved = false
                    false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - downX).toInt()
                    val dy = (event.rawY - downY).toInt()
                    if (!moved && BubbleDragLogic.isDrag(dx, dy)) {
                        moved = true
                        view.cancelLongPress()
                        showRemoveTarget()
                    }
                    if (moved) {
                        params.x = startX + dx
                        params.y = startY + dy
                        windowManager.updateViewLayout(view, params)
                        updateRemoveTargetHighlight(params)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (moved) {
                        val dismiss = isBubbleOverRemoveTarget(params)
                        hideRemoveTarget()
                        if (dismiss) dismissOverlay() else snapBubble(view, params)
                    }
                    // Consume UP only after a drag (suppresses the click);
                    // on a tap let it through so performClick() fires.
                    moved
                }
                MotionEvent.ACTION_CANCEL -> {
                    if (moved) {
                        hideRemoveTarget()
                        snapBubble(view, params)
                    }
                    moved
                }
                else -> false
            }
        }
    }

    private fun removeTargetSizePx(): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, 72f, resources.displayMetrics
    ).toInt()

    private fun removeTargetCenter(): Pair<Float, Float> {
        val dm = resources.displayMetrics
        val margin = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, 48f, dm
        )
        return dm.widthPixels / 2f to (dm.heightPixels - margin - removeTargetSizePx() / 2f)
    }

    private fun showRemoveTarget() {
        if (removeTargetView != null) return
        val size = removeTargetSizePx()
        val target = ImageView(this).apply {
            setImageResource(R.drawable.ic_close)
            setBackgroundResource(R.drawable.bg_remove_target)
            val pad = size / 5
            setPadding(pad, pad, pad, pad)
            contentDescription = "Remove overlay"
        }
        val margin = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, 48f, resources.displayMetrics
        ).toInt()
        val params = WindowManager.LayoutParams(
            size, size,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = margin
        }
        removeTargetView = target
        try {
            windowManager.addView(target, params)
        } catch (e: Exception) {
            removeTargetView = null
        }
    }

    private fun hideRemoveTarget() {
        try {
            removeTargetView?.let { windowManager.removeView(it) }
        } catch (e: Exception) {
        }
        removeTargetView = null
    }

    private fun isBubbleOverRemoveTarget(params: WindowManager.LayoutParams): Boolean {
        val (tx, ty) = removeTargetCenter()
        return BubbleDragLogic.isOverRemoveTarget(
            params.x + params.width / 2f, params.y + params.height / 2f, params.width,
            tx, ty, removeTargetSizePx()
        )
    }

    private fun updateRemoveTargetHighlight(params: WindowManager.LayoutParams) {
        val target = removeTargetView ?: return
        val hot = isBubbleOverRemoveTarget(params)
        target.setBackgroundResource(
            if (hot) R.drawable.bg_remove_target_hot else R.drawable.bg_remove_target
        )
        val scale = if (hot) 1.3f else 1f
        target.scaleX = scale
        target.scaleY = scale
    }

    private fun snapBubble(view: View, params: WindowManager.LayoutParams) {
        val dm = resources.displayMetrics
        val (sx, sy) = BubbleDragLogic.snap(
            params.x, params.y, params.width, dm.widthPixels, dm.heightPixels
        )
        params.x = sx
        params.y = sy
        try {
            windowManager.updateViewLayout(view, params)
        } catch (e: Exception) {
        }
        Prefs.setBubblePosition(this, sx, sy)
    }

    /** Dragged onto the X: stop the overlay. Way back: open the app
     *  and tap Start overlay (MainActivity), same as the Stop button. */
    private fun dismissOverlay() {
        Toast.makeText(
            this, "Overlay removed — open RoadHouse Overlay to bring it back",
            Toast.LENGTH_LONG
        ).show()
        speak("Overlay off. Open RoadHouse Overlay to bring it back.")
        // Give the spoken line a moment before the service (and TTS) dies.
        mainHandler.postDelayed({ stopSelf() }, 1400)
    }

    /** Listening feedback on the bubble itself: gentle scale pulse. */
    private fun setBubbleListening(listening: Boolean) {
        val button = buttonView ?: return
        bubblePulse?.cancel()
        bubblePulse = null
        if (listening) {
            bubblePulse = ObjectAnimator.ofPropertyValuesHolder(
                button,
                PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, 1.12f),
                PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, 1.12f)
            ).apply {
                duration = 550
                repeatMode = ValueAnimator.REVERSE
                repeatCount = ValueAnimator.INFINITE
                start()
            }
        } else {
            button.scaleX = 1f
            button.scaleY = 1f
        }
    }

    private fun onMicTapped() {
        if (voice.isListening) {
            voice.stopListening()
            setBubbleListening(false)
            return
        }
        startListening()
    }

    // ---- answer card (WebView) ----

    private fun ensureCard() {
        if (cardView != null) return
        val web = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.cacheMode = WebSettings.LOAD_NO_CACHE
            setBackgroundColor(0x00000000)
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    cardReady = true
                    pendingCard?.let {
                        pendingCard = null
                        deliverCard(it)
                    }
                }
            }
            webChromeClient = WebChromeClient()
            addJavascriptInterface(AgentBridge(this@OverlayService), "RoadHouse")
            loadUrl("file:///android_asset/overlay.html")
        }
        val height = (resources.displayMetrics.heightPixels * 0.45).toInt()
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, height,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.BOTTOM }
        cardView = web
        cardParams = params
    }

    private fun deliverCard(card: Triple<String, String, List<String>>) {
        val web = cardView ?: return
        val (title, body, actions) = card
        val js = "showCard(" +
            JSONObject.quote(title) + ", " +
            JSONObject.quote(body) + ", " +
            JSONArray(actions).toString() + ")"
        web.evaluateJavascript(js, null)
    }

    override fun showCard(title: String, body: String, actions: List<String>) {
        mainHandler.post {
            ensureCard()
            val web = cardView ?: return@post
            val params = cardParams ?: return@post
            if (web.parent == null) windowManager.addView(web, params)
            web.visibility = View.VISIBLE
            // Focusable while shown so the card's buttons receive taps.
            params.flags = params.flags and
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
            windowManager.updateViewLayout(web, params)
            val payload = Triple(title, body, actions)
            if (cardReady) deliverCard(payload) else pendingCard = payload
        }
    }

    override fun hideCard() {
        mainHandler.post {
            val web = cardView ?: return@post
            val params = cardParams ?: return@post
            web.visibility = View.GONE
            params.flags = params.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            try {
                windowManager.updateViewLayout(web, params)
            } catch (e: Exception) {
                // Card was already removed; nothing to do.
            }
        }
    }

    /**
     * "Reading…" state: shown the moment a screen read starts, so the
     * card never sits on the previous answer looking current while the
     * fresh read is in flight. The real answer replaces it as soon as
     * the read (and any Groq call) returns.
     */
    override fun showReading() {
        showCard("Reading…", "Reading the screen…", listOf("hide"))
    }

    private fun removeViews() {
        hideRemoveTarget()
        try {
            buttonView?.let { windowManager.removeView(it) }
        } catch (e: Exception) {
        }
        try {
            cardView?.let { windowManager.removeView(it) }
        } catch (e: Exception) {
        }
        buttonView = null
        cardView = null
    }

    // ---- voice (VoiceManager.Listener) ----

    fun startListening() {
        startListening(showListeningCard = true)
    }

    fun startListening(showListeningCard: Boolean) {
        mainHandler.post {
            if (!Prefs.isVoiceEnabled(this)) {
                showCard(
                    "Voice is off",
                    "Voice answers are off in Settings. Tap Check offer for a silent answer.",
                    listOf("hide")
                )
                return@post
            }
            if (showListeningCard) showCard("Listening…", "Speak your command…", listOf("hide"))
            setBubbleListening(true)
            voice.startListening()
        }
    }

    /**
     * Speak a question, then start listening once the speech finishes, so
     * the recognizer does not hear the tail of our own voice. Used by the
     * guided pre-shift check. With voice off, the question card is the
     * prompt and typed answers work instead.
     */
    override fun speakAndListen(text: String) {
        if (!Prefs.isVoiceEnabled(this)) return
        voice.speak(text) { startListening(showListeningCard = false) }
    }

    override fun onCommand(text: String) {
        mainHandler.post {
            setBubbleListening(false)
            commands.handle(text)
        }
    }

    override fun onPartial(text: String) {
        mainHandler.post {
            cardView?.evaluateJavascript(
                "setListeningText(" + JSONObject.quote(text) + ")", null
            )
        }
    }

    override fun onListenError(message: String) {
        mainHandler.post {
            setBubbleListening(false)
            speak(message)
            showCard("Couldn't hear you", message, listOf("hide"))
        }
    }

    // ---- VoiceCommandHandler.Output ----

    override fun speak(text: String) {
        if (Prefs.isVoiceEnabled(this)) voice.speak(text)
    }

    override fun navigateTo(address: String) {
        mainHandler.post { commands.openMaps(address) }
    }

    // ---- called from the JS bridge ----

    fun askGroqFromCard(question: String) {
        mainHandler.post { commands.handle(question) }
    }

    /** Remember a check the card ran, so "Took it" / "Skipped it" works. */
    fun noteCheckedOffer(record: OfferMemoryRecord) {
        commands.noteCheckedOffer(record)
        commands.maybeShiftStart()
    }

    /** Offer the end-of-shift summary (voice path for take-me-home arrival). */
    fun offerShiftSummaryFromService() {
        mainHandler.post { commands.offerShiftSummary() }
    }

    /** Record took / skipped for the most recent check; returns the message. */
    fun recordOfferOutcome(outcome: OfferOutcome): String {
        return commands.recordOutcomeMessage(outcome)
    }

    /** Ask the weather from a card button (normal command path). */
    fun weatherFromCard() {
        mainHandler.post { commands.handle("what's the weather") }
    }

    fun startPreShift() {
        mainHandler.post { commands.startPreShift() }
    }

    /** Earnings tally JSON for a card button; pure code math, no read needed. */
    fun earningsSummary(range: String): String {
        return commands.earningsSummary(range)
    }

    /** End-of-shift summary JSON for a card button; pure code math, no read needed. */
    fun shiftSummary(): String {
        return commands.shiftSummaryJson()
    }

    fun openSettings() {
        val intent = Intent(this, SettingsActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        startActivity(intent)
    }
}
