package com.jlb.serialreels

import android.content.Context
import android.util.Base64
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

class Auth(ctx: Context) {
    private val p = ctx.getSharedPreferences("auth", Context.MODE_PRIVATE)

    fun isSetUp(): Boolean = p.contains("user") && p.contains("pass")

    private fun newSalt(): ByteArray {
        val b = ByteArray(16)
        SecureRandom().nextBytes(b)
        return b
    }

    private fun hash(text: String, salt: ByteArray): String {
        val spec = PBEKeySpec(text.toCharArray(), salt, 10000, 256)
        val key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1").generateSecret(spec).encoded
        return Base64.encodeToString(key, Base64.NO_WRAP)
    }

    fun setCredentials(user: String, pass: String) {
        val salt = newSalt()
        p.edit()
            .putString("user", user)
            .putString("salt", Base64.encodeToString(salt, Base64.NO_WRAP))
            .putString("pass", hash(pass, salt))
            .apply()
    }

    fun currentUser(): String = p.getString("user", "") ?: ""

    fun verifyPassword(pass: String): Boolean {
        if (pass.isEmpty()) return false
        val s = p.getString("salt", null) ?: return false
        val h = p.getString("pass", null) ?: return false
        return hash(pass, Base64.decode(s, Base64.NO_WRAP)) == h
    }

    fun verify(user: String, pass: String): Boolean {
        val okUser = currentUser() == user
        val okPass = verifyPassword(pass)
        return okUser && okPass
    }

    fun newRecoveryCode(): String {
        val code = (10000000 + SecureRandom().nextInt(90000000)).toString()
        val salt = newSalt()
        p.edit()
            .putString("rsalt", Base64.encodeToString(salt, Base64.NO_WRAP))
            .putString("rcode", hash(code, salt))
            .apply()
        return code
    }

    fun verifyRecovery(code: String): Boolean {
        if (code.isEmpty()) return false
        val s = p.getString("rsalt", null) ?: return false
        val h = p.getString("rcode", null) ?: return false
        return hash(code, Base64.decode(s, Base64.NO_WRAP)) == h
    }

    fun lockRemainingMs(): Long {
        val until = p.getLong("lockUntil", 0L)
        return maxOf(0L, until - System.currentTimeMillis())
    }

    fun registerFail(): Boolean {
        val n = p.getInt("fails", 0) + 1
        if (n >= 3) {
            p.edit()
                .putInt("fails", 0)
                .putLong("lockUntil", System.currentTimeMillis() + 60000L)
                .apply()
            return true
        }
        p.edit().putInt("fails", n).apply()
        return false
    }

    fun failsLeft(): Int = 3 - p.getInt("fails", 0)

    fun clearFails() {
        p.edit().putInt("fails", 0).putLong("lockUntil", 0L).apply()
    }

    var fingerprint: Boolean
        get() = p.getBoolean("fp", false)
        set(v) {
            p.edit().putBoolean("fp", v).apply()
        }

    var secureWindow: Boolean
        get() = p.getBoolean("secure", false)
        set(v) {
            p.edit().putBoolean("secure", v).apply()
        }

    var disguise: Boolean
        get() = p.getBoolean("disguise", false)
        set(v) {
            p.edit().putBoolean("disguise", v).apply()
        }
}
