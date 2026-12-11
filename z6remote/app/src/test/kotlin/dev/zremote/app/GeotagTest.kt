package dev.zremote.app

import android.graphics.Bitmap
import android.location.Location
import android.media.ExifInterface
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class GeotagTest {
    @Test
    fun positionInscriteDansLeJpeg() {
        assertEquals("48/1,51/1,23760/1000", Geotag.dms(48.8566))
        assertEquals("2/1,21/1,7920/1000", Geotag.dms(-2.3522))
        val f = java.io.File.createTempFile("geo", ".jpg")
        Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.JPEG, 90, f.outputStream())
        val loc = Location("test").apply { latitude = -33.8568; longitude = 151.2153; altitude = 12.5; time = 1_780_000_000_000L }
        assertTrue(Geotag.write(f.path, loc))
        val out = FloatArray(2)
        val e = ExifInterface(f.path)
        assertTrue(e.getLatLong(out))
        assertArrayEquals(floatArrayOf(-33.8568f, 151.2153f), out, 1e-4f)
        assertEquals(12.5, e.getAltitude(0.0), 0.01)
        // Déjà géolocalisé (GPS du boîtier) : inchangé
        assertFalse(Geotag.write(f.path, Location("x").apply { latitude = 1.0; longitude = 2.0 }))
        f.delete()
    }
}
