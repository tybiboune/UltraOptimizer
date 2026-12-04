package dev.zremote.sim

import dev.zremote.ptpip.PTPIP_PORT
import java.net.InetAddress

/** Lance le simulateur : `simulator [port] [adresse]` (défaut 15740, toutes interfaces). */
fun main(args: Array<String>) {
    val port = args.getOrNull(0)?.toInt() ?: PTPIP_PORT
    val bind = InetAddress.getByName(args.getOrNull(1) ?: "0.0.0.0")
    val sim = PtpIpSimulator(port = port, bind = bind, log = { println("[sim] $it") })
    println("Simulateur PTP/IP en écoute sur ${bind.hostAddress}:${sim.port} (Ctrl+C pour arrêter)")
    Thread.currentThread().join()
}
