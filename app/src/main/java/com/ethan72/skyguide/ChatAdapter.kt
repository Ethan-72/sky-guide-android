package com.ethan72.skyguide

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

/** 聊天消息适配器：我发的靠右、对方发的靠左。 */
class ChatAdapter(private val meId: String) : RecyclerView.Adapter<ChatAdapter.Holder>() {

    private val items = mutableListOf<SocialMessage>()

    fun submit(list: List<SocialMessage>): Boolean {
        if (items.size == list.size && items.map { it.id } == list.map { it.id }) return false
        items.clear()
        items.addAll(list)
        notifyDataSetChanged()
        return true
    }

    /**
     * 实时插入一条消息（Realtime 推送用）。按 id 去重，按 created_at 归位，
     * 只刷新插入的那一行，避免整表重绘导致列表闪烁。
     * @return 真正插入返回 true，重复消息返回 false。
     */
    fun append(msg: SocialMessage): Boolean {
        if (items.any { it.id == msg.id }) return false
        val firstLater = items.indexOfFirst { it.createdAt > msg.createdAt }
        val pos = if (firstLater < 0) items.size else firstLater
        items.add(pos, msg)
        notifyItemInserted(pos)
        if (pos > 0 && items[pos - 1].createdAt == msg.createdAt) notifyItemChanged(pos)
        return true
    }

    fun size(): Int = items.size

    override fun getItemViewType(position: Int): Int =
        if (items[position].senderId == meId) TYPE_ME else TYPE_OTHER

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val layout = if (viewType == TYPE_ME) R.layout.item_chat_me else R.layout.item_chat_other
        val view = LayoutInflater.from(parent.context).inflate(layout, parent, false)
        return Holder(view)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val item = items[position]
        holder.tvBubble.text = item.content
        val time = ChatTime.hhmmss(item.createdAt)
        holder.tvTime.text = time
        holder.tvTime.visibility = if (time.isEmpty()) View.GONE else View.VISIBLE
    }

    override fun getItemCount(): Int = items.size

    class Holder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val tvBubble: TextView = itemView.findViewById(R.id.tvBubble)
        val tvTime: TextView = itemView.findViewById(R.id.tvTime)
    }

    companion object {
        private const val TYPE_ME = 1
        private const val TYPE_OTHER = 0
    }
}
