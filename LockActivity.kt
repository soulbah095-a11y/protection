package com.protection.app

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Punition : le téléphone est verrouillé 10 minutes (mode kiosque).
 * Sécurités : le déverrouillage est automatique à la fin, et le bouton « Téléphone »
 * reste disponible pour appeler les secours ou répondre à un appel.
 */
class LockActivity : Activity() {

    private val h = Handler(Looper.getMainLooper())
    private lateinit var timer: TextView

    private val tick = object : Runnable {
        override fun run() { update(); h.postDelayed(this, 1000) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(60, 60, 60, 60)
            setBackgroundColor(Color.BLACK)
        }
        col.addView(TextView(this).apply {
            text = "Téléphone verrouillé"; textSize = 26f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
        })
        timer = TextView(this).apply {
            textSize = 54f; setTextColor(Color.parseColor("#C6FF3A")); gravity = Gravity.CENTER; setPadding(0, 40, 0, 40)
        }
        col.addView(timer)
        col.addView(TextView(this).apply {
            text = "Tu n'as pas changé de compte à temps. Respire, bois un verre d'eau. " +
                "Le téléphone se déverrouille tout seul."
            textSize = 16f; setTextColor(Color.LTGRAY); gravity = Gravity.CENTER
        })
        col.addView(Button(this).apply {
            text = "Téléphone (appels d'urgence)"
            setOnClickListener { try { startActivity(Intent(Intent.ACTION_DIAL)) } catch (e: Exception) { } }
        })
        setContentView(col)
    }

    override fun onResume() {
        super.onResume()
        if (remaining() <= 0) { release(); return }
        try { startLockTask() } catch (e: Exception) { }
        h.removeCallbacks(tick); h.post(tick)
    }

    override fun onPause() { super.onPause(); h.removeCallbacks(tick) }

    private fun remaining() = Config.lockUntil(this) - System.currentTimeMillis()

    private fun update() {
        val r = remaining()
        if (r <= 0) { release(); return }
        timer.text = "%d:%02d".format(r / 60000, (r / 1000) % 60)
    }

    private fun release() {
        try { stopLockTask() } catch (e: Exception) { }
        Config.setLockUntil(this, 0L)
        finish()
    }

    override fun onBackPressed() { /* bloqué pendant la punition */ }
}
