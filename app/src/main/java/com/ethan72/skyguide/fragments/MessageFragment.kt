package com.ethan72.skyguide.fragments

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.ethan72.skyguide.ChatActivity
import com.ethan72.skyguide.R
import com.ethan72.skyguide.SessionStore
import com.ethan72.skyguide.SupabaseSocialApi
import com.ethan72.skyguide.UnreadBadgeCenter

/** 底部 Tab「消息」：按聊天对象聚合的最新会话列表，点进去就是真实聊天页。 */
class MessageFragment : Fragment(R.layout.fragment_message) {

    private var adapter: ConversationAdapter? = null
    private var emptyView: TextView? = null
    private var announceBanner: View? = null

    /** 未读状态变化时重绘列表红点，跟着 UnreadBadgeCenter 的行动。 */
    private val listener: () -> Unit = {
        if (isAdded) adapter?.notifyDataSetChanged()
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val empty = view.findViewById<TextView>(R.id.tvEmptyMessages)
        val recyclerView = view.findViewById<RecyclerView>(R.id.rvConversations)
        emptyView = empty
        announceBanner = view.findViewById(R.id.announceBanner)

        val listAdapter = ConversationAdapter { conversation ->
            val intent = Intent(requireContext(), ChatActivity::class.java)
            intent.putExtra(ChatActivity.EXTRA_PEER_ID, conversation.peerId)
            intent.putExtra(ChatActivity.EXTRA_PEER_NAME, conversation.nickname.orEmpty())
            intent.putExtra(ChatActivity.EXTRA_PEER_SKY, conversation.skyId.orEmpty())
            startActivity(intent)
        }
        adapter = listAdapter
        recyclerView.layoutManager = LinearLayoutManager(requireContext())
        recyclerView.adapter = listAdapter

        loadConversations()
        refreshAnnouncementBanner()
    }

    /**
     * 每次切回消息 Tab 都重新拉取：从聊天页发完消息返回后要看到最新会话。
     * Fragment 用 add + hide/show 复用，onResume 会在切 Tab 时触发。
     */
    override fun onResume() {
        super.onResume()
        listener?.let { UnreadBadgeCenter.addListener(it) }
        loadConversations()
        // 服务端未读统计刷新：会话红点与底部 Tab 角标用同一份数据，避免两处不一致
        UnreadBadgeCenter.refreshFromServer(requireContext())
        // 管理员随时可能发/下架公告，切回 Tab 时刷新一次横幅
        refreshAnnouncementBanner()
    }

    override fun onPause() {
        super.onPause()
        listener?.let { UnreadBadgeCenter.removeListener(it) }
    }

    /**
     * 公告横幅：只拉 is_active=true 的公告，置顶排前面（后端已排序）。
     * 没有公告时整块 GONE，不显示空占位；点横幅看完整内容。
     */
    private fun refreshAnnouncementBanner() {
        val ctx = context ?: return
        val banner = announceBanner ?: return
        SupabaseSocialApi.fetchAnnouncements(ctx, true) { result ->
            if (!isAdded) return@fetchAnnouncements
            val item = result.getOrNull()?.firstOrNull()
            if (item == null) {
                banner.visibility = View.GONE
                return@fetchAnnouncements
            }
            val titleView = banner.findViewById<TextView>(R.id.tvAnnounceTitle)
            val bodyView = banner.findViewById<TextView>(R.id.tvAnnounceBody)
            titleView.text = if (item.isPinned) "\u7f6e\u9876 \u00b7 " + item.title else item.title
            bodyView.text = item.content
            banner.visibility = View.VISIBLE
            banner.setOnClickListener {
                AlertDialog.Builder(ctx)
                    .setTitle(item.title)
                    .setMessage(item.content)
                    .setPositiveButton(R.string.action_got_it, null)
                    .show()
            }
        }
    }

    private fun showEmpty(text: CharSequence) {
        val view = emptyView ?: return
        view.text = text
        view.visibility = if (text.isBlank()) View.GONE else View.VISIBLE
    }

    private fun loadConversations() {
        val ctx = context ?: return
        if (!SessionStore.isLoggedIn(ctx)) {
            showEmpty(getString(R.string.login_required_social))
            return
        }

        showEmpty("")
        SupabaseSocialApi.fetchConversations(ctx) { result ->
            if (!isAdded || view == null) return@fetchConversations
            val conversations = result.getOrNull()
            if (conversations == null) {
                showEmpty(getString(R.string.load_failed_social))
                return@fetchConversations
            }
            adapter?.submit(conversations)
            if (conversations.isEmpty()) {
                showEmpty(getString(R.string.empty_messages))
            } else {
                showEmpty("")
            }
        }
    }
}
