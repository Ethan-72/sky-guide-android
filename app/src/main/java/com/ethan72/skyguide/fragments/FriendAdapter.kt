package com.ethan72.skyguide.fragments

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.ethan72.skyguide.ChatText
import com.ethan72.skyguide.FriendItem
import com.ethan72.skyguide.R

/** 好友 Tab 的适配器：只展示 status='accepted' 的好友。 */
class FriendAdapter(
    /** 点击某个已接受好友时回调，用于进入聊天页。 */
    private val onClick: (FriendItem) -> Unit,
    /** 长按某个好友时回调，用于弹出删除确认。 */
    private val onLongClick: (FriendItem) -> Unit
) : RecyclerView.Adapter<FriendAdapter.ViewHolder>() {

    private val items = mutableListOf<FriendItem>()

    fun submit(list: List<FriendItem>) {
        items.clear()
        items.addAll(list)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_friend, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount(): Int = items.size

    inner class ViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val tvAvatar: TextView = itemView.findViewById(R.id.tvAvatar)
        private val tvFriendName: TextView = itemView.findViewById(R.id.tvFriendName)
        private val tvSkyId: TextView = itemView.findViewById(R.id.tvSkyId)

        fun bind(item: FriendItem) {
            val name = item.nickname?.takeIf { it.isNotBlank() }
                ?: item.skyId?.takeIf { it.isNotBlank() }
                ?: item.peerId.take(8)
            tvFriendName.text = name
            tvAvatar.text = ChatText.firstGrapheme(name)
            tvSkyId.text = if (item.skyId.isNullOrBlank()) {
                itemView.context.getString(R.string.friend_sky_id_empty)
            } else {
                itemView.context.getString(R.string.friend_sky_id, item.skyId)
            }
            itemView.setOnClickListener { onClick(item) }
            itemView.setOnLongClickListener {
                onLongClick(item)
                true
            }
        }
    }
}
