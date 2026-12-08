package com.unofficial.unlimcloud

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.os.Bundle
import android.os.SystemClock
import android.util.Base64
import android.view.WindowManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

const val VAULT_FOLDER = "🔒Vault"
const val APP_PIN = "app"
const val VAULT_PIN = "vault"
private const val GRACE_MS = 30_000L   // ফাইল পিকার থেকে ফিরলে যেন সাথে সাথে লক না হয়

object Security {
    private lateinit var prefs: SharedPreferences
    var locked by mutableStateOf(false)
    var vaultOpen by mutableStateOf(false)
    private var started = 0
    private var leftAt = 0L

    fun init(app: Application) {
        prefs = app.getSharedPreferences("unlim_security", Context.MODE_PRIVATE)
        locked = hasPin(APP_PIN)
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityCreated(a: Activity, s: Bundle?) = applySecure(a)
            override fun onActivityStarted(a: Activity) {
                if (leftAt != 0L && SystemClock.elapsedRealtime() - leftAt > GRACE_MS) {
                    vaultOpen = false
                    locked = hasPin(APP_PIN)
                }
                leftAt = 0L
                started++
            }
            override fun onActivityStopped(a: Activity) {
                if (--started <= 0) leftApp()
            }
            override fun onActivityResumed(a: Activity) {}
            override fun onActivityPaused(a: Activity) {}
            override fun onActivitySaveInstanceState(a: Activity, s: Bundle) {}
            override fun onActivityDestroyed(a: Activity) {}
        })
    }

    fun leftApp() { leftAt = SystemClock.elapsedRealtime() }

    var blockScreenshots: Boolean
        get() = prefs.getBoolean("secure", true)
        set(v) { prefs.edit().putBoolean("secure", v).apply() }

    fun applySecure(a: Activity) {
        val f = WindowManager.LayoutParams.FLAG_SECURE
        if (blockScreenshots) a.window.addFlags(f) else a.window.clearFlags(f)
    }

    private fun hash(pin: String, salt: ByteArray): ByteArray =
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1")
            .generateSecret(PBEKeySpec(pin.toCharArray(), salt, 20_000, 160)).encoded

    private fun enc(b: ByteArray) = Base64.encodeToString(b, Base64.NO_WRAP)
    private fun dec(s: String) = Base64.decode(s, Base64.NO_WRAP)

    fun hasPin(key: String) = prefs.contains("pin_$key")

    fun setPin(key: String, pin: String) {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        prefs.edit().putString("pin_$key", enc(salt) + ":" + enc(hash(pin, salt))).apply()
    }

    fun removePin(key: String) { prefs.edit().remove("pin_$key").apply() }

    fun matches(key: String, pin: String): Boolean {
        val p = prefs.getString("pin_$key", null)?.split(":") ?: return false
        return MessageDigest.isEqual(dec(p[1]), hash(pin, dec(p[0])))
    }

    /** পরপর ৫ বার ভুল হলে ৩০ সেকেন্ড অপেক্ষা। সফল হলে null, নইলে ত্রুটির বার্তা। */
    fun tryPin(key: String, pin: String): String? {
        val wait = prefs.getLong("until_$key", 0L) - System.currentTimeMillis()
        if (wait > 0) return "${wait / 1000 + 1} সেকেন্ড অপেক্ষা করুন"
        if (matches(key, pin)) {
            prefs.edit().remove("fails_$key").apply()
            return null
        }
        val n = prefs.getInt("fails_$key", 0) + 1
        val e = prefs.edit().putInt("fails_$key", n)
        if (n >= 5) e.putLong("until_$key", System.currentTimeMillis() + 30_000L)
        e.apply()
        log(if (key == APP_PIN) "অ্যাপ লক: ভুল PIN" else "ভল্ট: ভুল PIN")
        return "ভুল PIN"
    }

    /** "সময়|ঘটনা", নতুনটি আগে, সর্বোচ্চ ১০০টি। PIN/পাসওয়ার্ড কখনো লেখা হয় না। */
    @Synchronized
    fun log(what: String) {
        val all = listOf("${System.currentTimeMillis()}|$what") + entries()
        prefs.edit().putString("log", all.take(100).joinToString("\n")).apply()
    }

    fun entries(): List<String> = prefs.getString("log", "")!!.lines().filter { it.isNotEmpty() }
    fun clearLog() { prefs.edit().remove("log").apply() }
}
