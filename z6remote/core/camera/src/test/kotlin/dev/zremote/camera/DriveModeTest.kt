package dev.zremote.camera

import dev.zremote.ptp.Prop
import dev.zremote.ptp.PtpValue
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Modes de déclenchement relevés par gphoto2 (Z6 III, Z5 II) : capture haute vitesse+ = 0x8100 + vues/s. */
class DriveModeTest {
    @BeforeTest fun fr() { Tr.override = "fr" }

    @Test
    fun `cadence des modes C`() {
        assertEquals(15, CameraSettings.highSpeedFps(0x810F))
        assertEquals(30, CameraSettings.highSpeedFps(0x811E))
        assertEquals(60, CameraSettings.highSpeedFps(0x813C))
        assertEquals(120, CameraSettings.highSpeedFps(0x8178))
        assertNull(CameraSettings.highSpeedFps(0x8019))   // continu H étendu
        assertNull(CameraSettings.highSpeedFps(0x8010))
        assertNull(CameraSettings.highSpeedFps(2))
    }

    @Test
    fun `libelles du mode de declenchement et du pre-declenchement`() {
        val drive = CameraSettings.ALL.first { it.code == Prop.STILL_CAPTURE_MODE }
        assertEquals("C30", drive.label(PtpValue.Num(0x811E)))
        assertEquals("C120", drive.label(PtpValue.Num(0x8178)))
        assertEquals("Continu H (étendu)", drive.label(PtpValue.Num(0x8019)))
        val pre = CameraSettings.ALL.first { it.code == CameraSettings.PRE_RELEASE_BURST }
        assertEquals("0,5 s", pre.label(PtpValue.Num(5)))
        val post = CameraSettings.ALL.first { it.code == CameraSettings.POST_RELEASE_BURST }
        assertEquals("Max", post.label(PtpValue.Num(0xFFFFFFFFL)))
    }
}
