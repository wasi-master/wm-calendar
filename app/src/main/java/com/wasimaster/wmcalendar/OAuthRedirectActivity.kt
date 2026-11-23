package com.wasimaster.wmcalendar

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import com.wasimaster.wmcalendar.sync.SignIn

/** Where the browser comes back after a sign-in. Hands the address on and goes, showing nothing. */
class OAuthRedirectActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        intent?.data?.let { SignIn.deliver(applicationContext, it.toString()) }
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        finish()
    }
}
