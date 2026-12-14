package com.ethan72.skyguide

import android.content.Context
import android.os.Handler
import android.os.Looper
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Supabase Realtime 轻量客户端。
 *
 * 工程里已有 OkHttp，这里直接用它承载 WebSocket，按 Phoenix Channel 协议手写
 * join / heartbeat / postgres_changes 处理，避免为了实时能力再引入整套 Ktor 依赖。
 *
 * 连接地址：wss://<project>.supabase.co/realtime/v1/websocket?apikey=<anon>&vsn=1.0.0
 * 订阅主题：realtime:public:chat_messages
 *
 * RLS 说明：postgres_changes 的权限用 join payload 里的 access_token 判定，
 * 因此必须带用户 token，只带 anon key 收不到任何行。
 */
class SupabaseRealtimeClient(
    private val ctx: Context,
    private val onInsert: (SocialMessage) -> Unit,
    private val onStatus: (Status, String?) -> Unit = { _, _ -> }
) {

    enum class Status { CONNECTING, CONNECTED, DISCONNECTED }

    private val main = Handler(Looper.getMainLooper())
    private val ref = AtomicLong(0)
    private val stopped = AtomicBoolean(false)

    private var webSocket: WebSocket? = null
    private var heartbeatTask: Runnable? = null
    private var retryCount = 0
    private var joined = false

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        // WebSocket 长连接不设读超时，靠 Phoenix heartbeat + TCP ping 保活
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    private fun wsUrl(): String {
        val base = BuildConfig.SUPABASE_URL.trimEnd('/')
            .replace("https://", "wss://")
            .replace("http://", "ws://")
        return "$base/realtime/v1/websocket" +
            "?apikey=${BuildConfig.SUPABASE_ANON_KEY}&vsn=1.0.0"
    }

    private fun nextRef(): String = ref.incrementAndGet().toString()

    fun connect() {
        if (stopped.get()) return
        joined = false
        notify(Status.CONNECTING, null)

        val request = Request.Builder()
            .url(wsUrl())
            .header("apikey", BuildConfig.SUPABASE_ANON_KEY)
            .build()

        webSocket = client.newWebSocket(request, listener)
    }

    /** 主动断开，不再重连。页面销毁时调用。 */
    fun disconnect() {
        stopped.set(true)
        stopHeartbeat()
        webSocket?.close(1000, "client closed")
        webSocket = null
        joined = false
        notify(Status.DISCONNECTED, null)
    }

    private fun notify(status: Status, detail: String?) {
        main.post { onStatus(status, detail) }
    }

    private val listener = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            retryCount = 0
            joinChannel(webSocket)
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            runCatching { handleFrame(text) }
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            joined = false
            stopHeartbeat()
            notify(Status.DISCONNECTED, t.message)
            scheduleReconnect()
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            joined = false
            stopHeartbeat()
            notify(Status.DISCONNECTED, reason)
            scheduleReconnect()
        }
    }

    private fun joinChannel(webSocket: WebSocket) {
        val token = SessionStore.accessToken(ctx).orEmpty()
        val config = JSONObject().put(
            "postgres_changes",
            org.json.JSONArray().put(
                JSONObject()
                    .put("event", "INSERT")
                    .put("schema", "public")
                    .put("table", "chat_messages")
            )
        )
        val payload = JSONObject()
            .put("config", config)
            .put("access_token", token)

        val frame = JSONObject()
            .put("topic", TOPIC)
            .put("event", "phx_join")
            .put("payload", payload)
            .put("ref", nextRef())

        webSocket.send(frame.toString())
        startHeartbeat(webSocket)
    }

    private fun startHeartbeat(webSocket: WebSocket) {
        stopHeartbeat()
        val task = object : Runnable {
            override fun run() {
                if (stopped.get()) return
                val beat = JSONObject()
                    .put("topic", "phoenix")
                    .put("event", "heartbeat")
                    .put("payload", JSONObject())
                    .put("ref", nextRef())
                webSocket.send(beat.toString())
                main.postDelayed(this, HEARTBEAT_MS)
            }
        }
        heartbeatTask = task
        main.postDelayed(task, HEARTBEAT_MS)
    }

    private fun stopHeartbeat() {
        heartbeatTask?.let { main.removeCallbacks(it) }
        heartbeatTask = null
    }

    private fun handleFrame(text: String) {
        val obj = JSONObject(text)
        when (obj.optString("event")) {
            "phx_reply" -> {
                val status = obj.optJSONObject("payload")?.optString("status").orEmpty()
                if (status == "ok") {
                    joined = true
                    notify(Status.CONNECTED, null)
                } else {
                    val reason = obj.optJSONObject("payload")
                        ?.optJSONObject("response")
                        ?.optString("reason")
                        .orEmpty()
                    notify(Status.DISCONNECTED, reason.ifBlank { "join failed" })
                    scheduleReconnect()
                }
            }
            "postgres_changes" -> {
                val data = obj.optJSONObject("payload")?.optJSONObject("data") ?: return
                // 新版本用 eventType/new，旧版本用 type/record，两种都兼容
                val type = data.optString("eventType")
                    .ifBlank { data.optString("type") }
                if (type.isNotBlank() && !type.equals("INSERT", ignoreCase = true)) return

                val row = data.optJSONObject("new") ?: data.optJSONObject("record") ?: return
                val msg = SocialMessage(
                    id = row.optString("id"),
                    senderId = row.optString("sender_id"),
                    receiverId = row.optString("receiver_id"),
                    content = SupabaseSocialApi.optContent(row, "content"),
                    createdAt = row.optString("created_at"),
                    replyToId = SupabaseSocialApi.parseLongOrNull(row, "reply_to_id"),
                    replyPreview = SupabaseSocialApi.optStringOrNull(row, "reply_preview"),
                    messageType = SupabaseSocialApi.optStringOrNull(row, "message_type") ?: "text",
                    mediaUrl = SupabaseSocialApi.optStringOrNull(row, "media_url")
                )
                if (msg.id.isNotBlank()) main.post { onInsert(msg) }
            }
            "phx_error", "phx_close" -> {
                joined = false
                stopHeartbeat()
                notify(Status.DISCONNECTED, obj.optString("event"))
                scheduleReconnect()
            }
        }
    }

    private fun scheduleReconnect() {
        if (stopped.get()) return
        retryCount = (retryCount + 1).coerceAtMost(6)
        val delay = when (retryCount) {
            1 -> 2_000L
            2 -> 4_000L
            3 -> 8_000L
            else -> 15_000L
        }
        webSocket?.cancel()
        webSocket = null
        main.postDelayed({ if (!stopped.get()) connect() }, delay)
    }

    /** 是否已完成 channel join，供上层决定要不要启用兜底轮询。 */
    fun isConnected(): Boolean = joined

    companion object {
        private const val TOPIC = "realtime:public:chat_messages"
        private const val HEARTBEAT_MS = 25_000L
    }
}
