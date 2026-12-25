package io.github.xnick417x.aeri.play

import io.github.xnick417x.aeri.data.Local
import io.github.xnick417x.aeri.data.Prefs
import io.github.xnick417x.aeri.data.Track
import io.github.xnick417x.aeri.engine.Engine
import io.github.xnick417x.aeri.engine.EngineError
import io.github.xnick417x.aeri.ui.Toasts
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

// Likes go to the account when signed in, and stay on the phone otherwise.
object Likes {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    fun of(t: Track): String = if (Prefs.signedIn) Local.ratings[t.standsFor ?: t.id] ?: "none" else if (Local.likes.any { it.id == t.id }) "like" else "none"

    fun liked(t: Track) = of(t) == "like"

    fun look(t: Track) {
        val id = t.standsFor ?: t.id
        if (!Prefs.signedIn || id in Local.ratings) return
        scope.launch { runCatching { Engine.ask<String>("rating", "id" to id) }.onSuccess { if (id !in Local.ratings) Local.ratings[id] = it } }
    }

    fun rate(t: Track, rating: String) {
        if (!Prefs.signedIn) return Local.like(t, rating == "like")
        val id = t.standsFor ?: t.id
        val before = Local.ratings[id]
        Local.ratings[id] = rating
        scope.launch {
            try {
                Engine.call("rate", "id" to id, "rating" to rating)
            } catch (e: EngineError) {
                if (before == null) Local.ratings.remove(id) else Local.ratings[id] = before
                Toasts.show(e)
            }
        }
    }
}
