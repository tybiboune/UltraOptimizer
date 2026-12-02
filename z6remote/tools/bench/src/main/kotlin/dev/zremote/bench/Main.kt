package dev.zremote.bench

import dev.zremote.camera.NikonCamera
import dev.zremote.camera.Focus
import dev.zremote.camera.PropFormat
import dev.zremote.ptp.DataType
import dev.zremote.ptp.PropForm
import dev.zremote.ptp.PtpNames
import dev.zremote.ptp.PtpValue
import dev.zremote.ptpip.Channel
import dev.zremote.ptpip.Direction
import dev.zremote.ptpip.PTPIP_PORT
import dev.zremote.ptpip.PacketTrace
import dev.zremote.ptpip.PtpIpClient
import dev.zremote.ptpip.PtpIpConfig
import dev.zremote.ptpip.PtpIpPacket
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.io.File
import java.io.PrintWriter
import kotlin.system.exitProcess
import kotlin.time.measureTime

private const val USAGE = """
zbench — banc d'exploration PTP/IP (phase 0)

Usage : zbench [options] <commande> [arguments]

Options :
  --host <ip>       adresse de l'appareil (défaut 192.168.1.1, mode point d'accès)
  --port <n>        port PTP/IP (défaut 15740)
  --guid <hex32>    GUID de l'initiateur (défaut : GUID persistant dans .zremote-guid)
  --name <nom>      nom présenté à l'appareil (défaut ZRemote)
  --trace <fichier> journal hexadécimal de tous les paquets
  --full-trace      ne pas tronquer les données dans la trace

Commandes :
  info                    DeviceInfo (opérations, événements, propriétés annoncées)
  props [fichier.tsv]     inventaire de toutes les propriétés (standard + Nikon)
  get <code>              lit une propriété (ex. 0x5007)
  set <code> <valeur>     écrit une propriété puis la relit
  capture [--no-af]       déclenche
  liveview <n> <dossier>  enregistre n images de visée et mesure la cadence
  events <secondes>       écoute le canal d'événements et GetEvent Nikon
  op <code> [params...]   envoie une opération brute (exploration)
  ls                      liste les fichiers des cartes (handle, nom, taille)
  fetch <handle> <fich.>  télécharge un fichier par blocs (GetPartialObject)
  bulb <secondes>         pose B (boîtier en mode M, vitesse Bulb)
  movie <secondes>        enregistre une vidéo (visée activée)
  mf <near|far> <pas>     mise au point motorisée (visée activée)
"""

fun main(argv: Array<String>) {
    val args = argv.toMutableList()
    fun opt(name: String): String? = args.indexOf(name).takeIf { it >= 0 }?.let { i -> args.removeAt(i); args.removeAt(i) }
    fun flag(name: String): Boolean = args.remove(name)

    val host = opt("--host") ?: "192.168.1.1"
    val port = opt("--port")?.toInt() ?: PTPIP_PORT
    val guid = opt("--guid")?.let(::hexToBytes) ?: persistentGuid()
    val name = opt("--name") ?: "ZRemote"
    val traceFile = opt("--trace")
    val fullTrace = flag("--full-trace")
    if (args.isEmpty() || args[0] in setOf("-h", "--help", "help")) { println(USAGE.trimIndent()); return }

    val traceWriter = traceFile?.let { PrintWriter(File(it).bufferedWriter(), true) }
    val trace = traceWriter?.let { w -> HexTrace(w, if (fullTrace) Int.MAX_VALUE else 512) }
    println("GUID initiateur : ${guid.toHex()}")

    val code = runBlocking {
        val client = PtpIpClient(PtpIpConfig(host, port, guid, name), trace = trace)
        try {
            coroutineScope {
                client.connect()
                val cam = NikonCamera(client)
                val info = cam.open()
                println("Connecté : ${info.manufacturer} ${info.model} (firmware ${info.deviceVersion})")
                run(cam, args)
                cam.close()
            }
            0
        } catch (t: Throwable) {
            System.err.println("ÉCHEC : ${t.message ?: t}")
            1
        } finally {
            client.close()
            traceWriter?.close()
        }
    }
    exitProcess(code)
}

