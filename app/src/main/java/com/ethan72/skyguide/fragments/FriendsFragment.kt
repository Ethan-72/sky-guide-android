package com.ethan72.skyguide.fragments

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.ethan72.skyguide.ChatActivity
import com.ethan72.skyguide.ChatText
import com.ethan72.skyguide.FriendItem
import com.ethan72.skyguide.FriendRequest
import com.ethan72.skyguide.R
import com.ethan72.skyguide.ScanAddActivity
import com.ethan72.skyguide.SessionStore
import com.ethan72.skyguide.SupabaseSocialApi
import com.ethan72.skyguide.UnreadBadgeCenter

/**
 * 底部 Tab「好友」：
 * 1) 右上角「添加好友」展开星空 ID 搜索，搜到后可发送申请；
 * 2) 顶部展示别人发来的 pending 申请，可一键同意；
 * 3) 下方是 accepted 好友列表，点进去就是聊天。
 */
class FriendsFragment : Fragment(R.layout.fragment_friends) {

    private lateinit var rootView: View
    private lateinit var adapter: FriendAdapter
    private lateinit var emptyView: TextView
    private lateinit var boxSearch: View
    private lateinit var boxRequests: LinearLayout
    private lateinit var tvRequestsTitle: TextView
    private lateinit var tvRequestsBadge: TextView

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        rootView = view
        emptyView = view.findViewById(R.id.tvEmptyFriends)
        boxSearch = view.findViewById(R.id.boxSearch)
        boxRequests = view.findViewById(R.id.boxRequests)
        tvRequestsTitle = view.findViewById(R.id.tvRequestsTitle)
        tvRequestsBadge = view.findViewById(R.id.tvRequestsBadge)

        adapter = FriendAdapter(
            onClick = { item ->
                val intent = Intent(requireContext(), ChatActivity::class.java)
                intent.putExtra(ChatActivity.EXTRA_PEER_ID, item.peerId)
                intent.putExtra(ChatActivity.EXTRA_PEER_NAME, item.nickname.orEmpty())
                intent.putExtra(ChatActivity.EXTRA_PEER_SKY, item.skyId.orEmpty())
                startActivity(intent)
            },
            onLongClick = { item -> confirmDeleteFriend(item) }
        )
        val recyclerView = view.findViewById<RecyclerView>(R.id.rvFriends)
        recyclerView.layoutManager = LinearLayoutManager(requireContext())
        recyclerView.adapter = adapter

