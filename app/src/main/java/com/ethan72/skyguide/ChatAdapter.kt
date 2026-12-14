package com.ethan72.skyguide

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide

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

    /** 供左滑引用使用：按适配位置取消息（ItemTouchHelper 用的是 layout/adapter position）。 */
    fun messageAt(position: Int): SocialMessage? = items.getOrNull(position)

    override fun getItemViewType(position: Int): Int =
        if (items[position].senderId == meId) TYPE_ME else TYPE_OTHER

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val layout = if (viewType == TYPE_ME) R.layout.item_chat_me else R.layout.item_chat_other
        val view = LayoutInflater.from(parent.context).inflate(layout, parent, false)
        return Holder(view)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val item = items[position]
        val time = ChatTime.hhmmss(item.createdAt)
        holder.tvTime.text = time
        holder.tvTime.visibility = if (time.isEmpty()) View.GONE else View.VISIBLE

        // 引用小框：只显示“被引用那条消息的正文”。无引用（reply_to_id 与
        // reply_preview 都为空的旧消息）必须整块隐藏，绝不能出现 null 空灰框。
        val preview = quoteSummary(item, holder.itemView.context)
        if (preview.isNullOrBlank()) {
            holder.tvQuote.visibility = View.GONE
            holder.tvQuote.text = ""
        } else {
            holder.tvQuote.visibility = View.VISIBLE
            holder.tvQuote.text = preview
        }

        // text 走原文字气泡；sticker 用 ImageView 渲染，Glide 自动播放 GIF
        if (item.messageType == "sticker" && !item.mediaUrl.isNullOrBlank()) {
            holder.tvBubble.visibility = View.GONE
            holder.ivSticker.visibility = View.VISIBLE
            Glide.with(holder.ivSticker)
                .load(item.mediaUrl)
                .fitCenter()
                .into(holder.ivSticker)
        } else {
            holder.ivSticker.visibility = View.GONE
            Glide.with(holder.ivSticker).clear(holder.ivSticker)
            holder.tvBubble.visibility = View.VISIBLE
            holder.tvBubble.text = item.content
        }
    }

    /** View 被回收时清掉 Glide 请求，避免复用串图。 */
    override fun onViewRecycled(holder: Holder) {
        super.onViewRecycled(holder)
        Glide.with(holder.ivSticker).clear(holder.ivSticker)
    }

    /**
     * 引用摘要：优先用发送时保存的 reply_preview（就是被引用消息的正文），
     * 为空则按 reply_to_id 回查当前会话里已加载的原消息，最后才用 [原消息] 兜底。
     * 返回 null 表示这条消息根本没有引用，调用方应整块隐藏引用框。
     */
    private fun quoteSummary(item: SocialMessage, ctx: android.content.Context): String? {
        // reply_preview 里存的就是被引用消息正文；再做一次可见性/空白净化，
        // 只有零宽字符或字面量 null 的历史脏数据都当作“没有摘要”。
        val stored = ChatText.preview(item.replyPreview, 200)?.takeIf {
            !it.equals("null", true) && !it.equals("undefined", true)
        }
        if (stored != null) return stored

        // 旧消息/异常数据：reply_preview 为空但确实有 reply_to_id，按 id 查原消息
        val targetId = item.replyToId ?: return null
        val original = items.firstOrNull { it.id == targetId.toString() }
        if (original != null) {
            if (original.messageType == "sticker") {
                return ctx.getString(R.string.chat_sticker_content)
            }
            ChatText.preview(original.content)?.let { return it }
        }
        return ctx.getString(R.string.chat_quote_original)
    }

    override fun getItemCount(): Int = items.size

    class Holder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val tvBubble: TextView = itemView.findViewById(R.id.tvBubble)
        val tvTime: TextView = itemView.findViewById(R.id.tvTime)
        val tvQuote: TextView = itemView.findViewById(R.id.tvQuote)
        val ivSticker: ImageView = itemView.findViewById(R.id.ivSticker)
    }

    companion object {
        private const val TYPE_ME = 1
        private const val TYPE_OTHER = 0
    }
}
