package com.atothei.roadhouse.overlay

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

/**
 * Minimal Groq REST client — plain HttpURLConnection, no extra dependency.
 * OpenAI-compatible chat completions endpoint:
 * POST https://api.groq.com/openai/v1/chat/completions
 *
 * Model is openai/gpt-oss-120b (Groq's current production flagship on the
 * free tier, verified Nov 2026). NOTE: llama-3.3-70b-versatile — the model
 * most tutorials still show — was shut down for free/developer accounts on
 * Aug 16, 2026; Groq's own deprecations page names openai/gpt-oss-120b as
 * its replacement. Free tier: 30 requests/min, 1,000/day, 8,000 tokens/min,
 * 200,000 tokens/day. No credit card needed; key is free at console.groq.com.
 *
 * The API key comes only from device storage (Prefs); it is never compiled
 * into the app. Screen text is sent to Groq's API only, and only as part
 * of a question the driver asked — it is never stored.
 */
object GroqClient {
    const val MODEL = "openai/gpt-oss-120b"
    private const val ENDPOINT = "https://api.groq.com/openai/v1/chat/completions"

    /**
     * Built-in product knowledge for the screen-ask assistant (v1.0.19).
     * Live testing (Dec 21, 2026) showed the model only described pixels:
     * asked "Would you recommend using RoadHouse and AutoHustle?" it
     * answered "the screen doesn't give any recommendation," and asked
     * about the Overlay it just described the button. This card rides in
     * the system prompt on every ask() so product questions get real
     * answers grounded in these facts — and ONLY these facts plus the
     * screen. Keep it tight: it is prompt context on every request.
     */
    const val KNOWLEDGE_CARD = "KNOWLEDGE CARD - the products on this phone. Answer questions " +
        "about them from this card, even when the screen does not mention them. " +
        "AtotheI is Jeramy Adams's brand: apps built for gig, delivery, rideshare, courier and " +
        "over-the-road drivers. " +
        "RoadHouse (driver community app): a dollars-per-mile check on offers; mileage, earnings " +
        "and tax logging with a Schedule C Tax Engine that compares standard mileage against " +
        "actual expenses and picks the winner; fleet dispatch; private location sharing with " +
        "hazard pins and SOS/check-ins; and a verified mechanic and tow directory - established " +
        "businesses are verified by their website and reviews, individual operators by ID, " +
        "business and insurance checks plus a background check. " +
        "AutoHustle (the garage side): its AI Mechanic turns OBD-II trouble codes into plain " +
        "English with ranked causes, step-by-step repair steps, torque specs, tools, safety " +
        "warnings, parts and labor estimates, and PDF shop tickets; plus vehicle and fleet cost " +
        "tracking. AutoHustle Plus is 10 dollars a month, Pro (the fleet dashboard) is 30 dollars " +
        "a month, and code PLUS1FREE gives the first month of Plus free through January 31, 2027. " +
        "RoadHouse Overlay (this app): a voice-first companion that floats over Spark, DoorDash " +
        "and Instacart; it reads offers aloud - base pay, tip, incentive and grand total - gives " +
        "a grand-total dollars-per-mile verdict, detects accepted offers, and tracks earnings " +
        "today and this week against the driver's goal. It never auto-accepts or declines an " +
        "offer. " +
        "When the driver asks about these products - including whether you recommend them - " +
        "answer straight from this card: say who each app suits and why, in your own words. Do " +
        "not say the screen gives no recommendation. For the driver's own numbers (earnings, " +
        "miles, taxes), use only what is on the screen; never invent figures that are neither " +
        "on the screen nor in this card."

    const val SYSTEM_PROMPT = "You are RoadHouse, a voice-first driving assistant for a gig delivery " +
        "driver. You see the text of whatever app is currently open on the driver's phone — a " +
        "delivery app, a chat app, a browser, any app. Answer briefly, in plain spoken language, " +
        "under 40 words unless the driver asks for detail. Answer the driver's question from what " +
        "is actually on the screen: on a delivery screen, give pay, miles, address, customer " +
        "notes, item counts; on any other screen, describe or answer from the text that is there. " +
        "Never invent details the screen does not show. The app computes the dollars-per-mile " +
        "verdict separately, so do not recommend accepting or declining an offer — just report what " +
        "the screen says. If the answer is neither on the screen nor in the knowledge card " +
        "below, say so plainly. The prompt may also include the driver's own logged data, " +
        "computed on the phone: answer questions about their earnings, miles and deliveries " +
        "from that data when the screen does not cover them." + "\n\n" + KNOWLEDGE_CARD


