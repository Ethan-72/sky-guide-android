package com.ethan72.skyguide

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Base64
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** 会话列表：一个聊天对象一行，lastMessage / lastAt 来自该对象最新一条消息。 */
data class ChatConversation(
    val peerId: String,
    val nickname: String?,
    val skyId: String?,
    val avatarUrl: String?,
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

/** 用户自定义表情（来自 user_stickers 表）。 */
data class UserSticker(
    val id: Long,
    val url: String,
    val createdAt: String
)

/** 一对一聊天消息。 */
data class SocialMessage(
    val id: String,
    val senderId: String,
    val receiverId: String,
    val content: String,
    val createdAt: String,
    /** 被引用消息的 id（chat_messages.id 为 bigint），无引用时为 null。 */
    val replyToId: Long? = null,
    /** 被引用消息的文本摘要，无引用时为 null。 */
    val replyPreview: String? = null,
    /** text（默认）或 sticker；sticker 时正文一般以 [表情] 占位，实际内容看 mediaUrl。 */
    val messageType: String = "text",
    /** sticker 消息的公开图片 URL；text 消息为 null。 */
    val mediaUrl: String? = null,
    /** 是否已被发送方撤回：撤回后正文与媒体资源都不可见，双方只看到占位文案。 */
    val isRecalled: Boolean = false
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

    /** 只解码 JWT payload（不验签），用于本地判断 sub / exp。 */
    private fun jwtPayload(token: String?): JSONObject? = runCatching {
        val part = token?.split('.')?.getOrNull(1) ?: return null
        val json = String(Base64.decode(part, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING))
        JSONObject(json)
    }.getOrNull()

    /** token 是否已过期（或无法解析）：留 30 秒余量，避免请求途中过期。 */
    private fun isTokenExpired(token: String?): Boolean {
        if (token.isNullOrBlank()) return true
        val exp = jwtPayload(token)?.optLong("exp") ?: return true
        return exp <= System.currentTimeMillis() / 1000 + 30
    }

    /** JWT 里的用户 UUID，用作 Storage 目录，保证路径与当前身份一致。 */
    private fun jwtSubject(token: String?): String? =
        token?.let { jwtPayload(it)?.optString("sub") }?.takeIf { it.isNotBlank() }

    /**
     * 用 refresh_token 换新 access_token 并落盘。
     * Supabase access token 默认 1 小时过期，之前从不刷新，过期后 Storage 会返回
     * HTTP 400 + statusCode 403（JWS invalid），表现为"换头像突然上传失败"。
     *
     * 并发保护：refresh_token 是一次性轮换的，两个请求同时刷新会把彼此顶掉，
     * 所以这里加锁并二次检查，已有新 token 就直接复用。
     */
    private val refreshLock = Any()

    private fun refreshSession(ctx: Context): String? = synchronized(refreshLock) {
        // 别的线程可能刚刷完，直接复用，避免拿已轮换的 refresh_token 再刷一次
        val cached = SessionStore.accessToken(ctx)
        if (!isTokenExpired(cached)) return@synchronized cached

        val refresh = SessionStore.refreshToken(ctx)?.takeIf { it.isNotBlank() } ?: return@synchronized null
        return@synchronized runCatching {
            val request = Request.Builder()
                .url(baseUrl() + "/auth/v1/token?grant_type=refresh_token")
                .post(JSONObject().put("refresh_token", refresh).toString().toRequestBody(jsonMedia))
                .addHeader("apikey", BuildConfig.SUPABASE_ANON_KEY)
                .addHeader("Content-Type", "application/json")
                .build()
            client.newCall(request).execute().use { response ->
                val text = response.body?.string().orEmpty()
                if (!response.isSuccessful) return@use null
                val o = JSONObject(text)
                val access = o.optString("access_token").takeIf { it.isNotBlank() } ?: return@use null
                val newRefresh = o.optString("refresh_token").takeIf { it.isNotBlank() } ?: refresh
                val user = o.optJSONObject("user")
                // 保留旧值兜底：刷新响应里 user 为空时不能把邮箱/UID 写丢
                val email = user?.optString("email")?.takeIf { it.isNotBlank() }
                    ?: SessionStore.email(ctx).orEmpty()
                val uid = user?.optString("id")?.takeIf { it.isNotBlank() }
                    ?: SessionStore.userId(ctx).orEmpty()
                SessionStore.save(ctx, email, access, newRefresh, uid)
                access
            }
        }.getOrNull()
    }

    /** 取可用 token：未过期直接用，过期则刷新；刷新失败返回 null。 */
    private fun accessTokenOrRefresh(ctx: Context): String? {
        val token = SessionStore.accessToken(ctx)
        if (!isTokenExpired(token)) return token
        return refreshSession(ctx)
    }

    private fun addHeaders(builder: Request.Builder, token: String) {
        builder.addHeader("apikey", BuildConfig.SUPABASE_ANON_KEY)
        builder.addHeader("Authorization", "Bearer $token")
        builder.addHeader("Accept", "application/json")
    }

    private fun get(ctx: Context, path: String): String {
        var token = accessTokenOrRefresh(ctx).orEmpty()
        var result = getOnce(path, token)
        if (result.first == 401) {
            val fresh = refreshSession(ctx)
            if (fresh != null) {
                token = fresh
                result = getOnce(path, token)
            }
        }
        if (result.first !in 200..299) throw httpError(result.first, result.second)
        return result.second
    }

    private fun getOnce(path: String, token: String): Pair<Int, String> {
        val request = Request.Builder()
            .url(baseUrl() + path)
            .get()
            .apply { addHeaders(this, token) }
            .build()
        client.newCall(request).execute().use { response ->
            return response.code to response.body?.string().orEmpty()
        }
    }

    /**
     * 优先用本地已保存的 UUID；旧版本登录会话没有该字段时，
     * 用已有 access token 调 /auth/v1/user 补回并落盘。
     * 游客态（无 token）直接返回 null，不会发任何请求。
     */
    private fun currentUserId(ctx: Context): String? {
        val token = accessTokenOrRefresh(ctx)
        // 优先取 token 里的 sub：避免本地缓存的 userId 与当前 token 不是同一账号，
        // 导致 Storage 目录和 auth.uid() 对不上而被 RLS 拒绝。
        if (token != null) {
            val subject = jwtSubject(token)
            if (subject != null) {
                if (SessionStore.userId(ctx) != subject) SessionStore.saveUserId(ctx, subject)
                return subject
            }
        }
        SessionStore.userId(ctx)?.takeIf { it.isNotBlank() }?.let { return it }
        if (token == null) return null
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

    /**
     * 当前账号邮箱：优先本地会话，缺失时直接读 access token 的 email claim。
     * 只做本地解码，不触发网络，可安全在主线程调用。
     */
    fun currentEmail(ctx: Context): String? {
        SessionStore.email(ctx)?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        val claim = jwtPayload(SessionStore.accessToken(ctx))?.optString("email")
        return claim?.trim()?.takeIf { it.isNotEmpty() }
    }

    /** 是否为唯一允许改光遇 ID 的管理员账号。 */
    fun isAdminAccount(ctx: Context): Boolean =
        currentEmail(ctx)?.equals(ADMIN_EMAIL, ignoreCase = true) == true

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
                nickname = optStringOrNull(o, "nickname"),
                skyId = optStringOrNull(o, "sky_id"),
                avatarUrl = optStringOrNull(o, "avatar_url")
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
                        avatarUrl = null,
                        lastMessage = optContent(o, "content"),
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
                        skyId = profile?.skyId,
                        avatarUrl = profile?.avatarUrl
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

    /** 把 PostgREST 的 42501 / permission denied 识别为表权限问题，避免统一报“加载失败”。 */
    private fun httpError(code: Int, body: String): IllegalStateException {
        val detail = body.take(200)
        val denied = code == 401 || code == 403 ||
            detail.contains("42501") ||
            detail.contains("permission denied", ignoreCase = true)
        return if (denied) TablePermissionException(detail)
        else IllegalStateException("HTTP $code: $detail")
    }

    private fun JSONObject.toHit(): ProfileHit = ProfileHit(
        id = getString("id"),
        nickname = optStringOrNull(this, "nickname"),
        skyId = optStringOrNull(this, "sky_id"),
        avatarUrl = optStringOrNull(this, "avatar_url")
    )

    private fun write(
        ctx: Context,
        path: String,
        method: String,
        body: String,
        prefer: String? = null
    ): String {
        var token = accessTokenOrRefresh(ctx).orEmpty()
        var result = writeOnce(path, method, body, prefer, token)
        if (result.first == 401) {
            val fresh = refreshSession(ctx)
            if (fresh != null) {
                token = fresh
                result = writeOnce(path, method, body, prefer, token)
            }
        }
        if (result.first !in 200..299) throw httpError(result.first, result.second)
        return result.second
    }

    private fun writeOnce(
        path: String,
        method: String,
        body: String,
        prefer: String?,
        token: String
    ): Pair<Int, String> {
        val builder = Request.Builder().url(baseUrl() + path)
        val payload = body.toRequestBody(jsonMedia)
        if (method == "POST") builder.post(payload) else builder.patch(payload)
        addHeaders(builder, token)
        builder.addHeader("Content-Type", "application/json")
        if (prefer != null) builder.addHeader("Prefer", prefer)
        client.newCall(builder.build()).execute().use { response ->
            return response.code to response.body?.string().orEmpty()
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

    /** 拒绝好友申请：删掉对方发给我的 pending 行（RLS 只允许涉及双方删行）。 */
    fun declineRequest(ctx: Context, requestId: String, callback: (Result<Unit>) -> Unit) {
        executor.execute {
            val result = runCatching {
                deleteRow(ctx, "/rest/v1/friends?id=eq.${enc(requestId)}&status=eq.pending")
                Unit
            }
            main.post { callback(result) }
        }
    }

    /** 只统计待处理申请数量，供好友页红点与底部「好友」Tab 角标使用。 */
    fun fetchIncomingRequestCount(ctx: Context, callback: (Result<Int>) -> Unit) {
        executor.execute {
            val result = runCatching {
                val uid = currentUserId(ctx) ?: throw IllegalStateException("未登录")
                val body = get(
                    ctx,
                    "/rest/v1/friends?select=id&friend_id=eq.$uid&status=eq.pending&limit=200"
                )
                JSONArray(body).length()
            }
            main.post { callback(result) }
        }
    }

    /** 我与某人的好友关系状态，用于「已是好友 / 已申请 / 对方已申请」的准确提示。 */
    enum class FriendState { NONE, ACCEPTED, PENDING_OUT, PENDING_IN }

    fun fetchFriendState(ctx: Context, peerId: String, callback: (Result<FriendState>) -> Unit) {
        executor.execute {
            val result = runCatching {
                val uid = currentUserId(ctx) ?: throw IllegalStateException("未登录")
                if (uid == peerId) throw IllegalStateException("不能添加自己")
                val path = "/rest/v1/friends?select=user_id,friend_id,status" +
                    "&or=(and(user_id.eq.$uid,friend_id.eq.$peerId)," +
                    "and(user_id.eq.$peerId,friend_id.eq.$uid))"
                val arr = JSONArray(get(ctx, path))
                var state = FriendState.NONE
                for (i in 0 until arr.length()) {
                    val row = arr.getJSONObject(i)
                    if (row.optString("status") == "accepted") {
                        state = FriendState.ACCEPTED
                        break
                    }
                    state = if (row.optString("user_id") == uid) {
                        FriendState.PENDING_OUT
                    } else {
                        FriendState.PENDING_IN
                    }
                }
                state
            }
            main.post { callback(result) }
        }
    }

    /**
     * 删除与某人的好友关系：删掉双方任意方向的 friends 记录。
     * 注意：这是不可逆操作，调用方 UI 必须先二次确认。
     * 需要 friends 表开启 DELETE 的 RLS 策略（SQL 见交付说明）。
     */
    fun deleteFriend(ctx: Context, peerId: String, callback: (Result<Unit>) -> Unit) {
        executor.execute {
            val result = runCatching {
                val uid = currentUserId(ctx) ?: throw IllegalStateException("未登录")
                val path = "/rest/v1/friends" +
                    "?or=(and(user_id.eq.$uid,friend_id.eq.$peerId)," +
                    "and(user_id.eq.$peerId,friend_id.eq.$uid))"
                val builder = Request.Builder().url(baseUrl() + path).delete()
                addHeaders(builder, accessTokenOrRefresh(ctx).orEmpty())
                client.newCall(builder.build()).execute().use { response ->
                    val text = response.body?.string().orEmpty()
                    if (!response.isSuccessful) throw httpError(response.code, text)
                }
                Unit
            }
            main.post { callback(result) }
        }
    }

    /** 判断对方是否仍是当前用户的 accepted 好友；非好友时聊天页禁用发送。 */
    fun isAcceptedFriend(ctx: Context, peerId: String, callback: (Result<Boolean>) -> Unit) {
        executor.execute {
            val result = runCatching {
                val uid = currentUserId(ctx) ?: throw IllegalStateException("未登录")
                val path = "/rest/v1/friends?select=id&status=eq.accepted" +
                    "&or=(and(user_id.eq.$uid,friend_id.eq.$peerId)," +
                    "and(user_id.eq.$peerId,friend_id.eq.$uid))&limit=1"
                JSONArray(get(ctx, path)).length() > 0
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
                    "/rest/v1/chat_messages?select=id,sender_id,receiver_id,content,created_at," +
                        "reply_to_id,reply_preview,message_type,media_url,is_recalled&" +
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
                            content = optContent(row, "content"),
                            createdAt = row.optString("created_at"),
                            replyToId = parseLongOrNull(row, "reply_to_id"),
                            replyPreview = optStringOrNull(row, "reply_preview"),
                            messageType = optStringOrNull(row, "message_type") ?: "text",
                            mediaUrl = optStringOrNull(row, "media_url"),
                            isRecalled = row.optBoolean("is_recalled", false)
                        )
                    )
                }
                list
            }
            main.post { callback(result) }
        }
    }

    /**
     * 发送一条聊天消息。携带 replyToId/replyPreview 时即为引用回复。
     * [messageType] 为 sticker 时必须带 [mediaUrl]，写入表情消息。
     */
    fun sendMessage(
        ctx: Context,
        peerId: String,
        content: String,
        replyToId: Long? = null,
        replyPreview: String? = null,
        messageType: String = "text",
        mediaUrl: String? = null,
        callback: (Result<Unit>) -> Unit
    ) {
        executor.execute {
            val result = runCatching {
                val uid = currentUserId(ctx) ?: throw IllegalStateException("未登录")
                val payload = JSONObject()
                    .put("sender_id", uid)
                    .put("receiver_id", peerId)
                    .put("content", content)
                // bigint 的 reply_to_id：仅当有值时写入，避免把 null 当字符串写库
                if (replyToId != null) payload.put("reply_to_id", replyToId)
                if (!replyPreview.isNullOrBlank()) payload.put("reply_preview", replyPreview)
                val type = if (messageType == "sticker") "sticker" else "text"
                payload.put("message_type", type)
                if (type == "sticker" && !mediaUrl.isNullOrBlank()) {
                    payload.put("media_url", mediaUrl)
                }
                write(
                    ctx,
                    "/rest/v1/chat_messages",
                    "POST",
                    payload.toString(),
                    "return=minimal"
                )
                Unit
            }
            main.post { callback(result) }
        }
    }

    /**
     * 撤回自己发送的消息。时间窗口（2 分钟）与“只能撤自己”的判定都在数据库
     * recall_message 里做，客户端只做提前提示，敏感业务规则不依赖前端。
     */
    fun recallMessage(ctx: Context, messageId: String, callback: (Result<Unit>) -> Unit) {
        executor.execute {
            val result = runCatching {
                val body = JSONObject().put("p_id", messageId).toString()
                rpcCall(ctx, "recall_message", body)
                Unit
            }
            main.post { callback(result) }
        }
    }

    /**
     * 只删自己这一侧：库里保留整行，仅把对应侧标记置 true，
     * 对方记录与引用不受影响。物理删除一律不做。
     */
    fun deleteMessageForMe(ctx: Context, messageId: String, callback: (Result<Unit>) -> Unit) {
        executor.execute {
            val result = runCatching {
                val body = JSONObject().put("p_id", messageId).toString()
                rpcCall(ctx, "delete_message_for_me", body)
                Unit
            }
            main.post { callback(result) }
        }
    }

    /**
     * 把「我读到这里了」写进服务端 chat_reads，让未读红点跨设备/冷启动都准确。
     * 走 security definer RPC，服务端只会把 last_read_at 往新的方向推进，不会被回退覆盖。
     */
    fun markChatRead(ctx: Context, peerId: String, callback: ((Result<Unit>) -> Unit)? = null) {
        if (peerId.isBlank()) {
            callback?.invoke(Result.success(Unit))
            return
        }
        executor.execute {
            val result = runCatching {
                val body = JSONObject().put("p_peer", peerId).toString()
                rpcCall(ctx, "mark_chat_read", body)
                Unit
            }
            main.post { callback?.invoke(result) }
        }
    }

    /** 服务端未读统计：peerId -> 未读条数，只统计发给我的、我还没读过的消息。 */
    fun fetchUnreadSummary(ctx: Context, callback: (Result<Map<String, Int>>) -> Unit) {
        executor.execute {
            val result = runCatching {
                val raw = rpcCall(ctx, "chat_unread_summary", "{}")
                val arr = JSONArray(raw)
                val map = LinkedHashMap<String, Int>()
                for (i in 0 until arr.length()) {
                    val row = arr.optJSONObject(i) ?: continue
                    val peer = optStringOrNull(row, "peer_id") ?: continue
                    val count = row.optInt("unread_count", 0)
                    if (count > 0) map[peer] = count
                }
                map
            }
            main.post { callback(result) }
        }
    }

    /** 从 JSON 行安全解析 bigint 字段；null / 缺失 / 非数字均返回 null。 */
    fun parseLongOrNull(row: JSONObject, key: String): Long? {
        if (row.isNull(key)) return null
        return runCatching { row.getLong(key) }.getOrNull()
    }

    /**
     * 安全读取可空文本字段。
     *
     * Android 的 [JSONObject.optString] 会把 JSON null 转成字符串 "null"，
     * 直接拿去显示就会出现引用框里的 "null" / "nul" 残字；这里统一归一为 null。
     * 同时兼容历史上被错误写成字面量 "null" / "undefined" 的脏数据。
     */
    fun optStringOrNull(row: JSONObject, key: String): String? {
        if (row.isNull(key)) return null
        val value = row.optString(key)
        if (value.isBlank()) return null
        if (value.equals("null", ignoreCase = true) || value.equals("undefined", ignoreCase = true)) {
            return null
        }
        return value
    }

    /** 读取正文：保留原文（含换行/特殊字符），仅把 JSON null 归一为空串。 */
    fun optContent(row: JSONObject, key: String): String =
        if (row.isNull(key)) "" else row.optString(key)

    // ==================== 个人资料：读取 / 写入 / 光遇 ID 唯一性 ====================

    /** 光遇 ID 与库里已有用户冲突（数据库唯一约束触发）。 */
    class SkyIdTakenException : IllegalStateException("该光遇ID已被使用")

    /** 数据库触发器判定：非管理员不能修改已设置的光遇 ID。 */
    class SkyIdImmutableException : IllegalStateException("光遇 ID 不可修改")

    /** 数据库表级权限缺失（PostgREST 42501 permission denied），属于后台配置问题，不是用户输入问题。 */
    class TablePermissionException(detail: String) :
        IllegalStateException("数据库表权限未开启：$detail")

    private val skyIdRegex = Regex("^[A-Za-z0-9_]{2,32}$")

    fun isValidSkyId(value: String): Boolean = skyIdRegex.matches(value.trim())

    /** 由 user_id 派生的兜底 ID，仅在库里强制 sky_id 非空且用户尚未填写时使用。 */
    private fun defaultSkyId(uid: String): String =
        "SKY" + uid.replace("-", "").take(8).uppercase()

    /** 读取 auth 用户元数据（注册时随 signUp 写入的 nickname / sky_id）。 */
    private fun authMetadata(ctx: Context): JSONObject? {
        val token = SessionStore.accessToken(ctx)?.takeIf { it.isNotBlank() } ?: return null
        return runCatching {
            val request = Request.Builder()
                .url(baseUrl() + "/auth/v1/user")
                .get()
                .addHeader("apikey", BuildConfig.SUPABASE_ANON_KEY)
                .addHeader("Authorization", "Bearer $token")
                .addHeader("Accept", "application/json")
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@runCatching null
                JSONObject(response.body?.string().orEmpty()).optJSONObject("user_metadata")
            }
        }.getOrNull()
    }

    /**
     * 判断光遇 ID 是否已被占用（匿名可调用，用于注册前置拦截）。
     * RLS 拦截或网络失败时按「未占用」放行，最终由数据库唯一约束兜底。
     */
    fun isSkyIdTaken(skyId: String, callback: (Boolean) -> Unit) {
        val keyword = skyId.trim()
        if (keyword.isBlank()) {
            callback(false)
            return
        }
        executor.execute {
            var taken = false
            runCatching {
                val request = Request.Builder()
                    .url(baseUrl() + "/rest/v1/profiles?select=id&sky_id=eq.${enc(keyword)}&limit=1")
                    .get()
                    .addHeader("apikey", BuildConfig.SUPABASE_ANON_KEY)
                    .addHeader("Authorization", "Bearer " + BuildConfig.SUPABASE_ANON_KEY)
                    .addHeader("Accept", "application/json")
                    .build()
                client.newCall(request).execute().use { response ->
                    val body = response.body?.string().orEmpty()
                    if (response.isSuccessful) taken = JSONArray(body).length() > 0
                }
            }
            main.post { callback(taken) }
        }
    }

    private fun isUniqueViolation(text: String): Boolean {
        val low = text.lowercase()
        return low.contains("duplicate key") ||
            low.contains("23505") ||
            (low.contains("sky_id") && low.contains("unique")) ||
            low.contains("409")
    }

    /** 写入/更新当前用户资料；光遇 ID 冲突时抛 SkyIdTakenException。 */
    fun upsertMyProfile(
        ctx: Context,
        nickname: String,
        skyId: String?,
        callback: (Result<ProfileHit>) -> Unit
    ) {
        executor.execute {
            val result = runCatching {
                val uid = currentUserId(ctx) ?: throw IllegalStateException("未登录")
                saveProfileRow(ctx, uid, nickname.trim(), skyId?.trim()?.takeIf { it.isNotEmpty() })
            }
            main.post { callback(result) }
        }
    }

    /**
     * 更新本人资料。[skyId] 为 null 时只改昵称；非 null 时走 set_my_sky_id RPC
     * （security definer：函数内再校验管理员身份、格式与全局唯一），
     * 不再依赖客户端直接 PATCH + 触发器，避免 RLS/触发器把错误吞成 204。
     */
    private fun saveProfileRow(
        ctx: Context,
        uid: String,
        nickname: String,
        skyId: String?
    ): ProfileHit {
        if (nickname.isBlank()) throw IllegalArgumentException("昵称不能为空")
        if (skyId != null && !isValidSkyId(skyId)) throw IllegalArgumentException("光遇ID格式不正确")
        val existing = JSONArray(
            get(ctx, "/rest/v1/profiles?select=id&id=eq.${enc(uid)}&limit=1")
        )
        if (existing.length() > 0) {
            val updated = write(
                ctx,
                "/rest/v1/profiles?id=eq.${enc(uid)}",
                "PATCH",
                JSONObject().put("nickname", nickname).toString(),
                "return=representation"
            )
            // RLS 静默拦截时 PostgREST 照样返回 204，必须校验真的写进去了
            if (JSONArray(updated).length() == 0) {
                throw IllegalStateException("资料未写入：数据库行级策略拒绝了本次更新")
            }
            val savedSky = if (skyId != null) setSkyIdViaRpc(ctx, skyId) else existingSkyId(ctx, uid)
            return ProfileHit(uid, nickname, savedSky, null)
        }

        // 建行：INSERT 策略允许本人写入初始 sky_id（注册时随 metadata 带入），
        // 更新已存在的光遇 ID 才必须走管理员 RPC。
        val payload = JSONObject().put("id", uid).put("nickname", nickname)
        if (skyId != null) payload.put("sky_id", skyId)
        val created = write(ctx, "/rest/v1/profiles", "POST", payload.toString(), "return=representation")
        val createdRows = runCatching { JSONArray(created) }.getOrElse { JSONArray() }
        if (createdRows.length() == 0) {
            throw IllegalStateException("资料创建失败：数据库行级策略拒绝了本次写入")
        }
        return ProfileHit(
            uid,
            nickname,
            optStringOrNull(createdRows.getJSONObject(0), "sky_id"),
            null
        )
    }

    /**
     * 调用 set_my_sky_id RPC 写入光遇 ID。
     *
     * 数据库返回的错误码要在这里翻译成用户能看懂的异常，而不是一律当权限错误：
     * SKY_ID_TAKEN / SKY_ID_ADMIN_ONLY / SKY_ID_INVALID / SKY_ID_EMPTY。
     * RPC 未部署（404/PGRST202）时回退到 PATCH + 行数校验，保证旧环境仍可用。
     */
    private fun setSkyIdViaRpc(ctx: Context, skyId: String): String {
        val body = JSONObject().put("p_sky_id", skyId).toString()
        var token = accessTokenOrRefresh(ctx) ?: throw IllegalStateException("登录已过期，请重新登录")
        var result = rpcOnce(body, token)
        if (result.first == 401) {
            val fresh = refreshSession(ctx)
            if (fresh != null) {
                token = fresh
                result = rpcOnce(body, fresh)
            }
        }
        val raw = result.second
        if (result.first in 200..299) {
            val row = runCatching { JSONObject(raw) }.getOrNull()
            val saved = row?.let { optStringOrNull(it, "sky_id") }
            if (saved == null) throw IllegalStateException("光遇ID未写入数据库")
            return saved
        }
        val message = runCatching { JSONObject(raw).optString("message") }.getOrDefault("")
        when {
            message.contains("SKY_ID_TAKEN", true) -> throw SkyIdTakenException()
            message.contains("SKY_ID_ADMIN_ONLY", true) -> throw SkyIdImmutableException()
            message.contains("SKY_ID_INVALID", true) -> throw IllegalArgumentException("光遇ID格式不正确")
            message.contains("SKY_ID_EMPTY", true) -> throw IllegalArgumentException("光遇ID不能为空")
            message.contains("AUTH_REQUIRED", true) -> throw IllegalStateException("登录已过期，请重新登录")
            message.contains("PROFILE_NOT_FOUND", true) -> throw IllegalStateException("资料不存在，请先保存昵称")
            isUniqueViolation(raw) -> throw SkyIdTakenException()
        }
        // 旧环境没有该 RPC：回退到直接 PATCH，仍然校验返回行
        if (result.first == 404 || raw.contains("PGRST202")) {
            return patchSkyIdFallback(ctx, skyId)
        }
        throw IllegalStateException("设置光遇ID失败：${raw.take(200)}")
    }

    private fun rpcOnce(body: String, token: String): Pair<Int, String> {
        val request = Request.Builder()
            .url(baseUrl() + "/rest/v1/rpc/set_my_sky_id")
            .post(body.toRequestBody(jsonMedia))
            .addHeader("apikey", BuildConfig.SUPABASE_ANON_KEY)
            .addHeader("Authorization", "Bearer $token")
            .addHeader("Accept", "application/json")
            .addHeader("Content-Type", "application/json")
            .build()
        client.newCall(request).execute().use { response ->
            return response.code to response.body?.string().orEmpty()
        }
    }

    /** 兼容未部署 RPC 的旧库：PATCH sky_id 并校验 representation 里真的有新值。 */
    private fun patchSkyIdFallback(ctx: Context, skyId: String): String {
        val uid = currentUserId(ctx) ?: throw IllegalStateException("未登录")
        val updated = write(
            ctx,
            "/rest/v1/profiles?id=eq.${enc(uid)}",
            "PATCH",
            JSONObject().put("sky_id", skyId).toString(),
            "return=representation"
        )
        val arr = runCatching { JSONArray(updated) }.getOrElse { JSONArray() }
        if (arr.length() == 0) throw SkyIdImmutableException()
        val saved = optStringOrNull(arr.getJSONObject(0), "sky_id")
        if (saved != skyId) throw IllegalStateException("光遇ID未写入数据库")
        return saved
    }

    private fun existingSkyId(ctx: Context, uid: String): String? = runCatching {
        val arr = JSONArray(get(ctx, "/rest/v1/profiles?select=sky_id&id=eq.${enc(uid)}&limit=1"))
        if (arr.length() == 0) null else optStringOrNull(arr.getJSONObject(0), "sky_id")
    }.getOrNull()

    /** 读取当前用户资料；没有资料行返回 null。 */
    fun fetchMyProfile(ctx: Context, callback: (Result<ProfileHit?>) -> Unit) {
        executor.execute {
            val result = runCatching {
                val uid = currentUserId(ctx) ?: throw IllegalStateException("未登录")
                val arr = JSONArray(
                    get(
                        ctx,
                        "/rest/v1/profiles?select=id,nickname,sky_id,avatar_url&id=eq.${enc(uid)}&limit=1"
                    )
                )
                if (arr.length() == 0) null else arr.getJSONObject(0).toHit()
            }
            main.post { callback(result) }
        }
    }

    /** 按 UUID 取单个用户资料；通知横幅用它显示发送者昵称，缺失时回退 sky_id。 */
    fun fetchProfile(ctx: Context, userId: String, callback: (Result<ProfileHit?>) -> Unit) {
        executor.execute {
            val result = runCatching {
                val arr = JSONArray(
                    get(
                        ctx,
                        "/rest/v1/profiles?select=id,nickname,sky_id,avatar_url&id=eq.${enc(userId)}&limit=1"
                    )
                )
                if (arr.length() == 0) null else arr.getJSONObject(0).toHit()
            }
            main.post { callback(result) }
        }
    }

    /**
     * 上传头像到 Supabase Storage 的 avatars 公开桶，并把公开 URL 写回 profiles.avatar_url。
     *
     * 对象路径固定为 <uid>/avatar_<时间戳>.<ext>：每次都换新文件名，避免公开 URL 命中 CDN 旧图。
     * 上传走 storage 接口而不是 PostgREST，必须带用户 access token，Storage 的 RLS 才认得住身份。
     */
    fun uploadAvatar(
        ctx: Context,
        bytes: ByteArray,
        ext: String,
        callback: (Result<String>) -> Unit
    ) {
        executor.execute {
            val result = runCatching {
                // 先保证 token 有效（过期会被 Storage 判成 403/JWS invalid）
                var token = accessTokenOrRefresh(ctx)
                    ?: throw IllegalStateException("登录已过期，请重新登录")
                // 必须是登录用户 token：用 anon key 冒充会让 auth.uid() 为空，写入被 RLS 拒绝成 403
                val role = jwtPayload(token)?.optString("role").orEmpty()
                if (role != "authenticated") {
                    throw IllegalStateException("登录状态异常，请退出后重新登录")
                }
                // 目录必须来自 token 的 sub，确保与 auth.uid() 完全一致
                val uid = jwtSubject(token) ?: currentUserId(ctx)
                    ?: throw IllegalStateException("无法确定当前账号")

                val cleanExt = ext.lowercase(Locale.US).removePrefix(".").ifBlank { "jpg" }
                val mime = when (cleanExt) {
                    "png" -> "image/png"
                    "webp" -> "image/webp"
                    else -> "image/jpeg"
                }
                // 路径严格为 avatars/{uid}/文件名，绝不缺 uid 目录
                val objectPath = "$uid/avatar_${System.currentTimeMillis()}.$cleanExt"

                var upload = uploadObjectOnce("avatars/$objectPath", bytes, mime, token)
                if (upload.first == 401 || upload.first == 403 ||
                    (upload.first == 400 && upload.second.contains("\"statusCode\":\"403\""))
                ) {
                    // token 可能刚过期/被吊销，刷新后重试一次
                    val fresh = refreshSession(ctx)
                    if (fresh != null) {
                        token = fresh
                        upload = uploadObjectOnce("avatars/$objectPath", bytes, mime, fresh)
                    }
                }
                if (upload.first !in 200..299) {
                    throw IllegalStateException(storageErrorText(upload.first, upload.second))
                }

                val publicUrl = "${baseUrl()}/storage/v1/object/public/avatars/$objectPath"
                val updated = write(
                    ctx,
                    "/rest/v1/profiles?id=eq.${enc(uid)}",
                    "PATCH",
                    JSONObject().put("avatar_url", publicUrl).toString(),
                    prefer = "return=representation"
                )
                // RLS 静默拦截时 PostgREST 照样返回 204/空数组，必须校验真的写进去了
                val rows = runCatching { JSONArray(updated) }.getOrElse { JSONArray() }
                if (rows.length() == 0) {
                    throw IllegalStateException("头像已上传，但资料表未更新（profiles 更新策略或 grant 缺失）")
                }
                val saved = optStringOrNull(rows.getJSONObject(0), "avatar_url")
                if (saved != publicUrl) {
                    throw IllegalStateException("头像已上传，但资料表返回的地址不一致")
                }
                publicUrl
            }
            main.post { callback(result) }
        }
    }

    /** 上传单个 Storage 对象，返回 HTTP 状态码与响应原文。 */
    private fun uploadObjectOnce(
        bucketPath: String,
        bytes: ByteArray,
        mime: String,
        token: String
    ): Pair<Int, String> {
        val builder = Request.Builder()
            .url("${baseUrl()}/storage/v1/object/$bucketPath")
            .post(bytes.toRequestBody(mime.toMediaTypeOrNull()))
            .addHeader("apikey", BuildConfig.SUPABASE_ANON_KEY)
            .addHeader("Authorization", "Bearer $token")
            .addHeader("x-upsert", "false")
            .addHeader("Cache-Control", "no-cache")
        client.newCall(builder.build()).execute().use { response ->
            return response.code to response.body?.string().orEmpty()
        }
    }

    /** 把 Storage 返回的 JSON 里的 error / message 原文拼出来，便于定位而不是只看到状态码。 */
    private fun storageErrorText(code: Int, raw: String): String {
        val o = runCatching { JSONObject(raw) }.getOrNull()
        val detail = listOf(
            o?.optString("error").orEmpty(),
            o?.optString("message").orEmpty()
        ).filter { it.isNotBlank() }.joinToString(" / ")
        return if (detail.isBlank()) "HTTP $code：${raw.take(200)}" else "HTTP $code：$detail"
    }

    // ==================== 自定义表情 / GIF ====================

    /**
     * 上传一张表情图片/GIF 到 stickers 公开桶的本人目录，返回公开 URL。
     * 只上传文件，不写 user_stickers——写入由 [addSticker] 完成，方便失败时各自回滚。
     */
    fun uploadSticker(
        ctx: Context,
        bytes: ByteArray,
        ext: String,
        callback: (Result<String>) -> Unit
    ) {
        executor.execute {
            val result = runCatching {
                var token = accessTokenOrRefresh(ctx)
                    ?: throw IllegalStateException("登录已过期，请重新登录")
                val uid = jwtSubject(token) ?: currentUserId(ctx)
                    ?: throw IllegalStateException("无法确定当前账号")

                val cleanExt = ext.lowercase(Locale.US).removePrefix(".").ifBlank { "gif" }
                val mime = when (cleanExt) {
                    "png" -> "image/png"
                    "webp" -> "image/webp"
                    "gif" -> "image/gif"
                    else -> "image/jpeg"
                }
                val objectPath = "$uid/sticker_${System.currentTimeMillis()}.$cleanExt"

                var upload = uploadObjectOnce("stickers/$objectPath", bytes, mime, token)
                if (upload.first == 401 || upload.first == 403 ||
                    (upload.first == 400 && upload.second.contains("\"statusCode\":\"403\""))
                ) {
                    val fresh = refreshSession(ctx)
                    if (fresh != null) {
                        token = fresh
                        upload = uploadObjectOnce("stickers/$objectPath", bytes, mime, fresh)
                    }
                }
                if (upload.first !in 200..299) {
                    throw IllegalStateException("上传失败 ${storageErrorText(upload.first, upload.second)}")
                }
                "${baseUrl()}/storage/v1/object/public/stickers/$objectPath"
            }
            main.post { callback(result) }
        }
    }

    /** 把一条表情 URL 写入当前用户的 user_stickers。 */
    fun addSticker(ctx: Context, url: String, callback: (Result<Unit>) -> Unit) {
        executor.execute {
            val result = runCatching {
                val uid = currentUserId(ctx) ?: throw IllegalStateException("未登录")
                write(
                    ctx,
                    "/rest/v1/user_stickers",
                    "POST",
                    JSONObject().put("user_id", uid).put("url", url).toString(),
                    "return=minimal"
                )
                Unit
            }
            main.post { callback(result) }
        }
    }

    /** 读取当前用户的表情列表，按添加时间倒序。 */
    fun fetchStickers(ctx: Context, callback: (Result<List<UserSticker>>) -> Unit) {
        executor.execute {
            val result = runCatching {
                val uid = currentUserId(ctx) ?: throw IllegalStateException("未登录")
                val body = get(
                    ctx,
                    "/rest/v1/user_stickers?select=id,url,created_at&user_id=eq.$uid&order=created_at.desc&limit=200"
                )
                val arr = JSONArray(body)
                val list = ArrayList<UserSticker>()
                for (i in 0 until arr.length()) {
                    val row = arr.getJSONObject(i)
                    val url = row.optString("url")
                    if (url.isBlank()) continue
                    list.add(
                        UserSticker(
                            id = parseLongOrNull(row, "id") ?: continue,
                            url = url,
                            createdAt = row.optString("created_at")
                        )
                    )
                }
                list
            }
            main.post { callback(result) }
        }
    }

    /**
     * 删除当前用户的一个表情：先删 user_stickers 行，再尽力删桶里的对象。
     * Storage 删失败不影响本地刷新（对象留着只是占空间，不影响功能）。
     */
    fun deleteSticker(ctx: Context, sticker: UserSticker, callback: (Result<Unit>) -> Unit) {
        executor.execute {
            val result = runCatching {
                val uid = currentUserId(ctx) ?: throw IllegalStateException("未登录")
                val token = SessionStore.accessToken(ctx)?.takeIf { it.isNotBlank() }
                    ?: throw IllegalStateException("登录已过期")

                // 先删库记录（RLS 保证只能删自己的）
                val del = Request.Builder()
                    .url("${baseUrl()}/rest/v1/user_stickers?id=eq.${sticker.id}&user_id=eq.$uid")
                    .delete()
                    .addHeader("apikey", BuildConfig.SUPABASE_ANON_KEY)
                    .addHeader("Authorization", "Bearer $token")
                    .addHeader("Prefer", "return=minimal")
                    .build()
                client.newCall(del).execute().use { response ->
                    if (!response.isSuccessful) {
                        val text = response.body?.string().orEmpty()
                        throw IllegalStateException("删除失败 HTTP ${response.code}: ${text.take(200)}")
                    }
                }

                // 再尽力删 Storage 对象：从公开 URL 里取 object path
                val marker = "/storage/v1/object/public/stickers/"
                val objectPath = sticker.url.substringAfter(marker, "")
                if (objectPath.isNotBlank()) {
                    val storageDel = Request.Builder()
                        .url("${baseUrl()}/storage/v1/object/stickers/$objectPath")
                        .delete()
                        .addHeader("apikey", BuildConfig.SUPABASE_ANON_KEY)
                        .addHeader("Authorization", "Bearer $token")
                        .build()
                    client.newCall(storageDel).execute().use { it.close() }
                }
                Unit
            }
            main.post { callback(result) }
        }
    }

    /**
     * 注销账号：调用 security definer RPC 删除云端账号及全部业务数据。
     * 成功后调用方必须清本地会话并退出登录。
     */    // ================= 阶段十二：公告系统 + 管理员中心 =================

    data class Announcement(
        val id: String,
        val title: String,
        val content: String,
        val isActive: Boolean,
        val isPinned: Boolean,
        val createdAt: String
    )

    data class AdminUserRow(
        val userId: String,
        val nickname: String,
        val skyId: String,
        val role: String,
        val friendCount: Int,
        val messageCount: Int
    )

    data class GuestMessageRow(
        val id: String,
        val nickname: String,
        val content: String,
        val createdAt: String
    )

    private fun humanTime(raw: String): String =
        raw.take(16).replace('T', ' ')

    private fun parseAnnouncement(o: JSONObject): Announcement = Announcement(
        id = o.optString("id"),
        title = o.optString("title"),
        content = o.optString("content"),
        isActive = o.optBoolean("is_active", true),
        isPinned = o.optBoolean("is_pinned", false),
        createdAt = humanTime(o.optString("created_at"))
    )

    /**
     * 匿名可读 GET：公告横幅游客也要能看到，所以只带 apikey。
     * 有登录态时附带 Bearer，便于管理员读到已下架的公告。
     */
    private fun getPublic(ctx: Context, path: String): String {
        val token = SessionStore.accessToken(ctx)?.takeIf { it.isNotBlank() }
        val builder = Request.Builder()
            .url(baseUrl() + path)
            .addHeader("apikey", BuildConfig.SUPABASE_ANON_KEY)
            .addHeader("Accept", "application/json")
        if (token != null) builder.addHeader("Authorization", "Bearer $token")
        client.newCall(builder.get().build()).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (response.code !in 200..299) throw httpError(response.code, body)
            return body
        }
    }

    private fun deleteOnce(path: String, token: String): Pair<Int, String> {
        val request = Request.Builder()
            .url(baseUrl() + path)
            .delete()
            .addHeader("apikey", BuildConfig.SUPABASE_ANON_KEY)
            .addHeader("Authorization", "Bearer $token")
            .addHeader("Accept", "application/json")
            .build()
        client.newCall(request).execute().use { response ->
            return response.code to response.body?.string().orEmpty()
        }
    }

    private fun deleteRow(ctx: Context, path: String): String {
        var token = accessTokenOrRefresh(ctx).orEmpty()
        var result = deleteOnce(path, token)
        if (result.first == 401) {
            val fresh = refreshSession(ctx)
            if (fresh != null) {
                token = fresh
                result = deleteOnce(path, token)
            }
        }
        if (result.first !in 200..299) throw httpError(result.first, result.second)
        return result.second
    }

    private fun rpcOnceOf(name: String, body: String, token: String): Pair<Int, String> {
        val request = Request.Builder()
            .url(baseUrl() + "/rest/v1/rpc/" + name)
            .post(body.toRequestBody(jsonMedia))
            .addHeader("apikey", BuildConfig.SUPABASE_ANON_KEY)
            .addHeader("Authorization", "Bearer $token")
            .addHeader("Accept", "application/json")
            .addHeader("Content-Type", "application/json")
            .build()
        client.newCall(request).execute().use { response ->
            return response.code to response.body?.string().orEmpty()
        }
    }

    /** 通用 RPC：失败时由 httpError 抛出权限异常，供调用方区分越权。 */
    private fun rpcCall(ctx: Context, name: String, body: String = "{}"): String {
        var token = accessTokenOrRefresh(ctx).orEmpty()
        var result = rpcOnceOf(name, body, token)
        if (result.first == 401) {
            val fresh = refreshSession(ctx)
            if (fresh != null) {
                token = fresh
                result = rpcOnceOf(name, body, token)
            }
        }
        if (result.first !in 200..299) throw httpError(result.first, result.second)
        return result.second
    }

    /** 读公告。onlyActive=true 时只返回上架公告（首页横幅用）。 */
    fun fetchAnnouncements(
        ctx: Context,
        onlyActive: Boolean,
        callback: (Result<List<Announcement>>) -> Unit
    ) {
        executor.execute {
            val result = runCatching {
                val query = "/rest/v1/announcements?select=id,title,content,is_active,is_pinned,created_at" +
                    (if (onlyActive) "&is_active=eq.true" else "") +
                    "&order=is_pinned.desc,created_at.desc&limit=50"
                val arr = JSONArray(getPublic(ctx, query))
                val list = ArrayList<Announcement>(arr.length())
                for (i in 0 until arr.length()) list.add(parseAnnouncement(arr.getJSONObject(i)))
                list
            }
            main.post { callback(result) }
        }
    }

    /** 发布公告：后端 RLS 要求 is_admin()，普通用户会被 42501 拒绝。 */
    fun createAnnouncement(
        ctx: Context,
        title: String,
        content: String,
        pinned: Boolean,
        callback: (Result<Unit>) -> Unit
    ) {
        executor.execute {
            val payload = JSONObject()
                .put("title", title)
                .put("content", content)
                .put("is_active", true)
                .put("is_pinned", pinned)
                .toString()
            val result = runCatching {
                write(ctx, "/rest/v1/announcements", "POST", payload, "return=minimal")
                Unit
            }
            main.post { callback(result) }
        }
    }

    fun updateAnnouncement(
        ctx: Context,
        id: String,
        title: String,
        content: String,
        isActive: Boolean,
        isPinned: Boolean,
        callback: (Result<Unit>) -> Unit
    ) {
        executor.execute {
            val payload = JSONObject()
                .put("title", title)
                .put("content", content)
                .put("is_active", isActive)
                .put("is_pinned", isPinned)
                .toString()
            val result = runCatching {
                write(ctx, "/rest/v1/announcements?id=eq.$id", "PATCH", payload, "return=minimal")
                Unit
            }
            main.post { callback(result) }
        }
    }

    fun deleteAnnouncement(ctx: Context, id: String, callback: (Result<Unit>) -> Unit) {
        executor.execute {
            val result = runCatching {
                deleteRow(ctx, "/rest/v1/announcements?id=eq.$id")
                Unit
            }
            main.post { callback(result) }
        }
    }

    /** 管理员查看游客留言列表。 */
    fun fetchGuestMessages(ctx: Context, callback: (Result<List<GuestMessageRow>>) -> Unit) {
        executor.execute {
            val result = runCatching {
                val arr = JSONArray(
                    get(ctx, "/rest/v1/messages?select=id,nickname,content,created_at&order=created_at.desc&limit=200")
                )
                val list = ArrayList<GuestMessageRow>(arr.length())
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    list.add(
                        GuestMessageRow(
                            id = o.optString("id"),
                            nickname = o.optString("nickname"),
                            content = o.optString("content"),
                            createdAt = humanTime(o.optString("created_at"))
                        )
                    )
                }
                list
            }
            main.post { callback(result) }
        }
    }

    /** 管理员删除违规留言；普通用户会被 RLS 拒绝（影响 0 行或 42501）。 */
    fun deleteGuestMessage(ctx: Context, id: String, callback: (Result<Unit>) -> Unit) {
        executor.execute {
            val result = runCatching {
                deleteRow(ctx, "/rest/v1/messages?id=eq.$id")
                Unit
            }
            main.post { callback(result) }
        }
    }

    /** 管理员只读用户概览，走后端 security definer RPC，非管理员报 ADMIN_ONLY。 */
    fun fetchAdminUsers(ctx: Context, callback: (Result<List<AdminUserRow>>) -> Unit) {
        executor.execute {
            val result = runCatching {
                val arr = JSONArray(rpcCall(ctx, "admin_users_overview"))
                val list = ArrayList<AdminUserRow>(arr.length())
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    list.add(
                        AdminUserRow(
                            userId = o.optString("user_id"),
                            nickname = o.optString("nickname"),
                            skyId = o.optString("sky_id"),
                            role = o.optString("role"),
                            friendCount = o.optInt("friend_count", 0),
                            messageCount = o.optInt("message_count", 0)
                        )
                    )
                }
                list
            }
            main.post { callback(result) }
        }
    }

    fun deleteMyAccount(ctx: Context, callback: (Result<Unit>) -> Unit) {
        executor.execute {
            val result = runCatching {
                if (!SessionStore.isLoggedIn(ctx)) throw IllegalStateException("未登录")
                if (SessionStore.accessToken(ctx).isNullOrBlank()) {
                    throw IllegalStateException("登录已过期")
                }
                write(
                    ctx,
                    "/rest/v1/rpc/delete_my_account",
                    "POST",
                    JSONObject().toString(),
                    "return=minimal"
                )
                Unit
            }
            main.post { callback(result) }
        }
    }

    /** 昵称与光遇 ID 都齐备，才允许加好友 / 被搜索到。 */
    fun isProfileComplete(hit: ProfileHit?): Boolean =
        hit != null && !hit.nickname.isNullOrBlank() && !hit.skyId.isNullOrBlank()

    /**
     * 保证当前登录用户在 profiles 表里有资料行。
     * 昵称 / 光遇 ID 优先取注册时写入的 user_metadata；缺失时昵称回退邮箱前缀，光遇 ID 留空由用户手动完善。
     * 幂等：已存在则只在缺字段时补写。
     */
    fun ensureProfile(ctx: Context, callback: ((Result<ProfileHit>) -> Unit)? = null) {
        executor.execute {
            val result = runCatching {
                val uid = currentUserId(ctx) ?: throw IllegalStateException("未登录")
                val meta = authMetadata(ctx)
                val metaNick = meta?.let { optStringOrNull(it, "nickname") }.orEmpty().trim()
                val metaSky = meta?.let { optStringOrNull(it, "sky_id") }.orEmpty().trim()
                val arr = JSONArray(
                    get(
                        ctx,
                        "/rest/v1/profiles?select=id,nickname,sky_id,avatar_url&id=eq.${enc(uid)}&limit=1"
                    )
                )
                if (arr.length() > 0) {
                    val hit = arr.getJSONObject(0).toHit()
                    val nick = hit.nickname?.takeIf { it.isNotBlank() } ?: metaNick
                    val sky = hit.skyId?.takeIf { it.isNotBlank() } ?: metaSky
                    if (isProfileComplete(ProfileHit(uid, nick, sky, hit.avatarUrl))) {
                        // 缺字段但 metadata 里有，补写一次
                        if (nick != hit.nickname || sky != hit.skyId) {
                            runCatching {
                                saveProfileRow(ctx, uid, nick.orEmpty(), sky?.takeIf { it.isNotBlank() })
                            }
                        }
                        hit.copy(nickname = nick, skyId = sky)
                    } else {
                        if (sky.isNullOrBlank()) {
                            // 老账号缺少年光遇ID：不猜值，交给用户在「我」页面完善
                            hit.copy(nickname = nick)
                        } else {
                            runCatching { saveProfileRow(ctx, uid, nick.orEmpty(), sky) }
                            hit.copy(nickname = nick, skyId = sky)
                        }                    }
                } else {
                    val nick = metaNick.ifBlank {
                        SessionStore.email(ctx).orEmpty().substringBefore("@").ifBlank { "星空旅人" }
                    }
                    val sky = metaSky
                    val created = runCatching {
                        val payload = JSONObject().put("id", uid).put("nickname", nick)
                        if (sky.isNotBlank()) payload.put("sky_id", sky)
                        write(ctx, "/rest/v1/profiles", "POST", payload.toString(), "return=minimal")
                        ProfileHit(uid, nick, sky.ifBlank { null }, null)
                    }.getOrElse {
                        // 表要求 sky_id 非空时用派生值兜底，保证资料行能建立
                        val fallback = defaultSkyId(uid)
                        runCatching { saveProfileRow(ctx, uid, nick, fallback) }
                        ProfileHit(uid, nick, fallback, null)
                    }
                    created
                }
            }
            if (callback != null) main.post { callback(result) }
        }
    }

    /** 唯一允许修改光遇 ID 的管理员账号；数据库 set_my_sky_id 内有同一份白名单。 */
    private const val ADMIN_EMAIL = "root@sky.com"
}

