package dev.zremote.app

import androidx.test.core.app.ActivityScenario
import androidx.lifecycle.Lifecycle
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Démarrage réel de l'application : Application, activité, ViewModel, session, écran de connexion. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class LaunchTest {
    @Test
    fun demarrage() {
        ActivityScenario.launch(MainActivity::class.java).use { s ->
            s.moveToState(Lifecycle.State.RESUMED)
            s.onActivity { assertEquals(false, it.isFinishing) }
        }
    }

    /** Après un plantage, le lancement suivant ouvre l'écran de secours, une seule fois. */
    @Test
    fun ecranDeSecoursApresPlantage() {
        val app = androidx.test.core.app.ApplicationProvider.getApplicationContext<ZRemoteApp>()
        app.crashReporter.record("main", IllegalStateException("panne au démarrage"))
        val main = org.robolectric.Robolectric.buildActivity(MainActivity::class.java).create().get()
        assertEquals(CrashReportActivity::class.java.name, org.robolectric.Shadows.shadowOf(main).nextStartedActivity.component?.className)
        assertEquals(true, main.isFinishing)
        ActivityScenario.launch(CrashReportActivity::class.java).use { s ->
            s.onActivity { a ->
                val text = (a.window.decorView.rootView as android.view.ViewGroup).allTexts()
                org.junit.Assert.assertTrue(text, "panne au démarrage" in text)
                a.findViewById<android.view.View>(android.R.id.content)
                // Montré : marqué comme vu dès l'ouverture, même si on quitte par le retour
                assertEquals(false, app.crashReporter.hasUnacknowledgedCrash())
                (a.window.decorView as android.view.ViewGroup).buttons().last().performClick()
            }
        }
        assertEquals(false, app.crashReporter.hasUnacknowledgedCrash())
    }

    private fun android.view.ViewGroup.allTexts(): String = (0 until childCount).joinToString("\n") { i ->
        when (val v = getChildAt(i)) { is android.widget.TextView -> v.text.toString(); is android.view.ViewGroup -> v.allTexts(); else -> "" }
    }

    private fun android.view.ViewGroup.buttons(): List<android.widget.Button> = (0 until childCount).flatMap { i ->
        when (val v = getChildAt(i)) { is android.widget.Button -> listOf(v); is android.view.ViewGroup -> v.buttons(); else -> emptyList() }
    }
}
