package dev.zremote.camera

import dev.zremote.ptp.PtpValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class SettingsJournalTest {
    private fun tmp() = File.createTempFile("journal", ".txt").also { it.delete() }
    private fun n(v: Long) = PtpValue.Num(v)

    @Test
    fun `premiere valeur seulement, ordre garde, valeur non numerique ignoree`() {
        val j = SettingsJournal(null)
        j.record("S1", 0x500F, n(100))
        j.record("S1", 0x500F, n(400))
        j.record("S1", 0xD100, n(0x10001))
        j.record("S1", 0x5011, PtpValue.Str("20261207T120000"))
        assertEquals(listOf(SettingsJournal.Entry(0x500F, n(100)), SettingsJournal.Entry(0xD100, n(0x10001))), j.entries())
        j.forget(0x500F)
        assertEquals(listOf(0xD100), j.entries().map { it.code })
    }

    @Test
    fun `appli morte en pleine serie - journal relu, meme boitier seulement`() {
        val f = tmp()
        SettingsJournal(f).apply { record("SN42", 0x500E, n(3)); record("SN42", 0xD315, n(0)) }
        val again = SettingsJournal(f)
        assertTrue(again.fromPreviousRun)
        assertEquals(listOf(SettingsJournal.Entry(0x500E, n(3)), SettingsJournal.Entry(0xD315, n(0))), again.entries())
        assertTrue(again.belongsTo("SN42"))
        assertFalse(again.belongsTo("SN7"))
        again.clear()
        assertFalse(f.exists())
        assertFalse(SettingsJournal(f).fromPreviousRun)
    }

    @Test
    fun `journal vide ou illisible - rien a rendre`() {
        val f = tmp().apply { writeText("serial=X\nnimporte quoi\n") }
        val j = SettingsJournal(f)
        assertTrue(j.isEmpty)
        assertFalse(j.fromPreviousRun)
    }

    @Test
    fun `serie entouree - resume complete et fin toujours executee`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val log = java.util.Collections.synchronizedList(mutableListOf<String>())
        val guard = SeriesGuard { series ->
            log += "avant"
            try { series() + " + rétablis" } finally { log += "après" }
        }
        try {
            val runner = SequenceRunner(scope, guard)
            runner.start("T") { "3 vues" }
            val ok = withTimeout(5_000) { runner.status.first { it is SequenceStatus.Finished } }
            assertIs<SequenceStatus.Finished>(ok)
            assertEquals("3 vues + rétablis", ok.summary)
            // La fin est annoncée avant que la tâche de la série soit close : attendre qu'elle le soit
            withTimeout(5_000) { while (runner.isRunning) delay(10) }
            runner.dismiss()
            assertTrue(runner.start("T") { delay(60_000); "jamais" })
            // Annuler seulement une fois la série démarrée (« avant » journalisé)
            withTimeout(5_000) { while (log.size < 3) delay(10) }
            runner.cancel()
            withTimeout(5_000) { runner.status.first { it is SequenceStatus.Finished } }
            // La fin annoncée peut précéder d'un instant le « finally » de la série annulée
            withTimeout(5_000) { while (log.size < 4) delay(10) }
            assertEquals(listOf("avant", "après", "avant", "après"), log.toList())
        } finally {
            scope.cancel()
        }
    }
}
