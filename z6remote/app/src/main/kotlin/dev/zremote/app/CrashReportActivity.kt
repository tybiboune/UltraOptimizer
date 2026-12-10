package dev.zremote.app

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Écran de secours affiché au lancement qui suit un plantage : volontairement sans Compose,
 * sans ViewModel ni session, pour rester utilisable même si l'interface principale plante.
 */
class CrashReportActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val reporter = (application as ZRemoteApp).crashReporter
        val report = reporter.shareText()
        // Montré une fois : ne revient pas à chaque lancement, quel que soit le bouton (ou le retour) choisi ensuite
        reporter.acknowledge()
        val pad = (16 * resources.displayMetrics.density).toInt()
        val intro = TextView(this).apply {
            setText(R.string.crash_intro)
            setPadding(pad, pad, pad, 0)
        }
        // Rapport technique brut (non traduit), sélectionnable pour copie
        val text = TextView(this).apply {
            setText(report, TextView.BufferType.NORMAL)
            setTextIsSelectable(true)
            setPadding(pad, pad, pad, pad)
        }
        val share = Button(this).apply {
            setText(R.string.diag_share)
            setOnClickListener {
                startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_SUBJECT, "ZRemote — crash").putExtra(Intent.EXTRA_TEXT, report), getString(R.string.share_title)))
            }
        }
        val restart = Button(this).apply {
            setText(R.string.crash_restart)
            setOnClickListener {
                startActivity(Intent(this@CrashReportActivity, MainActivity::class.java))
                finish()
            }
        }
        setContentView(ScrollView(this).apply {
            addView(LinearLayout(this@CrashReportActivity).apply {
                orientation = LinearLayout.VERTICAL
                addView(share); addView(restart); addView(intro); addView(text)
            })
        })
    }
}
