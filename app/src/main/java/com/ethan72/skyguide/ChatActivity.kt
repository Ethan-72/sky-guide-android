package com.ethan72.skyguide

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

/**
 * 一对一聊天页：拉历史消息 + 3 秒轮询新消息，发送成功后立即刷新。
 */
class ChatActivity : AppCompatActivity() {

    private var peerId: String = ""
    private var myId: String = ""

    private lateinit var adapter: ChatAdapter
    private lateinit var recyclerView: RecyclerView
    private lateinit var emptyView: TextView
    private lateinit var input: EditText

    private var polling = false
    private val handler = Handler(Looper.getMainLooper())

    private val pollTask = object : Runnable {
        override fun run() {
            if (!polling) return
            reload(false)
            handler.postDelayed(this, 3000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_chat)

        peerId = intent.getStringExtra(EXTRA_PEER_ID).orEmpty()
        val peerName = intent.getStringExtra(EXTRA_PEER_NAME).orEmpty()
        val peerSky = intent.getStringExtra(EXTRA_PEER_SKY).orEmpty()
        myId = SessionStore.userId(this).orEmpty()

        recyclerView = findViewById(R.id.rvMessages)
        emptyView = findViewById(R.id.tvEmptyChat)
        input = findViewById(R.id.etChatInput)

        findViewById<TextView>(R.id.tvChatTitle).text =
            peerName.ifBlank { peerSky.ifBlank { peerId.take(8) } }
        findViewById<TextView>(R.id.tvChatSub).text = peerSky
        findViewById<View>(R.id.tvBack).setOnClickListener { finish() }

        if (!SessionStore.isLoggedIn(this) || peerId.isBlank() || myId.isBlank()) {
            Toast.makeText(this, R.string.chat_login_required, Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        adapter = ChatAdapter(myId)
        recyclerView.layoutManager = LinearLayoutManager(this).apply { stackFromEnd = true }
        recyclerView.adapter = adapter

        findViewById<Button>(R.id.btnChatSend).setOnClickListener { send() }
        reload(true)
    }

    override fun onResume() {
        super.onResume()
        if (peerId.isNotBlank() && myId.isNotBlank()) {
            polling = true
            handler.removeCallbacks(pollTask)
            handler.postDelayed(pollTask, 3000L)
        }
    }

    override fun onPause() {
        super.onPause()
        polling = false
        handler.removeCallbacks(pollTask)
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacksAndMessages(null)
    }

    private fun reload(scrollToBottom: Boolean) {
        SupabaseSocialApi.fetchMessages(this, peerId) { result ->
            if (isFinishing) return@fetchMessages
            val list = result.getOrNull()
            if (list == null) {
                Toast.makeText(this, R.string.load_failed_social, Toast.LENGTH_SHORT).show()
                return@fetchMessages
            }
            val changed = adapter.submit(list)
            emptyView.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
            if (list.isNotEmpty() && (changed || scrollToBottom)) {
                recyclerView.scrollToPosition(list.size - 1)
            }
        }
    }

    private fun send() {
        val text = input.text.toString().trim()
        if (text.isEmpty()) return
        input.setText("")
        SupabaseSocialApi.sendMessage(this, peerId, text) { result ->
            if (isFinishing) return@sendMessage
            if (result.isSuccess) {
                reload(true)
            } else {
                input.setText(text)
                Toast.makeText(this, R.string.load_failed_social, Toast.LENGTH_SHORT).show()
            }
        }
    }

    companion object {
        const val EXTRA_PEER_ID = "peer_id"
        const val EXTRA_PEER_NAME = "peer_name"
        const val EXTRA_PEER_SKY = "peer_sky"
    }
}
