package dev.zremote.app

import android.content.Context
import dev.zremote.camera.Preset
import dev.zremote.camera.PresetCodec
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/** Presets enregistrés localement (JSON), importables et exportables. */
class PresetStore(context: Context) {
    private val file = File(context.filesDir, "presets.json")
    private val _presets = MutableStateFlow(load())
    val presets: StateFlow<List<Preset>> = _presets.asStateFlow()

    private fun load(): List<Preset> = runCatching { if (file.exists()) PresetCodec.decode(file.readText()) else emptyList() }.getOrDefault(emptyList())

    @Synchronized
    private fun save(list: List<Preset>) {
        val tmp = File(file.parentFile, "presets.json.tmp")
        tmp.writeText(PresetCodec.encode(list))
        tmp.renameTo(file)
        _presets.value = list
    }

    /** Ajoute ou remplace (même nom). */
    fun put(p: Preset) = save(_presets.value.filterNot { it.name == p.name } + p)

    fun delete(name: String) = save(_presets.value.filterNot { it.name == name })

    fun export(): String = PresetCodec.encode(_presets.value)

    /** Importe en fusionnant ; renvoie le nombre de presets importés. */
    fun import(text: String): Int {
        val incoming = PresetCodec.decode(text)
        save(_presets.value.filterNot { p -> incoming.any { it.name == p.name } } + incoming)
        return incoming.size
    }
}
