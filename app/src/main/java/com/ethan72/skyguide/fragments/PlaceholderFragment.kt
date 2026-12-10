package com.ethan72.skyguide.fragments

import android.os.Bundle
import android.view.View
import android.widget.TextView
import androidx.fragment.app.Fragment
import com.ethan72.skyguide.R

/** 消息 / 好友 Tab 的占位页。 */
class PlaceholderFragment : Fragment(R.layout.fragment_placeholder) {

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val textRes = arguments?.getInt(ARG_TEXT) ?: R.string.placeholder_chat
        view.findViewById<TextView>(R.id.tvPlaceholder).setText(textRes)
    }

    companion object {
        private const val ARG_TEXT = "arg_text"

        fun newInstance(textRes: Int): PlaceholderFragment = PlaceholderFragment().apply {
            arguments = Bundle().apply { putInt(ARG_TEXT, textRes) }
        }
    }
}
