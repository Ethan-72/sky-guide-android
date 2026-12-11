package com.ethan72.skyguide

import android.content.Context
import android.os.Handler
import android.os.Looper
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** 会话列表：一个聊天对象一行，lastMessage / lastAt 来自该对象最新一条消息。 */
data class ChatConversation(
    val peerId: String,
    val nickname: String?,
    val skyId: String?,
    val lastMessage: String,
    val lastAt: String
)

/** 已接受的好友：peerId 是对方的用户 UUID。 */
data class FriendItem(
    val peerId: String,
    val nickname: String?,
    val skyId: String?,
    val avatarUrl: String?,
    val since: String
)

/**
 * 社交表只读查询。沿用工程现有的 OkHttp + 单线程 Executor + 主线程 Handler 模式，
 * 不引入 Retrofit / 序列化库，避免和当前依赖体系冲突。
 *
 * 关键点：/rest/v1 必须同时带 apikey 和用户的 access token，
 * 只用 anon key 作 Bearer 会让 RLS 以 anon 角色执行，查不到任何行。
 */
/** 搜索到的用户档案。 */
data class ProfileHit(
    val id: String,
    val nickname: String?,
    val skyId: String?,
    val avatarUrl: String?
)

/** 别人发来、还没处理的好友申请。 */
data class FriendRequest(
    val id: String,
    val fromId: String,
    val nickname: String?,
    val skyId: String?
)

/** 一对一聊天消息。 */
data class SocialMessage(
    val id: String,
    val senderId: String,
    val receiverId: String,
    val content: String,
    val createdAt: String
)

object SupabaseSocialApi {

    private data class ProfileRow(
        val id: String,
        val nickname: String?,
        val skyId: String?,
        val avatarUrl: String?
    )

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    private val executor = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    private fun baseUrl(): String = BuildConfig.SUPABASE_URL.trimEnd('/')

    private fun addHeaders(builder: Request.Builder, ctx: Context) {
        val token = SessionStore.accessToken(ctx).orEmpty()
        builder.addHeader("apikey", BuildConfig.SUPABASE_ANON_KEY)
        builder.addHeader("Authorization", "Bearer $token")
        builder.addHeader("Accept", "application/json")
    }

