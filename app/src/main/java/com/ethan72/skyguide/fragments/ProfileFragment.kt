package com.ethan72.skyguide.fragments

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import com.ethan72.skyguide.LoginActivity
import com.ethan72.skyguide.R
import com.ethan72.skyguide.SessionStore
import com.ethan72.skyguide.SupabaseAuth

/** 「我」Tab：头像 / 邮箱 / 设置占位 / 退出登录。 */
class ProfileFragment : Fragment(R.layout.fragment_profile) {

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val ctx = requireContext()
        val email = SessionStore.email(ctx)
        val loggedIn = !email.isNullOrBlank() && SessionStore.isLoggedIn(ctx)

        view.findViewById<TextView>(R.id.tvEmail).text = if (loggedIn) {
            getString(R.string.account_current, email)
        } else {
            getString(R.string.account_not_logged_in)
        }

        val comingSoon = View.OnClickListener {
            Toast.makeText(ctx, R.string.toast_coming_soon, Toast.LENGTH_SHORT).show()
        }
        view.findViewById<View>(R.id.btnDarkMode).setOnClickListener(comingSoon)
        view.findViewById<View>(R.id.btnLanguage).setOnClickListener(comingSoon)
        view.findViewById<View>(R.id.btnAdmin).setOnClickListener(comingSoon)
        view.findViewById<View>(R.id.btnAbout).setOnClickListener {
            AlertDialog.Builder(ctx)
                .setTitle(R.string.profile_about)
                .setMessage(R.string.about_disclaimer)
                .setPositiveButton(R.string.action_got_it, null)
                .show()
        }

        view.findViewById<View>(R.id.btnLogout).setOnClickListener {
            val token = SessionStore.accessToken(ctx)
            if (!token.isNullOrBlank()) SupabaseAuth.signOut(token)
            SessionStore.clear(ctx)
            val intent = Intent(ctx, LoginActivity::class.java)
            intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            startActivity(intent)
            requireActivity().finish()
        }
    }
}
