package io.github.xnick417x.tunr.comments

import io.github.xnick417x.tunr.sources.bool
import io.github.xnick417x.tunr.sources.get
import io.github.xnick417x.tunr.sources.items
import io.github.xnick417x.tunr.sources.str
import io.github.xnick417x.tunr.transfer.isNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

// A comment on a song or video, or a reply to one.
data class Comment(
    val id: String,
    // The writer's handle ("@name").
    val author: String,
    val avatar: String?,
    // When, in words ("2 weeks ago").
    val published: String,
    val text: String,
    // How many liked it, as YouTube writes it ("1.2K"); empty for none.
    val likes: String,
    // How many replies, the same way.
    val replies: String,
    // Written by the channel the video is on.
    val creator: Boolean = false,
    // The channel gave it a heart.
    val hearted: Boolean = false,
    // Loads its replies.
    val repliesToken: String? = null,
    // The account likes it.
    val liked: Boolean = false,
    // likes as it is with the account's like.
    val likesLiked: String = "",
    // Likes it; null where the account can't, and signed out.
    val like: String? = null,
    // Takes the like away, the same way.
    val unlike: String? = null,
    // Answers it; null where the account can't, and signed out.
    val replyParams: String? = null,
)

// One page of comments, or of a comment's replies.
data class CommentPage(
    val comments: List<Comment>,
    // Loads the page after it.
    val next: String?,
    // How many there are in all, in words; on the first page.
    val count: String? = null,
    // Load the list in the other orders; on the first page.
    val top: String? = null,
    val newest: String? = null,
    // Writes a new comment; on the first page, null where the account can't, and signed out.
    val create: String? = null,
)

// What became of a comment or a reply that was sent.
sealed interface PostAnswer {
    // It is on YouTube; comment is null when it did not come back in a form that can be read.
    data class Done(val comment: Comment?) : PostAnswer

    // YouTube took it but doesn't show it, which may be until someone reviewed it; words are YouTube's own.
    data class Held(val words: String?) : PostAnswer

    // YouTube didn't take it; words are YouTube's own.
    data class Refused(val words: String?) : PostAnswer

    // The answer doesn't tell: it may be on YouTube.
    data object Unclear : PostAnswer
}

// Reads comments out of YouTube's answers: threads point by key at entities sent beside them.
internal object CommentParse {
    // Reads the answer to a comment or a reply: the new one comes back under `actions`, as the lists have them.
    fun posted(v: JsonElement?): PostAnswer {
        val created = v["actions"].items.flatMap { a -> listOf(a["createCommentAction"], a["createCommentReplyAction"]) }.filter { !it.isNull }
        if (created.isNotEmpty()) {
            val made = created.flatMap { a -> a["contents"].let { c -> c.items.ifEmpty { listOfNotNull(c.takeIf { it is JsonObject }) } } }
            val out = ArrayList<Comment>()
            read(made, entities(v), reply = true, out)
            return PostAnswer.Done(out.firstOrNull())
        }
        val statuses = statuses(v)
        return when {
            statuses.any { !it.contains("SUCCEEDED") } -> PostAnswer.Refused(said(v))
            statuses.isNotEmpty() -> PostAnswer.Held(said(v))
            // Only a status says yes or no: a dialog alone, or nothing at all, doesn't.
            else -> PostAnswer.Unclear
        }
    }

    // Whether the answer to an action says no: with a status, or with a message where the status should be.
    fun refused(v: JsonElement?): Boolean {
        val statuses = statuses(v)
        return if (statuses.isEmpty()) !popup(v).isNull else statuses.any { !it.contains("SUCCEEDED") }
    }

    private fun findKey(v: JsonElement?, key: String): JsonElement? = when (v) {
        is JsonObject -> v[key] ?: v.values.firstNotNullOfOrNull { findKey(it, key) }
        is JsonArray -> v.firstNotNullOfOrNull { findKey(it, key) }
        else -> null
    }

    private fun statuses(v: JsonElement?): List<String> =
        (listOf(v["status"], v["actionResult"]["status"]) + v["actionResults"].items.map { it["status"] }).mapNotNull { it.str }

    private fun popup(v: JsonElement?): JsonElement? = findKey(v, "openPopupAction")["popup"]

    // What YouTube says about it: beside the status, or in the dialog or message it answered with.
    private fun said(v: JsonElement?): String? {
        words(v["actionResult"]["feedbackText"])?.let { return it }
        val popup = popup(v) ?: return null
        return listOf("dialogMessages", "responseText", "message", "title").firstNotNullOfOrNull { words(findKey(popup, it)) }
    }

    private fun words(t: JsonElement?): String? {
        val s = when (t) {
            is JsonArray -> t.mapNotNull { words(it) }.joinToString(" ")
            is JsonObject -> t["simpleText"].str ?: t["content"].str ?: t["runs"].items.joinToString("") { it["text"].str.orEmpty() }
            else -> t.str.orEmpty()
        }
        return s.trim().ifEmpty { null }
    }

    private fun entities(v: JsonElement?): Map<String, JsonElement?> =
        v["frameworkUpdates"]["entityBatchUpdate"]["mutations"].items.mapNotNull { m -> m["entityKey"].str?.let { it to m["payload"] } }.toMap()

    // The token of the first page, on the Comments tab of a `next` answer.
    fun firstToken(watch: JsonElement?): String? {
        val tabs = watch["contents"]["singleColumnMusicWatchNextResultsRenderer"]["tabbedRenderer"]["watchNextTabbedResultsRenderer"]["tabs"].items
            .map { it["tabRenderer"] }
        // By its title in English; in another language by what it holds
        val tab = tabs.firstOrNull { it["title"].str == "Comments" } ?: tabs.firstOrNull { !it["content"]["sectionListRenderer"].isNull }
        return first(tab["content"], "continuation")
    }

