package dev.zremote.sony

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SonyQrTest {
    @Test fun sonyShortId() =
        assertEquals(SonyWifi("DIRECT-6hE1:DSC-RX10M4", "ft67rvUx", "DSC-RX10M4"), SonyQr.parse("W01:S:6hE1;P:ft67rvUx;C:DSC-RX10M4;M:3690EAE65539;"))

    @Test fun sonyFullSsid() =
        assertEquals(SonyWifi("DIRECT-mRE1:ILCE-6400", "pass1234", "ILCE-6400"), SonyQr.parse("W01:S:DIRECT-mRE1:ILCE-6400;P:pass1234;C:ILCE-6400;M:707414B1EFA7;"))

    @Test fun sonyNoModelField() =
        assertEquals(SonyWifi("DIRECT-HnU1:ILCE-7CM2", "AbCd1234", "ILCE-7CM2"), SonyQr.parse(" w01:S:DIRECT-HnU1:ILCE-7CM2;P:AbCd1234;M:B2653A5145E7;\n"))

    @Test fun standardWifi() {
        assertEquals(SonyWifi("DIRECT-a1b2:ZV-E10", "pa;ss\\1234", "ZV-E10"), SonyQr.parse("WIFI:T:WPA;S:DIRECT-a1b2\\:ZV-E10;P:pa\\;ss\\\\1234;;"))
        assertEquals("DIRECT-1234:ILCE-7CM2", SonyQr.parse("WIFI:T:SAE;S:DIRECT-1234:ILCE-7CM2;P:abcdefgh;;")?.ssid)
    }

    @Test fun rejected() = listOf(
        "https://example.com/camera", "", "W01:S:6hE1;P:short;C:ZV-E10;", "W01:S:;P:12345678;C:ZV-E10;", "W01:S:6hE1;C:ZV-E10;",
        "WIFI:T:nopass;S:GuestNet;P:12345678;;", "WIFI:T:WEP;S:OldCam;P:12345678;;", "WIFI:T:WPA;S:${"a".repeat(33)};P:12345678;;",
        "W01:S:6hE1;P:${"x".repeat(64)};C:ZV-E10;", "W01:S:6hE1;P:bad\u0007pass;C:ZV-E10;",
    ).forEach { assertNull(SonyQr.parse(it), it) }
}