    private fun get(ctx: Context, path: String): String {
        val request = Request.Builder()
            .url(baseUrl() + path)
            .get()
            .apply { addHeaders(this, ctx) }
            .build()
        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw IllegalStateException("HTTP ${response.code}: ${body.take(200)}")
            }
            return body
        }
    }

    /**
     * 优先用本地已保存的 UUID；旧版本登录会话没有该字段时，
     * 用已有 access token 调 /auth/v1/user 补回并落盘。
     * 游客态（无 token）直接返回 null，不会发任何请求。
     */
    private fun currentUserId(ctx: Context): String? {
        SessionStore.userId(ctx)?.takeIf { it.isNotBlank() }?.let { return it }
        val token = SessionStore.accessToken(ctx)?.takeIf { it.isNotBlank() } ?: return null
        val request = Request.Builder()
            .url(baseUrl() + "/auth/v1/user")
            .get()
            .addHeader("apikey", BuildConfig.SUPABASE_ANON_KEY)
            .addHeader("Authorization", "Bearer $token")
            .addHeader("Accept", "application/json")
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            val id = JSONObject(response.body?.string().orEmpty()).optString("id")
            if (id.isBlank()) return null
            SessionStore.saveUserId(ctx, id)
            return id
        }
    }

    /** 批量取资料表用于展示昵称；没有资料行时返回空 Map，调用方自行回退显示 UUID。 */
    private fun fetchProfiles(ctx: Context, ids: Set<String>): Map<String, ProfileRow> {
        if (ids.isEmpty()) return emptyMap()
        val idFilter = ids.joinToString(",")
        val path = "/rest/v1/profiles?select=id,nickname,sky_id,avatar_url&id=in.($idFilter)"
        val array = JSONArray(get(ctx, path))
        val result = mutableMapOf<String, ProfileRow>()
        for (i in 0 until array.length()) {
            val o = array.optJSONObject(i) ?: continue
            val id = o.optString("id")
            if (id.isBlank()) continue
            result[id] = ProfileRow(
                id = id,
                nickname = o.optString("nickname").ifBlank { null },
                skyId = o.optString("sky_id").ifBlank { null },
                avatarUrl = o.optString("avatar_url").ifBlank { null }
            )
        }
        return result
    }

    /**
     * 读取当前用户参与过的所有消息，按 created_at 倒序，
     * 再按对方 UUID 去重，得到"会话列表"。
     */
    fun fetchConversations(ctx: Context, callback: (Result<List<ChatConversation>>) -> Unit) {
        executor.execute {
            val result = try {
                val uid = currentUserId(ctx)
                    ?: throw IllegalStateException("无法获取当前用户 UUID")
                val path = "/rest/v1/chat_messages" +
                    "?select=sender_id,receiver_id,content,created_at" +
                    "&or=(sender_id.eq.$uid,receiver_id.eq.$uid)" +
                    "&order=created_at.desc"
                val array = JSONArray(get(ctx, path))

                val raw = mutableListOf<ChatConversation>()
                val peerIds = LinkedHashSet<String>()
                for (i in 0 until array.length()) {
                    val o = array.optJSONObject(i) ?: continue
                    val sender = o.optString("sender_id")
                    val receiver = o.optString("receiver_id")
                    val peer = if (sender == uid) receiver else sender
                    if (peer.isBlank() || peer == uid) continue
                    raw += ChatConversation(
                        peerId = peer,
                        nickname = null,
                        skyId = null,
                        lastMessage = o.optString("content"),
                        lastAt = o.optString("created_at")
                    )
                    peerIds += peer
                }

                val profiles = fetchProfiles(ctx, peerIds)
                val seen = HashSet<String>()
                val conversations = mutableListOf<ChatConversation>()
                for (row in raw) {
                    if (!seen.add(row.peerId)) continue
                    val profile = profiles[row.peerId]
                    conversations += row.copy(
                        nickname = profile?.nickname,
                        skyId = profile?.skyId
                    )
                }
                Result.success(conversations)
            } catch (e: Exception) {
                Result.failure(e)
            }
            main.post { callback(result) }
        }
    }

    /** 读取双方中任意一方是当前用户、且 status='accepted' 的好友记录。 */
    fun fetchAcceptedFriends(ctx: Context, callback: (Result<List<FriendItem>>) -> Unit) {
        executor.execute {
            val result = try {
                val uid = currentUserId(ctx)
                    ?: throw IllegalStateException("无法获取当前用户 UUID")
                val path = "/rest/v1/friends" +
                    "?select=user_id,friend_id,status,created_at" +
                    "&status=eq.accepted" +
                    "&or=(user_id.eq.$uid,friend_id.eq.$uid)" +
                    "&order=created_at.desc"
                val array = JSONArray(get(ctx, path))

                val peerIds = LinkedHashSet<String>()
                val sinceMap = mutableMapOf<String, String>()
                for (i in 0 until array.length()) {
                    val o = array.optJSONObject(i) ?: continue
                    val userA = o.optString("user_id")
                    val userB = o.optString("friend_id")
                    val peer = if (userA == uid) userB else userA
                    if (peer.isBlank() || peer == uid) continue
                    if (peerIds.add(peer)) {
                        sinceMap[peer] = o.optString("created_at")
                    }
                }

                val profiles = fetchProfiles(ctx, peerIds)
                val friends = peerIds.map { id ->
                    val profile = profiles[id]
                    FriendItem(
                        peerId = id,
                        nickname = profile?.nickname,
                        skyId = profile?.skyId,
                        avatarUrl = profile?.avatarUrl,
                        since = sinceMap[id].orEmpty()
                    )
                }
                Result.success(friends)
            } catch (e: Exception) {
                Result.failure(e)
            }
            main.post { callback(result) }
        }
    }

    // ==================== 阶段四：真实加好友与一对一聊天 ====================

    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")

    private fun JSONObject.toHit(): ProfileHit = ProfileHit(
        id = getString("id"),
        nickname = optString("nickname").takeIf { it.isNotBlank() },
        skyId = optString("sky_id").takeIf { it.isNotBlank() },
        avatarUrl = optString("avatar_url").takeIf { it.isNotBlank() }
    )

    private fun write(
        ctx: Context,
        path: String,
        method: String,
        body: String,
        prefer: String? = null
    ): String {
        val builder = Request.Builder().url(baseUrl() + path)
        val payload = body.toRequestBody(jsonMedia)
        if (method == "POST") builder.post(payload) else builder.patch(payload)
        addHeaders(builder, ctx)
        builder.addHeader("Content-Type", "application/json")
        if (prefer != null) builder.addHeader("Prefer", prefer)
        client.newCall(builder.build()).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw IllegalStateException("HTTP ${response.code}: ${text.take(200)}")
            }
            return text
        }
    }

    private fun loadProfiles(ctx: Context, ids: List<String>): Map<String, ProfileHit> {
        if (ids.isEmpty()) return emptyMap()
        val filter = ids.distinct().joinToString(",") { enc(it) }
        val body = get(
            ctx,
            "/rest/v1/profiles?select=id,nickname,sky_id,avatar_url&id=in.($filter)"
        )
        val arr = JSONArray(body)
        val map = HashMap<String, ProfileHit>()
        for (i in 0 until arr.length()) {
            val hit = arr.getJSONObject(i).toHit()
            map[hit.id] = hit
        }
        return map
    }

    /** 按星空 ID 精确搜索用户；没有匹配返回 null。 */
    fun searchBySkyId(ctx: Context, skyId: String, callback: (Result<ProfileHit?>) -> Unit) {
        val keyword = skyId.trim()
        if (keyword.isBlank()) {
            callback(Result.success(null))
            return
        }
        executor.execute {
            val result = runCatching {
                val body = get(
                    ctx,
                    "/rest/v1/profiles?select=id,nickname,sky_id,avatar_url&sky_id=eq.${enc(keyword)}&limit=1"
                )
                val arr = JSONArray(body)
                if (arr.length() == 0) null else arr.getJSONObject(0).toHit()
            }
            main.post { callback(result) }
        }
    }

    /** 发送好友申请：friends(user_id=我, friend_id=对方, status=pending)。 */
    fun sendFriendRequest(ctx: Context, targetId: String, callback: (Result<Unit>) -> Unit) {
        executor.execute {
            val result = runCatching {
                val uid = currentUserId(ctx) ?: throw IllegalStateException("未登录")
                if (uid == targetId) throw IllegalStateException("不能添加自己")
                write(
                    ctx,
                    "/rest/v1/friends",
                    "POST",
                    JSONObject()
                        .put("user_id", uid)
                        .put("friend_id", targetId)
                        .put("status", "pending")
                        .toString()
                )
                Unit
            }
            main.post { callback(result) }
        }
    }

    /** 拉取别人发给我、还没处理的好友申请。 */
    fun fetchIncomingRequests(ctx: Context, callback: (Result<List<FriendRequest>>) -> Unit) {
        executor.execute {
            val result = runCatching {
                val uid = currentUserId(ctx) ?: throw IllegalStateException("未登录")
                val body = get(
                    ctx,
                    "/rest/v1/friends?select=id,user_id,created_at&friend_id=eq.$uid&status=eq.pending&order=created_at.desc"
                )
                val arr = JSONArray(body)
                if (arr.length() == 0) {
                    emptyList<FriendRequest>()
                } else {
                    val fromIds = ArrayList<String>()
                    for (i in 0 until arr.length()) fromIds.add(arr.getJSONObject(i).getString("user_id"))
                    val profiles = loadProfiles(ctx, fromIds)
                    val list = ArrayList<FriendRequest>()
                    for (i in 0 until arr.length()) {
                        val row = arr.getJSONObject(i)
                        val fromId = row.getString("user_id")
                        val profile = profiles[fromId]
                        list.add(
                            FriendRequest(
                                id = row.getString("id"),
                                fromId = fromId,
                                nickname = profile?.nickname,
                                skyId = profile?.skyId
                            )
                        )
                    }
                    list
                }
            }
            main.post { callback(result) }
        }
    }

    /** 同意好友申请：status 改为 accepted。 */
    fun acceptRequest(ctx: Context, requestId: String, callback: (Result<Unit>) -> Unit) {
        executor.execute {
            val result = runCatching {
                write(
                    ctx,
                    "/rest/v1/friends?id=eq.${enc(requestId)}",
                    "PATCH",
                    JSONObject().put("status", "accepted").toString()
                )
                Unit
            }
            main.post { callback(result) }
        }
    }

    /** 拉取我和某人的历史消息，按时间升序。 */
    fun fetchMessages(ctx: Context, peerId: String, callback: (Result<List<SocialMessage>>) -> Unit) {
        executor.execute {
            val result = runCatching {
                val uid = currentUserId(ctx) ?: throw IllegalStateException("未登录")
                val filter = "or=(and(sender_id.eq.$uid,receiver_id.eq.$peerId)," +
                    "and(sender_id.eq.$peerId,receiver_id.eq.$uid))"
                val body = get(
                    ctx,
                    "/rest/v1/chat_messages?select=id,sender_id,receiver_id,content,created_at&" +
                        "$filter&order=created_at.asc&limit=300"
                )
                val arr = JSONArray(body)
                val list = ArrayList<SocialMessage>()
                for (i in 0 until arr.length()) {
                    val row = arr.getJSONObject(i)
                    list.add(
                        SocialMessage(
                            id = row.getString("id"),
                            senderId = row.getString("sender_id"),
                            receiverId = row.getString("receiver_id"),
                            content = row.optString("content"),
                            createdAt = row.optString("created_at")
                        )
                    )
                }
                list
            }
            main.post { callback(result) }
        }
    }

    /** 发送一条聊天消息。 */
    fun sendMessage(
        ctx: Context,
        peerId: String,
        content: String,
        callback: (Result<Unit>) -> Unit
    ) {
        executor.execute {
            val result = runCatching {
                val uid = currentUserId(ctx) ?: throw IllegalStateException("未登录")
                write(
                    ctx,
                    "/rest/v1/chat_messages",
                    "POST",
                    JSONObject()
                        .put("sender_id", uid)
                        .put("receiver_id", peerId)
                        .put("content", content)
                        .toString(),
                    prefer = "return=minimal"
                )
                Unit
            }
            main.post { callback(result) }
        }
    }
}
