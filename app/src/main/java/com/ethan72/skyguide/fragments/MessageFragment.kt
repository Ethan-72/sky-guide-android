package com.ethan72.skyguide.fragments

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.ethan72.skyguide.ChatActivity
import com.ethan72.skyguide.R
import com.ethan72.skyguide.SessionStore
import com.ethan72.skyguide.SupabaseSocialApi

/** 底部 Tab「消息」：按聊天对象聚合的最新会话列表，点进去就是真实聊天页。 */
class MessageFragment : Fragment(R.layout.fragment_message) {

    private var adapter: ConversationAdapter? = null
    private var emptyView: TextView? = null

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val empty = view.findViewById<TextView>(R.id.tvEmptyMessages)
        val recyclerView = view.findViewById<RecyclerView>(R.id.rvConversations)
        emptyView = empty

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
    }

    /**
     * 每次切回消息 Tab 都重新拉取：从聊天页发完消息返回后要看到最新会话。
     * Fragment 用 add + hide/show 复用，onResume 会在切 Tab 时触发。
     */
    override fun onResume() {
        super.onResume()
        loadConversations()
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
