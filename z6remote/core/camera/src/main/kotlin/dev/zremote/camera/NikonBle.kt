package dev.zremote.camera

/** Annonce Bluetooth LE reçue lors d'un balayage. */
data class BleAdvert(val address: String, val name: String?, val rssi: Int, val manufacturerData: Map<Int, ByteArray>)

/**
 * Reconnaissance des boîtiers Nikon en Bluetooth LE. Identifiant constructeur Bluetooth SIG de
 * Nikon : 0x0399 (hypothèse H21 à confirmer au balayage) ; repli sur le nom annoncé.
 */
object NikonBle {
    const val COMPANY_ID = 0x0399
    private val namePattern = Regex("^(Z[ _]?\\d|Zf|Nikon|D\\d{3,4})", RegexOption.IGNORE_CASE)

    fun isNikon(ad: BleAdvert): Boolean = COMPANY_ID in ad.manufacturerData || ad.name?.let { namePattern.containsMatchIn(it) } == true

    /** Données constructeur Nikon en hexadécimal (pour l'analyse du protocole). */
    fun payloadHex(ad: BleAdvert): String? = ad.manufacturerData[COMPANY_ID]?.joinToString(" ") { "%02X".format(it) }

    /** Distance qualitative d'après la puissance reçue. */
    fun proximity(rssi: Int): String = when {
        rssi >= -55 -> Tr.t("ble.very_near")
        rssi >= -70 -> Tr.t("ble.near")
        rssi >= -85 -> Tr.t("ble.range")
        else -> Tr.t("ble.far")
    }
}
