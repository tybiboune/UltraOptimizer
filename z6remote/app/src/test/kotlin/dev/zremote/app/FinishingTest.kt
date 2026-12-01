package dev.zremote.app

import androidx.glance.appwidget.testing.unit.runGlanceAppWidgetUnitTest
import androidx.glance.testing.unit.hasText
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.file.Files
import java.util.Date

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "fr-rFR")
class FinishingTest {
    @Test
    fun rapporteurDePlantage() {
        val dir = Files.createTempDirectory("crash").toFile()
        val r = CrashReporter(dir, "0.4.0 (4)", "Pixel 9, Android 16", maxReports = 3)
        repeat(200) { r.onAppStart() }
        assertEquals(100.0, r.stats.crashFreeRate, 0.0)
        repeat(4) { i -> r.record("main", IllegalStateException("panne $i"), Date(1_000_000L + i)) }
        assertEquals(CrashStats(200, 4), r.stats)
        assertEquals(98.0, r.stats.crashFreeRate, 1e-9)
        assertEquals(3, r.reports().size)                           // rotation : 3 rapports gardés
        val text = r.shareText()
        assertTrue(text, "crash-free: 98.00 %" in text && "panne 3" in text && "Pixel 9" in text)
        r.clear()
        assertEquals(0, r.reports().size)
        assertEquals(4, r.stats.crashes)                            // les statistiques restent
        // Persistance : un nouveau rapporteur sur le même dossier relit les compteurs
        assertEquals(CrashStats(200, 4), CrashReporter(dir, "x", "y").stats)
    }

    @Test
    fun widgetConnecteEtDeconnecte() = runGlanceAppWidgetUnitTest {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        setContext(context)
        provideComposable { WidgetContent(WidgetState("Z6III", "87 %"), context) }
        onNode(hasText("Z6III")).assertExists()
        onNode(hasText("Batterie 87 %")).assertExists()
        onNode(hasText("Déclencher")).assertExists()
    }

    @Test
    fun widgetSansBoitier() = runGlanceAppWidgetUnitTest {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        setContext(context)
        provideComposable { WidgetContent(WidgetState(null, null), context) }
        onNode(hasText("Aucun boîtier")).assertExists()
        onNode(hasText("Déclencher")).assertDoesNotExist()
    }
}
