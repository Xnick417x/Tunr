package io.github.xnick417x.tunr.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import io.github.xnick417x.tunr.App
import io.github.xnick417x.tunr.R
import io.github.xnick417x.tunr.comments.Comment
import io.github.xnick417x.tunr.comments.CommentPage
import io.github.xnick417x.tunr.comments.CommentParse
import io.github.xnick417x.tunr.comments.PostAnswer
import io.github.xnick417x.tunr.comments.TextTimes
import io.github.xnick417x.tunr.data.Prefs
import io.github.xnick417x.tunr.data.Track
import io.github.xnick417x.tunr.engine.Engine
import io.github.xnick417x.tunr.engine.EngineError
import io.github.xnick417x.tunr.engine.json
import io.github.xnick417x.tunr.play.Playback
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonNull
import kotlin.math.abs

private class Replies(val list: List<Comment> = emptyList(), val next: String?, val busy: Boolean = false, val open: Boolean = true)

// What was typed and not sent, by the song or the comment it was for.
private val drafts = mutableStateMapOf<String, String>()

private class Comments(val song: Track) {
    var off by mutableStateOf(false)
    var loading by mutableStateOf(true)
    var problem by mutableStateOf<EngineError?>(null)
    var list by mutableStateOf<List<Comment>>(emptyList())
    var count by mutableStateOf<String?>(null)
    var next by mutableStateOf<String?>(null)
    var more by mutableStateOf(false)
    var stuck by mutableStateOf(false)
    var newest by mutableStateOf(false)
    var orders by mutableStateOf<Pair<String?, String?>>(null to null)
    var create by mutableStateOf<String?>(null)
    var ofVideo by mutableStateOf(false)
    var timesFit = true
    val replies = mutableStateMapOf<String, Replies>()
    val likes = mutableStateMapOf<String, Boolean>()
    private val liking = HashSet<String>()

    // The comment being answered, and the one its answers stand under.
    var answering by mutableStateOf<Pair<Comment, Comment>?>(null)
    var sending by mutableStateOf(false)

    // Counts the new comments, so the list goes up to each one.
    var written by mutableStateOf(0)
    private var job: Job? = null

    init {
        load()
    }

    private suspend fun page(token: String, replies: Boolean = false): CommentPage {
        val v = Engine.call("comments", "continuation" to token)
        return withContext(Dispatchers.Default) { CommentParse.page(v, replies) }
    }

    private suspend fun first(id: String): CommentPage? {
        val v = Engine.call("comments", "id" to id)
        return if (v is JsonNull) null else withContext(Dispatchers.Default) { CommentParse.page(v) }
    }

    fun load() {
        job?.cancel()
        loading = true
        problem = null
        job = ui.launch {
            try {
                var page = first(song.id)
                // Most songs are talked about under their music video.
                if (page?.comments.isNullOrEmpty() && !song.moves && !song.episode) {
                    val clip = Engine.ask<Paired>("video_version", "track" to json.encodeToJsonElement(Track.serializer(), song)).track
                    val there = clip?.let { first(it.id) }
                    if (there != null && (page == null || there.comments.isNotEmpty())) {
                        page = there
                        ofVideo = true
                        val a = clip.duration
                        val b = song.duration
                        timesFit = a != null && b != null && abs(a - b) <= 2
                    }
                }
                off = page == null
                list = page?.comments.orEmpty()
                count = page?.count
                next = page?.next
                create = page?.create
                orders = page?.top to page?.newest
            } catch (e: EngineError) {
                problem = e
            }
            loading = false
        }
    }

    fun sort(new: Boolean) {
        val token = (if (new) orders.second else orders.first) ?: return
        if (new == newest) return
        job?.cancel()
        newest = new
        loading = true
        job = ui.launch {
            try {
                val p = page(token)
                list = p.comments
                next = p.next
                replies.clear()
            } catch (e: EngineError) {
                newest = !new
                Toasts.show(App.text(R.string.comment_sort_failed))
            }
            more = false
            stuck = false
            loading = false
        }
    }

