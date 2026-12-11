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

    override fun getItemViewType(position: Int): Int =
        if (items[position].senderId == meId) TYPE_ME else TYPE_OTHER

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val layout = if (viewType == TYPE_ME) R.layout.item_chat_me else R.layout.item_chat_other
        val view = LayoutInflater.from(parent.context).inflate(layout, parent, false)
        return Holder(view)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        holder.tvBubble.text = items[position].content
    }

    override fun getItemCount(): Int = items.size

    class Holder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val tvBubble: TextView = itemView.findViewById(R.id.tvBubble)
    }

    companion object {
        private const val TYPE_ME = 1
        private const val TYPE_OTHER = 0
    }
}
