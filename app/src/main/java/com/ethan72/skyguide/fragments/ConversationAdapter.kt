package com.ethan72.skyguide.fragments

import com.ethan72.skyguide.ReadMarks

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.ethan72.skyguide.AvatarLoader
import com.ethan72.skyguide.ChatConversation
import com.ethan72.skyguide.ChatText
import com.ethan72.skyguide.R
import com.ethan72.skyguide.UnreadBadgeCenter

/** 消息 Tab 的会话列表适配器：一行 = 一个聊天对象。 */
class ConversationAdapter(
    private val onClick: (ChatConversation) -> Unit
) : RecyclerView.Adapter<ConversationAdapter.ViewHolder>() {

    private companion object {
        /** 会话列表一行的摘要长度上限（字素簇），超长消息不再整条绑定到 TextView。 */
        const val PREVIEW_LIMIT = 60
    }

    private val items = mutableListOf<ChatConversation>()

    fun submit(list: List<ChatConversation>) {
        items.clear()
        items.addAll(list)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_conversation, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount(): Int = items.size

    inner class ViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val tvAvatar: TextView = itemView.findViewById(R.id.tvAvatar)
        private val ivAvatar: ImageView = itemView.findViewById(R.id.ivAvatar)
        private val tvPeerName: TextView = itemView.findViewById(R.id.tvPeerName)
        private val tvTime: TextView = itemView.findViewById(R.id.tvTime)
        private val tvLastMessage: TextView = itemView.findViewById(R.id.tvLastMessage)
        private val vUnread: View = itemView.findViewById(R.id.vUnread)

        fun bind(item: ChatConversation) {
            val name = item.nickname?.takeIf { it.isNotBlank() }
                ?: item.skyId?.takeIf { it.isNotBlank() }
                ?: item.peerId.take(8)
            tvPeerName.text = name
            tvAvatar.text = ChatText.firstGrapheme(name)
            val url = item.avatarUrl?.takeIf { it.isNotBlank() }
            tvAvatar.visibility = View.VISIBLE
            ivAvatar.setImageDrawable(null)
            if (url != null) {
                ivAvatar.visibility = View.VISIBLE
                AvatarLoader.load(ivAvatar, url) {
                    tvAvatar.visibility = View.GONE
                }
            } else {
                ivAvatar.visibility = View.GONE
            }
            // 列表只做展示层摘要：压成单行、按字素簇安全截断，避免超长正文整条绑定到 TextView
            // 正文/库里数据不受影响；纯零宽或纯换行消息在这里统一显示占位，不留看不见的空白行
            tvLastMessage.text = ChatText.preview(item.lastMessage, PREVIEW_LIMIT) ?: "…"
            tvTime.text = formatTime(item.lastAt)
            // 会话红点与底部 Tab 角标共用 UnreadBadgeCenter 这一份数据，两处永远一致；
            // ReadMarks 只作离线兜底（服务端统计还没回来时不至于完全没红点）
            val unread = UnreadBadgeCenter.hasUnread(item.peerId) ||
                ReadMarks.isUnread(itemView.context, item.peerId, item.lastAt)
            vUnread.visibility = if (unread) View.VISIBLE else View.GONE
            itemView.setOnClickListener { onClick(item) }
        }
    }

    private fun formatTime(raw: String): String = when {
        raw.length >= 16 -> raw.substring(0, 16).replace('T', ' ')
        raw.length >= 10 -> raw.substring(0, 10)
        else -> raw
    }
}
