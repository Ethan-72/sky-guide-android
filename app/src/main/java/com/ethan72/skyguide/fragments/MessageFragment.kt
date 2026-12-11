package com.ethan72.skyguide.fragments

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.ethan72.skyguide.ChatActivity
import com.ethan72.skyguide.R
import com.ethan72.skyguide.SessionStore
import com.ethan72.skyguide.SupabaseSocialApi

/** 底部 Tab「消息」：按聊天对象聚合的最新会话列表，点进去就是真实聊天页。 */
class MessageFragment : Fragment(R.layout.fragment_message) {

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val emptyView = view.findViewById<TextView>(R.id.tvEmptyMessages)
        val recyclerView = view.findViewById<RecyclerView>(R.id.rvConversations)

        val adapter = ConversationAdapter { conversation ->
            val intent = Intent(requireContext(), ChatActivity::class.java)
            intent.putExtra(ChatActivity.EXTRA_PEER_ID, conversation.peerId)
            intent.putExtra(ChatActivity.EXTRA_PEER_NAME, conversation.nickname.orEmpty())
            intent.putExtra(ChatActivity.EXTRA_PEER_SKY, conversation.skyId.orEmpty())
            startActivity(intent)
        }
        recyclerView.layoutManager = LinearLayoutManager(requireContext())
        recyclerView.adapter = adapter

        fun showEmpty(text: CharSequence) {
            emptyView.text = text
            emptyView.visibility = if (text.isBlank()) View.GONE else View.VISIBLE
        }

        if (!SessionStore.isLoggedIn(requireContext())) {
            showEmpty(getString(R.string.login_required_social))
            return
        }

        showEmpty("")
        SupabaseSocialApi.fetchConversations(requireContext()) { result ->
            if (!isAdded || view == null) return@fetchConversations
            val conversations = result.getOrNull()
            if (conversations == null) {
                showEmpty(getString(R.string.load_failed_social))
                return@fetchConversations
            }
            adapter.submit(conversations)
            if (conversations.isEmpty()) {
                showEmpty(getString(R.string.empty_messages))
            } else {
                showEmpty("")
            }
        }
    }
}