    fun loadMore() {
        val token = next ?: return
        if (more || loading) return
        more = true
        stuck = false
        job = ui.launch {
            try {
                val p = page(token)
                val here = list.mapTo(HashSet()) { it.id }
                val fresh = p.comments.filter { it.id !in here }
                list = list + fresh
                next = p.next.takeIf { fresh.isNotEmpty() }
            } catch (e: EngineError) {
                stuck = true
            }
            more = false
        }
    }

    fun toggleReplies(c: Comment) {
        val now = replies[c.id]
        if (now == null) loadReplies(c.id, Replies(next = c.repliesToken)) else replies[c.id] = Replies(now.list, now.next, now.busy, !now.open)
    }

    fun loadReplies(id: String, so: Replies) {
        val token = so.next ?: return
        if (so.busy) return
        replies[id] = Replies(so.list, token, busy = true)
        ui.launch {
            try {
                val p = page(token, replies = true)
                val had = replies[id]?.list.orEmpty()
                val fresh = p.comments.filter { c -> had.none { it.id == c.id } }
                replies[id] = Replies(had + fresh, p.next.takeIf { fresh.isNotEmpty() }, open = replies[id]?.open != false)
            } catch (e: EngineError) {
                replies[id] = Replies(so.list, token)
                Toasts.show(e)
            }
        }
    }

    fun liked(c: Comment) = likes[c.id] ?: c.liked

    fun likesOf(c: Comment) = if (liked(c)) c.likesLiked.ifEmpty { c.likes } else c.likes

    // Shows at once, and goes back when YouTube turns it down.
    fun like(c: Comment) {
        val want = !liked(c)
        val action = if (want) c.like else c.unlike
        if (action == null) return Toasts.show(App.text(if (Prefs.signedIn) R.string.comment_like_unavailable else R.string.comment_sign_in_like))
        if (!liking.add(c.id)) return
        likes[c.id] = want
        ui.launch {
            val ok = try {
                !CommentParse.refused(Engine.call("comment_action", "what" to "like", "params" to action))
            } catch (e: EngineError) {
                false
            }
            liking.remove(c.id)
            if (!ok) {
                likes[c.id] = !want
                Toasts.show(App.text(R.string.comment_like_failed))
            }
        }
    }

    val draftKey get() = answering?.first?.id ?: song.id

    fun params() = answering?.let { (c, top) -> c.replyParams ?: top.replyParams } ?: create.takeIf { answering == null }

    // Sent once. What fails stays in the field.
    fun send(text: String, sent: () -> Unit) {
        val params = params() ?: return
        val to = answering
        val key = draftKey
        sending = true
        ui.launch {
            val answer = try {
                CommentParse.posted(Engine.call("comment_action", "what" to if (to == null) "comment" else "reply", "params" to params, "text" to text))
            } catch (e: EngineError) {
                if (e.kind == "offline" || e.kind == "other") PostAnswer.Unclear else PostAnswer.Refused(null)
            }
            sending = false
            when (answer) {
                is PostAnswer.Unclear -> Toasts.show(App.text(R.string.comment_unsure))
                is PostAnswer.Refused -> Toasts.show(answer.words ?: App.text(if (to == null) R.string.comment_post_failed else R.string.comment_reply_failed))
                is PostAnswer.Held, is PostAnswer.Done -> {
                    drafts.remove(key)
                    answering = null
                    sent()
                    val made = (answer as? PostAnswer.Done)?.comment
                    if (made != null) show(made, to?.second)
                    Toasts.show((answer as? PostAnswer.Held)?.let { it.words ?: App.text(R.string.comment_held) } ?: App.text(if (to == null) R.string.comment_posted else R.string.comment_reply_posted))
                }
            }
        }
    }

    private fun show(made: Comment, top: Comment?) {
        if (top == null) {
            list = listOf(made) + list
            written++
        }
        else replies[top.id].let { r -> replies[top.id] = Replies(r?.list.orEmpty() + made, if (r == null) top.repliesToken else r.next, r?.busy == true) }
    }
}

