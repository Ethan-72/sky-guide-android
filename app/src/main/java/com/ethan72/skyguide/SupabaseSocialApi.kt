package com.ethan72.skyguide

import android.content.Context
import android.os.Handler
import android.os.Looper
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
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
}