private suspend fun run(cam: NikonCamera, args: List<String>) {
    when (args[0]) {
        "info" -> printInfo(cam)
        "props" -> inventory(cam, args.getOrNull(1))
        "get" -> {
            val c = parseInt(args[1])
            val d = cam.propDesc(c)
            println("${PtpNames.prop(c)} ${DataType.name(d.dataType)} = ${PropFormat.format(c, d.current)} (${d.current})  ${formText(c, d.form)}")
        }
        "set" -> {
            val c = parseInt(args[1])
            val d = cam.propDesc(c)
            val v = if (d.dataType == DataType.STR) PtpValue.Str(args[2]) else PtpValue.Num(parseLong(args[2]))
            println("Appliqué : ${cam.setProp(c, d.dataType, v).let { PropFormat.format(c, it) }}")
        }
        "capture" -> cam.capture(autofocus = "--no-af" !in args).let { println("Déclenchement : commande ${it.commandMs} ms, boîtier prêt après ${it.totalMs} ms") }
        "liveview" -> liveView(cam, args[1].toInt(), File(args[2]))
        "events" -> listenEvents(cam, args[1].toLong())
        "ls" -> for (st in cam.storageIds()) {
            val handles = cam.objectHandles(st)
            println("Stockage 0x%08X : %d objet(s)".format(st, handles.size))
            handles.forEach { h -> val i = cam.objectInfo(h); println("  0x%08X  %-14s %10d o  %s".format(h, i.filename, i.compressedSize, i.captureDate)) }
        }
        "fetch" -> {
            val h = parseInt(args[1])
            val info = cam.objectInfo(h)
            val t = measureTime { File(args[2]).outputStream().use { out -> cam.download(h, info.compressedSize, out) { p -> print("\r${p * 100 / info.compressedSize.coerceAtLeast(1)} %") } } }
            println("\n${info.filename} : ${info.compressedSize} o en $t (%.1f Mo/s)".format(info.compressedSize / 1048576.0 / (t.inWholeMilliseconds.coerceAtLeast(1) / 1000.0)))
        }
        "bulb" -> {
            val s = args[1].toLong()
            println("Pose B de $s s…")
            println("Terminée en %s".format(measureTime { cam.bulb(s * 1000) }))
        }
        "movie" -> {
            cam.startLiveView()
            cam.startMovie()
            println("Enregistrement ${args[1]} s…")
            kotlinx.coroutines.delay(args[1].toLong() * 1000)
            cam.stopMovie()
            cam.stopLiveView()
            println("Vidéo terminée")
        }
        "mf" -> {
            cam.startLiveView()
            val ok = cam.mfDrive(if (args[1] == "near") 1 else 2, args[2].toInt())
            println(if (ok) "Déplacement effectué" else "Butée atteinte")
            cam.stopLiveView()
        }
        "op" -> {
            val r = cam.client.transaction(parseInt(args[1]), args.drop(2).map(::parseInt))
            println("${PtpNames.resp(r.code)} params=${r.params.map { "0x%X".format(it) }} données=${r.data.size} o")
            if (r.data.isNotEmpty()) println(hexDump(r.data, 1024))
        }
        else -> error("Commande inconnue : ${args[0]}")
    }
}

private fun printInfo(cam: NikonCamera) {
    val i = cam.deviceInfo
    println("Extension fournisseur : 0x%08X v%d « %s »".format(i.vendorExtensionId, i.vendorExtensionVersion, i.vendorExtensionDesc))
    println("Numéro de série : ${i.serialNumber}")
    println("\nOpérations (${i.operationsSupported.size}) :"); i.operationsSupported.sorted().forEach { println("  ${PtpNames.op(it)}") }
    println("\nÉvénements (${i.eventsSupported.size}) :"); i.eventsSupported.sorted().forEach { println("  ${PtpNames.evt(it)}") }
    println("\nPropriétés (${i.devicePropertiesSupported.size}) :"); i.devicePropertiesSupported.sorted().forEach { println("  ${PtpNames.prop(it)}") }
}

private suspend fun inventory(cam: NikonCamera, out: String?) {
    // Réglages AF (H23) essayés même s'ils ne sont pas annoncés : le code 32 bits de détection ne l'est jamais par GetVendorPropCodes
    val codes = (cam.deviceInfo.devicePropertiesSupported + runCatching { cam.vendorPropCodes() }.getOrDefault(emptyList()) + Focus.CODES).distinct().sorted()
    val lines = mutableListOf("code\tnom\ttype\tinscriptible\tvaleur\tforme")
    for (c in codes) {
        val line = runCatching {
            val d = cam.propDesc(c)
            "0x%04X\t%s\t%s\t%s\t%s\t%s".format(c, PtpNames.prop(c), DataType.name(d.dataType), d.writable, PropFormat.format(c, d.current), formText(c, d.form))
        }.getOrElse { "0x%04X\t%s\t?\t?\tERREUR\t%s".format(c, PtpNames.prop(c), it.message) }
        lines += line
        println(line)
    }
    out?.let { File(it).writeText(lines.joinToString("\n") + "\n"); println("\n${codes.size} propriétés écrites dans $it") }
}

