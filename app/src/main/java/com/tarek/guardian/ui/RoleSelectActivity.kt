package com.tarek.guardian.ui

import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.tarek.guardian.LocaleManager
import com.tarek.guardian.Prefs
import com.tarek.guardian.databinding.ActivityRoleSelectBinding

class RoleSelectActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        com.tarek.guardian.ThemeManager.applyActivityOverlay(this)
        super.onCreate(savedInstanceState)

        // Role is chosen once. On the child device it can never be switched back.
        when (Prefs.getRole(this)) {
            Prefs.ROLE_PARENT -> { open(MainActivity::class.java); return }
            Prefs.ROLE_CHILD -> { open(ChildSetupActivity::class.java); return }
        }

        val b = ActivityRoleSelectBinding.inflate(layoutInflater)
        setContentView(b.root)

        b.chipLangAr.setOnClickListener { LocaleManager.apply(LocaleManager.AR) }
        b.chipLangEn.setOnClickListener { LocaleManager.apply(LocaleManager.EN) }

        b.btnParent.setOnClickListener {
            Prefs.setRole(this, Prefs.ROLE_PARENT)
            open(MainActivity::class.java)
        }
        b.btnChild.setOnClickListener {
            Prefs.setRole(this, Prefs.ROLE_CHILD)
            open(ChildSetupActivity::class.java)
        }
    }

    private fun open(cls: Class<*>) {
        startActivity(Intent(this, cls))
        finish()
    }
}
