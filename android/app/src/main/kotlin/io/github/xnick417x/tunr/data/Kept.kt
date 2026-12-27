package io.github.xnick417x.tunr.data

import kotlinx.serialization.Serializable

private const val MOST = 2_000

@Serializable
data class Eq(val on: Boolean = false, val gains: String = "0,0,0,0,0,0,0,0,0,0")

@Serializable
data class Tempo(val speed: Float = 1f, val pitch: Float = 0f, val bass: Int = 0, val reverb: Int = 0, val room: String = "room")

@Serializable
data class SongSound(val id: String, val title: String, val artist: String, val eq: Eq, val tempo: Tempo)

@Serializable
data class OutputEq(val key: String, val eq: Eq)

// Which sound is in, as Aeri does it: that of the song if it's remembered, else the headphones' equalizer, else the usual one.
// What the controls show is always what is heard, and changing it changes the one that's in.
@Serializable
data class Kept(val eq: Eq = Eq(), val tempo: Tempo = Tempo(), val songs: List<SongSound> = emptyList(), val outputs: List<OutputEq> = emptyList(), val before: OutputEq? = null) {
    fun song(id: String?) = songs.find { it.id == id }
    fun output(key: String?) = outputs.find { it.key == key }

    // What songs without a sound of their own have on this output.
    fun usual(key: String?) = (output(key)?.eq ?: eq) to tempo
    fun live(id: String?, key: String?) = song(id)?.let { it.eq to it.tempo } ?: usual(key)

    fun change(id: String?, key: String?, now: Pair<Eq, Tempo>): Kept = when {
        song(id) != null -> copy(songs = songs.map { if (it.id == id) it.copy(eq = now.first, tempo = now.second) else it })
        output(key) != null -> copy(tempo = now.second, outputs = outputs.map { if (it.key == key) it.copy(eq = now.first) else it })
        else -> copy(eq = now.first, tempo = now.second)
    }

    // What was changed while this song played was for this song, so the next ones go on as "before" it.
    fun remember(s: SongSound, key: String?, before: Pair<Eq, Tempo>) = change(null, key, before).run { copy(songs = (songs.filter { it.id != s.id } + s).takeLast(MOST)) }
    fun forget(id: String) = copy(songs = songs.filter { it.id != id })

    // The usual equalizer as it was when this output came, as what is set on it may turn out to be only for it.
    fun arrive(key: String) = if (before?.key == key) this else copy(before = OutputEq(key, eq))

    fun keep(key: String, on: Boolean, now: Eq) = copy(
        eq = before?.takeIf { on && it.key == key && output(key) == null }?.eq ?: eq,
        outputs = outputs.filter { it.key != key } + if (on) listOf(OutputEq(key, now)) else emptyList(),
    )
}
