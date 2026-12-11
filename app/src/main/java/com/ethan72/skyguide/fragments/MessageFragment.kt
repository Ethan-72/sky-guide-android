package com.ethan72.skyguide.fragments

import android.os.Bundle
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.ethan72.skyguide.R
import com.ethan72.skyguide.SessionStore
import com.ethan72.skyguide.SupabaseSocialApi

/** 底部 Tab「消息」：按聊天对象聚合的最新会话列表。 */
class MessageFragment : Fragment(R.layout.fragment_message) {

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val emptyView = view.findViewById<TextView>(R.id.tvEmptyMessages)
        val recyclerView = view.findViewById<RecyclerView>(R.id.rvConversations)

        val adapter = ConversationAdapter { _ ->
            Toast.makeText(requireContext(), R.string.toast_chat_room, Toast.LENGTH_SHORT).show()
        }
        recyclerView.layoutManager = LinearLayoutManager(requireContext())
        recyclerView.adapter = adapter

        fun showEmpty(text: CharSequence) {
            emptyView.text = text
            emptyView.visibility = if (text.isBlank()) View.GONE else View.VISIBLE
        }

        // 游客态不发任何网络请求，只给居中提示
        if (!SessionStore.isLoggedIn(requireContext())) {
            showEmpty(getString(R.string.login_required_social))
            return
        }

        showEmpty("")
        SupabaseSocialApi.fetchConversations(requireContext()) { result ->
            if (!isAdded || getView() == null) return@fetchConversations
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