@Composable
fun CommentsSheet(t: Track) = Sheet(stringResource(R.string.player_comments), scroll = false) {
    val s = remember(t.id) { Comments(t) }
    val state = rememberLazyListState()
    val write = remember { FocusRequester() }
    LaunchedEffect(s.newest) { state.scrollToItem(0) }
    LaunchedEffect(s.written) { if (s.written > 0) state.animateScrollToItem(0) }
    LaunchedEffect(s.answering) { if (s.answering != null) runCatching { write.requestFocus() } }
    if (s.orders.first != null && s.orders.second != null && s.list.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 16.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            s.count?.let { T(it, size = 13.sp, color = Ink.dim) }
            if (s.ofVideo) T(stringResource(R.string.comments_of_video), Modifier.padding(top = 2.dp), size = 12.sp, color = Ink.dim)
        }
        Segments(listOf(stringResource(R.string.comment_top), stringResource(R.string.comment_newest)), if (s.newest) 1 else 0, Modifier.weight(1f)) { s.sort(it == 1) }
    }
    Box(Modifier.weight(1f, fill = false).height(sheetRoom(0.6f)).fillMaxWidth(), Alignment.Center) {
        val problem = s.problem
        when {
            s.loading -> Spinner()
            problem != null -> Problem(problem) { s.load() }
            s.off -> Note(stringResource(R.string.comment_disabled))
            s.list.isEmpty() -> Note(stringResource(R.string.comment_empty))
            else -> LazyColumn(Modifier.fillMaxSize(), state) {
                s.list.forEach { c ->
                    item(c.id) { CommentRow(s, c, c) }
                    val r = s.replies[c.id]
                    if (r != null && r.open) {
                        items(r.list, { "${c.id}/${it.id}" }) { CommentRow(s, it, c) }
                        if (r.busy) item("${c.id}/busy") { Box(Modifier.padding(start = 64.dp, top = 6.dp, bottom = 10.dp)) { Spinner(Modifier.size(18.dp)) } }
                        else if (r.next != null) item("${c.id}/more") { Small(stringResource(R.string.comment_more_replies), Modifier.padding(start = 56.dp)) { s.loadReplies(c.id, r) } }
                    }
                }
                if (s.next != null) item("next") {
                    LaunchedEffect(s.next) { s.loadMore() }
                    Box(Modifier.fillMaxWidth().padding(14.dp), Alignment.Center) {
                        if (s.stuck) Small(stringResource(R.string.comment_retry)) { s.loadMore() } else Spinner(Modifier.size(20.dp))
                    }
                }
            }
        }
    }
    if (!s.loading && !s.off && s.problem == null) Writing(s, write)
}

@Composable
private fun Small(text: String, modifier: Modifier = Modifier, onTap: () -> Unit) =
    Box(modifier.clip(RoundedCornerShape(10.dp)).tap(onTap = onTap).padding(horizontal = 8.dp, vertical = 9.dp)) { T(text, size = 12.5.sp, weight = FontWeight.SemiBold, color = Ink.dim) }

@Composable
private fun CommentRow(s: Comments, c: Comment, top: Comment) {
    val inner = c.id != top.id
    var whole by remember(c.id) { mutableStateOf(false) }
    val accent = LocalAccent.current
    val here = Playback.track?.id == s.song.id && s.timesFit
    val text = remember(c.text, accent, here) {
        buildAnnotatedString {
            append(c.text)
            if (here) TextTimes.find(c.text, s.song.duration).forEach { at ->
                addLink(LinkAnnotation.Clickable("time", TextLinkStyles(SpanStyle(accent, fontWeight = FontWeight.SemiBold))) { Playback.seek(at.seconds * 1000L) }, at.range.first, at.range.last + 1)
            }
        }
    }
    Row(Modifier.fillMaxWidth().padding(start = if (inner) 64.dp else 20.dp, end = 16.dp, top = 10.dp)) {
        val side = if (inner) 24.dp else 32.dp
        AsyncImage(c.avatar, null, Modifier.size(side).clip(CircleShape).background(Ink.fill))
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                T(c.author, Modifier.weight(1f, fill = false), size = 12.5.sp, weight = FontWeight.SemiBold, color = if (c.creator) accent else Ink.dim)
                T(c.published, Modifier.padding(start = 8.dp), size = 12.sp, color = Ink.dim)
            }
            BasicText(
                text,
                Modifier.fillMaxWidth().padding(top = 4.dp).tap(role = null) { whole = !whole },
                TextStyle(color = Ink.text, fontSize = 14.sp, lineHeight = 19.sp, fontFamily = Fonts.text, textDirection = TextDirection.Content),
                overflow = TextOverflow.Ellipsis,
                maxLines = if (whole) Int.MAX_VALUE else 6,
            )
            Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                val liked = s.liked(c)
                // The icon font only has the thumb that points down.
                IconButton(Glyph.ThumbsDown, stringResource(if (liked) R.string.ui_unlike else R.string.ui_like), Modifier.graphicsLayer { rotationZ = 180f }, size = 36.dp, icon = 15.dp, color = if (liked) accent else Ink.dim) { s.like(c) }
                T(s.likesOf(c), size = 12.sp, color = if (liked) accent else Ink.dim)
                if (c.hearted) Icon(Glyph.Heart, Modifier.padding(start = 12.dp), 13.dp, accent)
                if (c.replyParams != null || top.replyParams != null) Small(stringResource(R.string.comment_reply), Modifier.padding(start = 6.dp)) {
                    s.answering = c to top
                    if (inner && drafts[c.id] == null && c.author.isNotBlank()) drafts[c.id] = "${c.author} "
                }
            }
            val r = s.replies[c.id]
            if (!inner && (c.repliesToken != null || r != null)) Small(if (r?.open == true) stringResource(R.string.comment_hide_replies) else stringResource(R.string.comment_reply_count, c.replies.ifEmpty { "${r?.list?.size ?: 1}" })) { s.toggleReplies(c) }
        }
    }
}