private suspend fun liveView(cam: NikonCamera, n: Int, dir: File) {
    dir.mkdirs()
    cam.startLiveView()
    try {
        val total = measureTime {
            repeat(n) { i ->
                val f = cam.liveViewFrame()
                File(dir, "lv_%04d.jpg".format(i)).writeBytes(f.jpeg)
                if (i == 0) { File(dir, "lv_header.bin").writeBytes(f.header); println("Zone AF lue dans l'en-tête (H24) : ${f.af ?: "aucune (format différent)"}") }
            }
        }
        println("$n images en $total → %.1f images/s (en-tête ${File(dir, "lv_header.bin").length()} o)".format(n / (total.inWholeMilliseconds / 1000.0)))
    } finally {
        cam.stopLiveView()
    }
}

private suspend fun listenEvents(cam: NikonCamera, seconds: Long) = coroutineScope {
    val job = launch { cam.client.events.collect { println("[canal] ${PtpNames.evt(it.code)} ${it.params}") } }
    val end = System.currentTimeMillis() + seconds * 1000
    while (System.currentTimeMillis() < end) {
        if (cam.supports(dev.zremote.ptp.NikonOp.GET_EVENT)) cam.pollEvents().forEach { println("[GetEvent] ${PtpNames.evt(it.code)} 0x%X".format(it.param)) }
        delay(250)
    }
    job.cancel()
}

private fun formText(code: Int, f: PropForm) = when (f) {
    PropForm.None -> ""
    is PropForm.Range -> "[${f.min}..${f.max} pas ${f.step}]"
    // Valeur brute = libellé supposé : c'est la correspondance à confirmer (hypothèse H23)
    is PropForm.Enumeration -> f.values.joinToString(",", "{", "}") { v -> if (code in Focus.CODES) "$v=${PropFormat.format(code, v)}" else PropFormat.format(code, v) }
}

/** Journal lisible des paquets, base de l'analyse comparative avec les captures Wireshark. */
private class HexTrace(private val w: PrintWriter, private val maxBytes: Int) : PacketTrace {
    private val t0 = System.nanoTime()
    @Synchronized
    override fun onPacket(channel: Channel, direction: Direction, packet: PtpIpPacket, raw: ByteArray) {
        val ms = (System.nanoTime() - t0) / 1_000_000
        val arrow = if (direction == Direction.OUT) "→" else "←"
        w.println("%8d ms %s %-7s %s".format(ms, arrow, channel, describe(packet)))
        w.println(hexDump(raw, maxBytes).prependIndent("    "))
    }

    private fun describe(p: PtpIpPacket) = when (p) {
        is PtpIpPacket.OperationRequest -> "OperationRequest ${PtpNames.op(p.code)} tx=${p.transactionId} ${p.params}"
        is PtpIpPacket.OperationResponse -> "OperationResponse ${PtpNames.resp(p.code)} tx=${p.transactionId} ${p.params}"
        is PtpIpPacket.Event -> "Event ${PtpNames.evt(p.code)} ${p.params}"
        is PtpIpPacket.Data -> "Data tx=${p.transactionId} ${p.payload.size} o"
        is PtpIpPacket.EndData -> "EndData tx=${p.transactionId} ${p.payload.size} o"
        else -> p.javaClass.simpleName + if (p is PtpIpPacket.StartData) " tx=${p.transactionId} total=${p.totalLength}" else ""
    }
}

internal fun hexDump(b: ByteArray, max: Int): String = buildString {
    val n = minOf(b.size, max)
    for (off in 0 until n step 16) {
        val row = b.copyOfRange(off, minOf(off + 16, n))
        append("%06X  %-48s %s\n".format(off, row.joinToString(" ") { "%02X".format(it) },
            row.map { val c = it.toInt() and 0xFF; if (c in 32..126) c.toChar() else '.' }.joinToString("")))
    }
    if (b.size > n) append("… (${b.size - n} octets non affichés)\n")
}.trimEnd()

private fun persistentGuid(): ByteArray {
    val f = File(".zremote-guid")
    if (f.exists()) return hexToBytes(f.readText().trim())
    return PtpIpConfig.randomGuid().also { f.writeText(it.toHex()) }
}

private fun hexToBytes(s: String): ByteArray {
    val h = s.replace("-", "")
    require(h.length == 32) { "GUID : 32 caractères hexadécimaux attendus" }
    return ByteArray(16) { h.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
}

private fun ByteArray.toHex() = joinToString("") { "%02x".format(it) }
private fun parseLong(s: String) = if (s.startsWith("0x", true)) s.substring(2).toLong(16) else s.toLong()
private fun parseInt(s: String) = parseLong(s).toInt()
