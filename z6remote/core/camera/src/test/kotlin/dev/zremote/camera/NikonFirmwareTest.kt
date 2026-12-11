package dev.zremote.camera

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class NikonFirmwareTest {
    @Test fun `compare la version du boitier a la derniere connue`() {
        assertEquals(FirmwareStatus.AVAILABLE, NikonFirmware.status("Z6_3", "V2.00"))
        assertEquals(FirmwareStatus.UP_TO_DATE, NikonFirmware.status("Z6_3", "V2.01"))
        assertEquals(FirmwareStatus.UP_TO_DATE, NikonFirmware.status("Z 6III", "C:Ver.2.10"))
        assertEquals(FirmwareStatus.UNKNOWN_VERSION, NikonFirmware.status("Z6_3", ""))
        assertEquals(FirmwareStatus.UNKNOWN_MODEL, NikonFirmware.status("D850", "1.0"))
        assertNull(NikonFirmware.latest("Z9"))
    }
}
