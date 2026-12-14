package com.ethan72.skyguide

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide

/**
 * 表情面板适配器：横向展示当前用户的自定义表情，Glide 加载支持 GIF 播放。
 * 点击表情 [onPick]（直接发送），长按切换删除按钮显示，点删除按钮 [onDelete]。
 */
class StickerAdapter(
    private val onPick: (UserSticker) -> Unit,
    private val onDelete: (UserSticker) -> Unit
) : RecyclerView.Adapter<StickerAdapter.Holder>() {

    private val items = mutableListOf<UserSticker>()
    private var deleteMode = false

    fun submit(list: List<UserSticker>) {
        items.clear()
        items.addAll(list)
        deleteMode = false
        notifyDataSetChanged()
    }

    /** 切换「删除模式」：显示/隐藏每个表情上的小叉。 */
    fun toggleDeleteMode(): Boolean {
        deleteMode = !deleteMode
        notifyDataSetChanged()
        return deleteMode
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_sticker, parent, false)
        return Holder(view)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val item = items[position]
        // Glide 会根据资源类型自动选 GifDrawable，动态 GIF 直接播放
        Glide.with(holder.ivThumb)
            .load(item.url)
            .centerCrop()
            .into(holder.ivThumb)

        holder.btnDelete.visibility = if (deleteMode) View.VISIBLE else View.GONE
        holder.itemView.setOnClickListener {
            if (deleteMode) return@setOnClickListener
            onPick(item)
        }
        holder.itemView.setOnLongClickListener {
            deleteMode = true
            notifyDataSetChanged()
            true
        }
        holder.btnDelete.setOnClickListener { onDelete(item) }
    }

    override fun getItemCount(): Int = items.size

    class Holder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val ivThumb: ImageView = itemView.findViewById(R.id.ivStickerThumb)
        val btnDelete: TextView = itemView.findViewById(R.id.btnStickerDelete)
    }
}