    // One page in v; with replies it is the replies to a comment.
    fun page(v: JsonElement?, replies: Boolean = false): CommentPage {
        val items = v["onResponseReceivedEndpoints"].items.flatMap {
            it["reloadContinuationItemsCommand"]["continuationItems"].items + it["appendContinuationItemsAction"]["continuationItems"].items
        }
        val header = items.map { it["commentsHeaderRenderer"] }.firstOrNull { !it.isNull }
        val orders = header["sortMenu"]["sortFilterSubMenuRenderer"]["subMenuItems"].items.map { first(it["continuation"], "continuation") ?: first(it["serviceEndpoint"], "token") }
        val out = ArrayList<Comment>()
        read(items, entities(v), reply = replies, out)
        return CommentPage(
            comments = out.distinctBy { it.id },
            next = items.firstNotNullOfOrNull { token(it["continuationItemRenderer"]) },
            count = header["countText"]["runs"].items.joinToString("") { it["text"].str.orEmpty() }.ifEmpty { null },
            top = orders.getOrNull(0),
            newest = orders.getOrNull(1),
            create = first(header["createRenderer"], "createCommentParams"),
        )
    }

    // A thread keeps its replies behind a token; a reply's own replies come inline, one level down.
    private fun read(items: List<JsonElement>, entities: Map<String, JsonElement?>, reply: Boolean, out: MutableList<Comment>) {
        for (item in items) {
            val thread = item["commentThreadRenderer"]
            if (!thread.isNull) {
                val subs = thread["replies"]["commentRepliesRenderer"].let { r -> r["subThreads"].items.ifEmpty { r["contents"].items } }
                val token = if (reply) null else subs.firstNotNullOfOrNull { token(it["continuationItemRenderer"]) }
                comment(thread["commentViewModel"], entities, token)?.let { out += it }
                if (reply) read(subs, entities, reply = true, out)
            } else if (!item["commentViewModel"].isNull) {
                comment(item["commentViewModel"], entities, null)?.let { out += it }
            }
        }
    }

    private fun comment(model: JsonElement?, entities: Map<String, JsonElement?>, repliesToken: String?): Comment? {
        val vm = model["commentViewModel"].takeUnless { it.isNull } ?: model
        val id = vm["commentId"].str ?: return null
        val e = entities[vm["commentKey"].str]["commentEntityPayload"].takeUnless { it.isNull } ?: return null
        val state = entities[vm["toolbarStateKey"].str]["engagementToolbarStateEntityPayload"]
        // Signed out its commands lead to the sign-in; signed in they say what to send.
        val surface = entities[vm["toolbarSurfaceKey"].str]["engagementToolbarSurfaceEntityPayload"]
        fun action(command: String) = surface[command]["innertubeCommand"]["performCommentActionEndpoint"]["action"].str
        val toolbar = e["toolbar"]
        return Comment(
            id = id,
            author = e["author"]["displayName"].str.orEmpty(),
            avatar = e["author"]["avatarThumbnailUrl"].str?.takeIf { it.isNotEmpty() },
            published = e["properties"]["publishedTime"].str.orEmpty(),
            text = e["properties"]["content"]["content"].str.orEmpty().trimStart('\u200b').trim(),
            likes = count(toolbar["likeCountNotliked"]),
            replies = count(toolbar["replyCount"]),
            creator = e["author"]["isCreator"].bool == true,
            hearted = state["heartState"].str == "TOOLBAR_HEART_STATE_HEARTED",
            repliesToken = repliesToken,
            liked = state["likeState"].str == "TOOLBAR_LIKE_STATE_LIKED",
            likesLiked = count(toolbar["likeCountLiked"]),
            like = action("likeCommand"),
            unlike = action("unlikeCommand"),
            replyParams = first(surface["replyCommand"], "createReplyParams"),
        )
    }

    // A count in YouTube's words; empty for none.
    private fun count(v: JsonElement?): String = v.str.orEmpty().trim().takeIf { it != "0" }.orEmpty()

    private fun token(r: JsonElement?): String? =
        r["continuationEndpoint"]["continuationCommand"]["token"].str ?: r["button"]["buttonRenderer"]["command"]["continuationCommand"]["token"].str

    // The first string under key, anywhere in v.
    private fun first(v: JsonElement?, key: String): String? = when (v) {
        is JsonObject -> v[key].str ?: v.values.firstNotNullOfOrNull { first(it, key) }
        is JsonArray -> v.firstNotNullOfOrNull { first(it, key) }
        else -> null
    }
}

// Times written in a text ("1:23", "at 1:02:03"), to jump there.
object TextTimes {
    class At(val range: IntRange, val seconds: Int)

    private val pattern = Regex("(?<![\\d:.])(?:(\\d{1,2}):)?(\\d{1,3}):([0-5]\\d)(?![\\d:])")

    // The times in text that are within length seconds (any, when it is not known).
    fun find(text: String, length: Int?): List<At> = pattern.findAll(text).mapNotNull { m ->
        val (h, min, s) = m.destructured
        val minutes = min.toInt()
        // With hours, the minutes go up to 59.
        if (h.isNotEmpty() && minutes > 59) return@mapNotNull null
        val at = (h.toIntOrNull() ?: 0) * 3600 + minutes * 60 + s.toInt()
        if (length == null || at < length) At(m.range, at) else null
    }.toList()
}