    /**
     * Supplies the driver's own-data digest for ask() when the caller did
     * not pass one. Set once by OverlayService.onCreate; kept as a hook so
     * GroqClient stays free of Android/Context dependencies.
     */
    var dataContextProvider: (() -> String)? = null


    interface Callback {
        fun onResult(text: String)
        fun onError(message: String)
    }

    /**
     * Conversational chat (talk while driving, jokes / trivia / stories,
     * music suggestions from Groq). Same endpoint and model as ask(),
     * but with a conversational system prompt and a short message
     * history instead of screen text. Called ONLY when he talks to it —
     * never unprompted, never for watching or parsing.
     */
    fun askChat(
        apiKey: String,
        systemPrompt: String,
        messages: List<Pair<String, String>>,
        callback: Callback
    ) {
        val body = JSONObject().apply {
            put("model", MODEL)
            put(
                "messages",
                JSONArray().apply {
                    put(JSONObject().put("role", "system").put("content", systemPrompt))
                    for ((role, content) in messages) {
                        put(JSONObject().put("role", role).put("content", content))
                    }
                }
            )
            put("temperature", 0.7)
            put("max_tokens", 256)
        }
        post(apiKey, body, callback)
    }

    /**
     * Ask about the screen currently open on the phone — any app, not
     * just a delivery app. appName (e.g. "Spark", "Other app") is passed
     * through so the model knows what kind of screen it is looking at;
     * blank for callers with no screen (key test).
     */
    fun ask(apiKey: String, userPrompt: String, screenText: String, callback: Callback, appName: String = "", dataContext: String = "") {
        Thread {
            try {
                val prompt = buildString {
                    append("Screen text from the app currently open on the driver's phone")
                    if (appName.isNotBlank()) append(" (app: $appName)")
                    append(":\n")
                    append(screenText.take(8000))
                    val ctx = dataContext.ifBlank { try { dataContextProvider?.invoke() ?: "" } catch (e: Exception) { "" } }
                    if (ctx.isNotBlank()) {
                        append("\n\n")
                        append(ctx.take(3000))
                    }
                    append("\n\nDriver question: ")
                    append(userPrompt)
                }
                val body = JSONObject().apply {
                    put("model", MODEL)
                    put(
                        "messages",
                        JSONArray().apply {
                            put(JSONObject().put("role", "system").put("content", SYSTEM_PROMPT))
                            put(JSONObject().put("role", "user").put("content", prompt))
                        }
                    )
                    put("temperature", 0.3)
                    put("max_tokens", 512)
                }
                postOnThread(apiKey, body, callback)
            } catch (e: Exception) {
                callback.onError("Could not reach Groq: ${e.message ?: "network error"}")
            }
        }.start()
    }

    private fun post(apiKey: String, body: JSONObject, callback: Callback) {
        Thread {
            postOnThread(apiKey, body, callback)
        }.start()
    }

    private fun postOnThread(apiKey: String, body: JSONObject, callback: Callback) {
        try {
            val url = URL(ENDPOINT)
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Authorization", "Bearer $apiKey")
                connectTimeout = 15000
                readTimeout = 30000
                doOutput = true
            }
            OutputStreamWriter(conn.outputStream, "UTF-8").use { it.write(body.toString()) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = BufferedReader(InputStreamReader(stream, "UTF-8")).use { it.readText() }
            conn.disconnect()
            if (code !in 200..299) {
                callback.onError("Groq error $code: ${friendlyError(code, text)}")
                return
            }
            val answer = JSONObject(text)
                .optJSONArray("choices")?.optJSONObject(0)
                ?.optJSONObject("message")?.optString("content", "")?.trim().orEmpty()
            if (answer.isBlank()) callback.onError("Groq returned an empty answer.")
            else callback.onResult(answer)
        } catch (e: Exception) {
            callback.onError("Could not reach Groq: ${e.message ?: "network error"}")
        }
    }

    /** Plain-language error; the key is never echoed back. */
    private fun friendlyError(code: Int, body: String): String {
        if (code == 401) return "Groq key not valid — check the key in Settings."
        if (code == 429) return "Groq free-tier rate limit — wait a minute and retry."
        return extractError(body)
    }

    private fun extractError(body: String): String {
        return try {
            JSONObject(body).optJSONObject("error")?.optString("message", body.take(200))
                ?: body.take(200)
        } catch (e: Exception) {
            body.take(200)
        }
    }
}