@Composable
private fun Writing(s: Comments, write: FocusRequester) = Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp)) {
    val focus = LocalFocusManager.current
    val to = s.answering
    if (!Prefs.signedIn || s.params() == null) {
        T(stringResource(if (Prefs.signedIn) R.string.comment_unavailable else R.string.comment_sign_in), Modifier.padding(horizontal = 4.dp, vertical = 10.dp), size = 13.5.sp, color = Ink.dim, lines = 2)
        return@Column
    }
    if (to != null) Row(Modifier.fillMaxWidth().padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        T(stringResource(R.string.comment_reply_to, to.first.author), Modifier.weight(1f), size = 12.5.sp, color = Ink.dim)
        IconButton(Glyph.X, stringResource(R.string.ui_cancel), size = 32.dp, icon = 15.dp, color = Ink.dim, enabled = !s.sending) { s.answering = null }
    }
    val key = s.draftKey
    val text = drafts[key].orEmpty()
    val hint = stringResource(if (to == null) R.string.comment_new else R.string.comment_new_reply)
    val ready = !s.sending && text.isNotBlank() && text.trim() != to?.first?.author?.trim()
    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.weight(1f).heightIn(min = 42.dp).clip(RoundedCornerShape(14.dp)).background(Ink.fill).padding(horizontal = 14.dp, vertical = 11.dp), Alignment.CenterStart) {
            if (text.isEmpty()) T(hint, size = 14.5.sp, color = Ink.dim)
            DraftField(key, text, hint, write, s.sending)
        }
        if (s.sending) Box(Modifier.size(42.dp), Alignment.Center) { Spinner(Modifier.size(20.dp)) }
        else if (text.isNotBlank()) Pill(stringResource(R.string.comment_post), bright = ready) { if (ready) s.send(text.trim()) { focus.clearFocus() } }
    }
}

// The cursor is the field's own, and starts at the end of what was typed before.
@Composable
private fun DraftField(key: String, text: String, hint: String, write: FocusRequester, busy: Boolean) {
    var typed by remember(key) { mutableStateOf(TextFieldValue(text, TextRange(text.length))) }
    val value = if (typed.text == text) typed else TextFieldValue(text, TextRange(text.length))
    BasicTextField(
        value,
        {
            typed = it
            if (it.text.isEmpty()) drafts.remove(key) else drafts[key] = it.text
        },
        Modifier.fillMaxWidth().focusRequester(write).semantics { contentDescription = hint },
        readOnly = busy,
        textStyle = TextStyle(color = if (busy) Ink.dim else Ink.text, fontSize = 14.5.sp, lineHeight = 19.sp, fontFamily = Fonts.text, textDirection = TextDirection.Content),
        cursorBrush = SolidColor(LocalAccent.current),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        maxLines = 5,
    )
}
