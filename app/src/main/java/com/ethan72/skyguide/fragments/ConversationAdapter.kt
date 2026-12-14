package com.ethan72.skyguide.fragments

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.ethan72.skyguide.AvatarLoader
import com.ethan72.skyguide.ChatConversation
import com.ethan72.skyguide.R

/** 消息 Tab 的会话列表适配器：一行 = 一个聊天对象。 */
class ConversationAdapter(
    private val onClick: (ChatConversation) -> Unit
) : RecyclerView.Adapter<ConversationAdapter.ViewHolder>() {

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

        fun bind(item: ChatConversation) {
            val name = item.nickname?.takeIf { it.isNotBlank() }
                ?: item.skyId?.takeIf { it.isNotBlank() }
                ?: item.peerId.take(8)
            tvPeerName.text = name
            tvAvatar.text = name.take(1).uppercase().ifBlank { "?" }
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
            // 会话列表只把换行换成空格，绝不 trim/清洗正文，避免零宽字符或纯换行消息被当成空消息
            tvLastMessage.text = item.lastMessage.let {
                if (it.isEmpty()) "…" else it.replace('\r', ' ').replace('\n', ' ')
            }
            tvTime.text = formatTime(item.lastAt)
            itemView.setOnClickListener { onClick(item) }
        }
    }

    private fun formatTime(raw: String): String = when {
        raw.length >= 16 -> raw.substring(0, 16).replace('T', ' ')
        raw.length >= 10 -> raw.substring(0, 10)
        else -> raw
    }
}
