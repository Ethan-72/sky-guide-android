package com.ethan72.skyguide.fragments

import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.ethan72.skyguide.R
import com.ethan72.skyguide.SessionStore
import com.ethan72.skyguide.SupabaseSocialApi

/** 底部 Tab「好友」：展示 status='accepted' 的好友。 */
class FriendsFragment : Fragment(R.layout.fragment_friends) {

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val emptyView = view.findViewById<TextView>(R.id.tvEmptyFriends)
        val recyclerView = view.findViewById<RecyclerView>(R.id.rvFriends)
        val addButton = view.findViewById<Button>(R.id.btnAddFriend)

        addButton.setOnClickListener {
            Toast.makeText(requireContext(), R.string.toast_add_friend_wip, Toast.LENGTH_SHORT).show()
        }

        val adapter = FriendAdapter()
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
        SupabaseSocialApi.fetchAcceptedFriends(requireContext()) { result ->
            if (!isAdded || getView() == null) return@fetchAcceptedFriends
            val friends = result.getOrNull()
            if (friends == null) {
                showEmpty(getString(R.string.load_failed_social))
                return@fetchAcceptedFriends
            }
            adapter.submit(friends)
            if (friends.isEmpty()) {
                showEmpty(getString(R.string.empty_friends))
            } else {
                showEmpty("")
            }
        }
    }
}
