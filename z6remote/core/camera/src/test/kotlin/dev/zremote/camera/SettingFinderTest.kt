package dev.zremote.camera

import dev.zremote.ptp.DataType
import dev.zremote.ptp.DevicePropDesc
import dev.zremote.ptp.PropForm
import dev.zremote.ptp.PtpValue
import dev.zremote.ptpip.PtpResponseException
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SettingFinderTest {
    private fun d(code: Int, v: Long, rw: Boolean = true, vals: List<Long> = listOf(0, 1, 2)) =
        DevicePropDesc(code, DataType.UINT8, rw, PtpValue.Num(0), PtpValue.Num(v), PropForm.Enumeration(vals.map { PtpValue.Num(it) }))

    @Test
    fun `diff - modifie, apparu, disparu, ignores et ordre`() {
        val before = mapOf(0xD100 to d(0xD100, 0, rw = false), 0xD1AA to d(0xD1AA, 0), 0xD200 to d(0xD200, 1), 0xD300 to d(0xD300, 5), 0x5001 to d(0x5001, 90))
        val after = mapOf(0xD100 to d(0xD100, 1, rw = false), 0xD1AA to d(0xD1AA, 2), 0xD200 to d(0xD200, 1), 0xD301 to d(0xD301, 0), 0x5001 to d(0x5001, 89))
        val c = SettingFinder.diff(before, after, ignore = setOf(0x5001))
        // modifiables d'abord (modifié avant apparu), puis lecture seule ; D200 inchangé et 5001 écarté absents
        assertEquals(listOf(0xD1AA, 0xD301, 0xD300, 0xD100), c.map { it.code })
        assertEquals(listOf(ChangeKind.CHANGED, ChangeKind.APPEARED, ChangeKind.DISAPPEARED, ChangeKind.CHANGED), c.map { it.kind })
        assertEquals("0" to "2", c[0].before to c[0].after)
        assertEquals(null, c[1].before); assertEquals(null, c[2].after)
        assertTrue(c[0].allowed.startsWith("[0,1,2]"), c[0].allowed)
        assertTrue("D1AA" in SettingFinder.text(c, 1))
    }

    @Test
    fun `bruit - les reglages qui bougent seuls sont reperes`() {
        val a = mapOf(0x5001 to d(0x5001, 90), 0xD200 to d(0xD200, 1))
        val b = mapOf(0x5001 to d(0x5001, 89), 0xD200 to d(0xD200, 1))
        assertEquals(setOf(0x5001), SettingFinder.noisy(a, b))
    }

    @Test
    fun `releve - codes inconnus absents, avancement rapporte`() = runBlocking {
        val seen = mutableListOf<Int>()
        val r = SettingFinder.snapshot(listOf(0xD100, 0xD101, 0xD102), { done, _ -> seen += done }) { code ->
            if (code == 0xD101) throw PtpResponseException(0x200A, 0x1014) else d(code, 1)
        }
        assertEquals(listOf(0xD100, 0xD102), r.keys.toList())
        assertEquals(listOf(3), seen)
    }
}