        // 扫一扫：从好友页右上角进入，相机权限在扫码页内动态申请
        view.findViewById<View>(R.id.btnScan).setOnClickListener {
            if (!SessionStore.isLoggedIn(requireContext())) {
                Toast.makeText(requireContext(), R.string.scan_login_required, Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            startActivity(Intent(requireContext(), ScanAddActivity::class.java))
        }

        view.findViewById<Button>(R.id.btnAddFriend).setOnClickListener {
            boxSearch.visibility = if (boxSearch.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }
        view.findViewById<Button>(R.id.btnSearchFriend).setOnClickListener { doSearch() }
        view.findViewById<Button>(R.id.btnSendRequest).setOnClickListener { doSendRequest() }

        if (!SessionStore.isLoggedIn(requireContext())) {
            showEmpty(getString(R.string.login_required_social))
            boxSearch.visibility = View.GONE
            UnreadBadgeCenter.setPendingRequests(0)
            return
        }

        showEmpty("")
        loadFriends()
        loadRequests()
    }

    override fun onResume() {
        selfProfileCache = null
        super.onResume()
        if (isAdded && SessionStore.isLoggedIn(requireContext())) {
            loadFriends()
            loadRequests()
            UnreadBadgeCenter.refreshPendingRequests(requireContext())
        }
    }

    private fun loadFriends() {
        SupabaseSocialApi.fetchAcceptedFriends(requireContext()) { result ->
            if (!isAdded || view == null) return@fetchAcceptedFriends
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

    private fun loadRequests() {
        SupabaseSocialApi.fetchIncomingRequests(requireContext()) { result ->
            if (!isAdded || view == null) return@fetchIncomingRequests
            val requests = result.getOrNull().orEmpty()
            renderRequests(requests)
        }
    }

    private fun renderRequests(requests: List<FriendRequest>) {
        boxRequests.removeAllViews()
        val count = requests.size
        tvRequestsTitle.visibility = if (count == 0) View.GONE else View.VISIBLE
        tvRequestsBadge.visibility = if (count == 0) View.GONE else View.VISIBLE
        tvRequestsBadge.text = getString(R.string.friend_requests_count, count)
        // 底部「好友」Tab 角标与会话列表同源：统一由 UnreadBadgeCenter 渲染
        UnreadBadgeCenter.setPendingRequests(count)

        requests.forEach { request ->
            val row = LayoutInflater.from(requireContext())
                .inflate(R.layout.item_request, boxRequests, false)
            val name = request.nickname?.takeIf { it.isNotBlank() }
                ?: request.skyId?.takeIf { it.isNotBlank() }
                ?: request.fromId.take(8)
            row.findViewById<TextView>(R.id.tvAvatar).text = ChatText.firstGrapheme(name)
            row.findViewById<TextView>(R.id.tvRequestName).text = name
            row.findViewById<TextView>(R.id.tvRequestSkyId).text = if (request.skyId.isNullOrBlank()) {
                getString(R.string.friend_sky_id_empty)
            } else {
                getString(R.string.friend_sky_id, request.skyId)
            }
            row.findViewById<Button>(R.id.btnAccept).setOnClickListener {
                accept(request)
            }
            row.findViewById<Button>(R.id.btnReject).setOnClickListener {
                confirmDecline(request)
            }
            boxRequests.addView(row)
        }
    }

    private fun accept(request: FriendRequest) {
        SupabaseSocialApi.acceptRequest(requireContext(), request.id) { result ->
            if (!isAdded) return@acceptRequest
            if (result.isSuccess) {
                Toast.makeText(requireContext(), R.string.friend_request_accepted, Toast.LENGTH_SHORT).show()
                loadRequests()
                loadFriends()
            } else {
                Toast.makeText(requireContext(), R.string.load_failed_social, Toast.LENGTH_SHORT).show()
            }
        }
    }

    /** 拒绝申请：二次确认后删除对方那条 pending 记录，刷新列表与红点。 */
    private fun confirmDecline(request: FriendRequest) {
        val name = request.nickname?.takeIf { it.isNotBlank() }
            ?: request.skyId?.takeIf { it.isNotBlank() }
            ?: request.fromId.take(8)
        AlertDialog.Builder(requireContext())
            .setTitle(R.string.friend_decline_confirm_title)
            .setMessage(getString(R.string.friend_decline_confirm_message) + "\n\n" + name)
            .setNegativeButton(R.string.action_back, null)
            .setPositiveButton(R.string.friend_reject) { _, _ -> decline(request) }
            .show()
    }

    private fun decline(request: FriendRequest) {
        SupabaseSocialApi.declineRequest(requireContext(), request.id) { result ->
            if (!isAdded) return@declineRequest
            if (result.isSuccess) {
                Toast.makeText(requireContext(), R.string.friend_declined_done, Toast.LENGTH_SHORT).show()
                loadRequests()
            } else {
                val msg = result.exceptionOrNull()?.message
                    ?: getString(R.string.load_failed_social)
                Toast.makeText(
                    requireContext(),
                    getString(R.string.friend_decline_failed, msg),
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    private fun doSearch() {
        if (blockedByProfile()) return
        val keyword = rootView.findViewById<EditText>(R.id.etSkyId).text.toString().trim()
        if (keyword.isBlank()) {
            Toast.makeText(requireContext(), R.string.friend_search_hint, Toast.LENGTH_SHORT).show()
            return
        }
        SupabaseSocialApi.searchBySkyId(requireContext(), keyword) { result ->
            if (!isAdded || view == null) return@searchBySkyId
            val card = rootView.findViewById<View>(R.id.cardSearchResult)
            val hit = result.getOrNull()
            if (hit == null) {
                card.visibility = View.GONE
                val text = if (result.isFailure) R.string.load_failed_social else R.string.friend_search_empty
                Toast.makeText(requireContext(), text, Toast.LENGTH_SHORT).show()
                return@searchBySkyId
            }
            card.visibility = View.VISIBLE
            rootView.findViewById<View>(R.id.btnSendRequest).isEnabled = true
            val name = hit.nickname?.takeIf { it.isNotBlank() }
                ?: hit.skyId?.takeIf { it.isNotBlank() }
                ?: hit.id.take(8)
            rootView.findViewById<TextView>(R.id.tvResultAvatar).text = ChatText.firstGrapheme(name)
            rootView.findViewById<TextView>(R.id.tvResultName).text = name
            rootView.findViewById<TextView>(R.id.tvResultSkyId).text = if (hit.skyId.isNullOrBlank()) {
                getString(R.string.friend_sky_id_empty)
            } else {
                getString(R.string.friend_sky_id, hit.skyId)
            }
            val isSelf = hit.id == SessionStore.userId(requireContext())
            val sendButton = rootView.findViewById<Button>(R.id.btnSendRequest)
            if (isSelf) {
                sendButton.isEnabled = false
                sendButton.text = getString(R.string.friend_self)
                pendingTargetId = null
                Toast.makeText(requireContext(), R.string.friend_self_not_allowed, Toast.LENGTH_SHORT).show()
                return@searchBySkyId
            }
            // 先确认关系状态：已是好友 / 已申请 / 对方已申请 都不再允许重复发送
            sendButton.isEnabled = false
            sendButton.text = getString(R.string.friend_send_request)
            pendingTargetId = null
            SupabaseSocialApi.fetchFriendState(requireContext(), hit.id) { stateResult ->
                if (!isAdded || view == null) return@fetchFriendState
                when (stateResult.getOrNull()) {
                    null -> {
                        sendButton.isEnabled = false
                        Toast.makeText(
                            requireContext(),
                            R.string.friend_state_check_failed,
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                    SupabaseSocialApi.FriendState.ACCEPTED -> {
                        sendButton.isEnabled = false
                        sendButton.text = getString(R.string.friend_already_friend)
                        Toast.makeText(
                            requireContext(),
                            R.string.friend_already_friend,
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                    SupabaseSocialApi.FriendState.PENDING_OUT -> {
                        sendButton.isEnabled = false
                        sendButton.text = getString(R.string.friend_request_already_sent)
                        Toast.makeText(
                            requireContext(),
                            R.string.friend_request_already_sent,
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                    SupabaseSocialApi.FriendState.PENDING_IN -> {
                        sendButton.isEnabled = false
                        sendButton.text = getString(R.string.friend_request_incoming)
                        Toast.makeText(
                            requireContext(),
                            R.string.friend_request_incoming,
                            Toast.LENGTH_LONG
                        ).show()
                    }
                    else -> {
                        sendButton.isEnabled = true
                        sendButton.text = getString(R.string.friend_send_request)
                        pendingTargetId = hit.id
                    }
                }
            }
        }
    }

    private var pendingTargetId: String? = null

    private fun doSendRequest() {
        val target = pendingTargetId ?: return
        SupabaseSocialApi.sendFriendRequest(requireContext(), target) { result ->
            if (!isAdded) return@sendFriendRequest
            if (result.isSuccess) {
                Toast.makeText(requireContext(), R.string.friend_request_sent, Toast.LENGTH_SHORT).show()
                rootView.findViewById<View>(R.id.cardSearchResult).visibility = View.GONE
                rootView.findViewById<View>(R.id.etSkyId).let { (it as EditText).setText("") }
                pendingTargetId = null
            } else {
                val msg = result.exceptionOrNull()?.message
                    ?: getString(R.string.load_failed_social)
                Toast.makeText(
                    requireContext(),
                    getString(R.string.friend_request_send_failed, msg),
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    /** 长按好友：二次确认后删除双方好友关系（不可逆）。 */
    private fun confirmDeleteFriend(item: FriendItem) {
        val name = item.nickname?.takeIf { it.isNotBlank() }
            ?: item.skyId?.takeIf { it.isNotBlank() }
            ?: item.peerId.take(8)
        AlertDialog.Builder(requireContext())
            .setTitle(R.string.friend_delete_title)
            .setMessage(getString(R.string.friend_delete_confirm, name))
            .setNegativeButton(R.string.action_back, null)
            .setPositiveButton(R.string.friend_delete_ok) { _, _ ->
                SupabaseSocialApi.deleteFriend(requireContext(), item.peerId) { result ->
                    if (!isAdded) return@deleteFriend
                    if (result.isSuccess) {
                        Toast.makeText(requireContext(), R.string.friend_deleted, Toast.LENGTH_SHORT).show()
                        loadFriends()
                    } else {
                        val msg = result.exceptionOrNull()?.message
                            ?: getString(R.string.load_failed_social)
                        Toast.makeText(requireContext(), msg, Toast.LENGTH_LONG).show()
                    }
                }
            }
            .show()
    }

    private fun showEmpty(text: CharSequence) {
        emptyView.text = text
        emptyView.visibility = if (text.isBlank()) View.GONE else View.VISIBLE
    }

    private var selfProfileCache: Boolean? = null

    /**
     * 未完善昵称 + 光遇 ID 的用户不允许加好友。
     * 返回 true 表示本次操作被拦截；缓存未知时先异步检查并拦截本次操作。
     */
    private fun blockedByProfile(): Boolean {
        val cached = selfProfileCache
        if (cached != null) {
            if (!cached) {
                Toast.makeText(requireContext(), R.string.profile_required_for_friend, Toast.LENGTH_SHORT).show()
            }
            return !cached
        }
        SupabaseSocialApi.fetchMyProfile(requireContext()) { result ->
            if (!isAdded) return@fetchMyProfile
            val ready = SupabaseSocialApi.isProfileComplete(result.getOrNull())
            selfProfileCache = ready
            if (!ready) {
                Toast.makeText(requireContext(), R.string.profile_required_for_friend, Toast.LENGTH_SHORT).show()
            }
        }
        return true
    }
}
