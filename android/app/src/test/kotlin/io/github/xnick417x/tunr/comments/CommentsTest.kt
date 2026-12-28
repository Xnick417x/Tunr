package io.github.xnick417x.tunr.comments

import io.github.xnick417x.tunr.engine.json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CommentsTest {
    private fun json(s: String) = json.parseToJsonElement(s)

    private fun entity(id: String, text: String, extra: String = "", likes: String = "12", replies: String = "") =
        """{"entityKey":"k-$id","payload":{"commentEntityPayload":{"author":{"displayName":"@$id","avatarThumbnailUrl":"https://yt3.ggpht.com/$id"$extra},
        "properties":{"content":{"content":"$text"},"publishedTime":"2 weeks ago"},"toolbar":{"likeCountNotliked":"$likes","replyCount":"$replies"}}}}"""

    private fun model(id: String) = """{"commentViewModel":{"commentId":"$id","commentKey":"k-$id","toolbarStateKey":"s-$id"}}"""

    @Test
    fun findsTheCommentsTab() {
        fun watch(tab: String) = json(
            """{"contents":{"singleColumnMusicWatchNextResultsRenderer":{"tabbedRenderer":{"watchNextTabbedResultsRenderer":{"tabs":[
            {"tabRenderer":{"title":"Up next","content":{"musicQueueRenderer":{}}}},{"tabRenderer":{"title":"Lyrics","endpoint":{"browseEndpoint":{"browseId":"MPLYx"}}}},$tab]}}}}}""",
        )
        val list = """"content":{"sectionListRenderer":{"continuations":[{"reloadContinuationData":{"continuation":"TOKEN"}}]}}"""
        assertEquals("TOKEN", CommentParse.firstToken(watch("""{"tabRenderer":{"title":"Comments",$list}}""")))
        assertEquals("TOKEN", CommentParse.firstToken(watch("""{"tabRenderer":{"title":"Kommentare",$list}}""")))
        // Turned off: the tab holds only a message.
        assertNull(CommentParse.firstToken(watch("""{"tabRenderer":{"title":"Comments","content":{"messageRenderer":{}}}}""")))
    }

    @Test
    fun readsAFirstPage() {
        val p = CommentParse.page(
            json(
                """{"onResponseReceivedEndpoints":[
                {"reloadContinuationItemsCommand":{"continuationItems":[{"commentsHeaderRenderer":{"countText":{"runs":[{"text":"1,204"},{"text":" Comments"}]},
                "sortMenu":{"sortFilterSubMenuRenderer":{"subMenuItems":[{"serviceEndpoint":{"continuationCommand":{"token":"TOP"}}},{"serviceEndpoint":{"continuationCommand":{"token":"NEW"}}}]}}}}]}},
                {"reloadContinuationItemsCommand":{"continuationItems":[
                {"commentThreadRenderer":{"commentViewModel":${model("a")},"replies":{"commentRepliesRenderer":{"subThreads":[{"continuationItemRenderer":{"continuationEndpoint":{"continuationCommand":{"token":"R-A"}}}}]}}}},
                {"commentThreadRenderer":{"commentViewModel":${model("b")}}},
                {"commentThreadRenderer":{"commentViewModel":${model("gone")}}},
                {"continuationItemRenderer":{"continuationEndpoint":{"continuationCommand":{"token":"PAGE2"}}}}]}}],
                "frameworkUpdates":{"entityBatchUpdate":{"mutations":[${entity("a", "best part 1:23", replies = "3")},${entity("b", "ok", ",\"isCreator\":true", likes = "0")},
                {"entityKey":"s-a","payload":{"engagementToolbarStateEntityPayload":{"heartState":"TOOLBAR_HEART_STATE_HEARTED"}}}]}}}""",
            ),
        )
        assertEquals("1,204 Comments", p.count)
        assertEquals("TOP", p.top)
        assertEquals("NEW", p.newest)
        assertEquals("PAGE2", p.next)
        // One whose text did not come along is left out.
        assertEquals(listOf("a", "b"), p.comments.map { it.id })
        val a = p.comments[0]
        assertEquals("@a", a.author)
        assertEquals("best part 1:23", a.text)
        assertEquals("12", a.likes)
        assertEquals("3", a.replies)
        assertEquals("R-A", a.repliesToken)
        assertTrue(a.hearted && !a.creator)
        val b = p.comments[1]
        assertEquals("", b.likes)
        assertTrue(b.creator && !b.hearted && b.repliesToken == null)
    }

    @Test
    fun readsRepliesAndTheirReplies() {
        val p = CommentParse.page(
            json(
                """{"onResponseReceivedEndpoints":[{"appendContinuationItemsAction":{"continuationItems":[
                ${model("a")},{"commentThreadRenderer":{"commentViewModel":${model("b")},"replies":{"commentRepliesRenderer":{"subThreads":[{"commentThreadRenderer":{"commentViewModel":${model("c")}}}]}}}},
                {"continuationItemRenderer":{"button":{"buttonRenderer":{"command":{"continuationCommand":{"token":"MORE"}}}}}}]}}],
                "frameworkUpdates":{"entityBatchUpdate":{"mutations":[${entity("a", "one")},${entity("b", "two")},${entity("c", "three")}]}}}""",
            ),
            replies = true,
        )
        assertEquals(listOf("one", "two", "three"), p.comments.map { it.text })
        assertEquals("MORE", p.next)
        assertNull(p.count)
    }

    // What the account can do with comment [id].
    private fun surface(id: String) =
        """{"entityKey":"f-$id","payload":{"engagementToolbarSurfaceEntityPayload":{
        "likeCommand":{"innertubeCommand":{"performCommentActionEndpoint":{"action":"LIKE-$id"}}},
        "unlikeCommand":{"innertubeCommand":{"performCommentActionEndpoint":{"action":"UNLIKE-$id"}}},
        "replyCommand":{"innertubeCommand":{"createCommentReplyDialogEndpoint":{"dialog":{"commentReplyDialogRenderer":{"replyButton":{"buttonRenderer":{"serviceEndpoint":{"createCommentReplyEndpoint":{"createReplyParams":"REPLY-$id"}}}}}}}}}}}}"""

    private fun ownModel(id: String) = """{"commentViewModel":{"commentId":"$id","commentKey":"k-$id","toolbarStateKey":"s-$id","toolbarSurfaceKey":"f-$id"}}"""

    // A first page with comment "a" on it, as an account gets it.
    private val ownPage = """{"onResponseReceivedEndpoints":[{"reloadContinuationItemsCommand":{"continuationItems":[
        {"commentsHeaderRenderer":{"countText":{"runs":[{"text":"1 Comment"}]},
        "createRenderer":{"commentSimpleboxRenderer":{"submitButton":{"buttonRenderer":{"serviceEndpoint":{"createCommentEndpoint":{"createCommentParams":"CREATE"}}}}}}}},
        {"commentThreadRenderer":{"commentViewModel":${ownModel("a")}}}]}}],
        "frameworkUpdates":{"entityBatchUpdate":{"mutations":[
        {"entityKey":"k-a","payload":{"commentEntityPayload":{"author":{"displayName":"@a"},"properties":{"content":{"content":"hi"}},"toolbar":{"likeCountNotliked":"0","likeCountLiked":"1"}}}},
        {"entityKey":"s-a","payload":{"engagementToolbarStateEntityPayload":{"likeState":"TOOLBAR_LIKE_STATE_LIKED"}}},${surface("a")}]}}}"""

    private fun made(action: String, contents: String, id: String, more: String = "") =
        """{"actions":[{"runAttestationCommand":{}},{"$action":{"contents":$contents}}]$more,"frameworkUpdates":{"entityBatchUpdate":{"mutations":[${entity(id, "hello")},${surface(id)}]}}}"""

    @Test
    fun readsWhatTheAccountCanDo() {
        val p = CommentParse.page(json(ownPage))
        assertEquals("CREATE", p.create)
        val a = p.comments.single()
        assertTrue(a.liked)
        assertEquals("", a.likes)
        assertEquals("1", a.likesLiked)
        assertEquals("LIKE-a", a.like)
        assertEquals("UNLIKE-a", a.unlike)
        assertEquals("REPLY-a", a.replyParams)
    }

    @Test
    fun signedOutNothingCanBeDone() {
        val p = CommentParse.page(
            json(
                """{"onResponseReceivedEndpoints":[{"reloadContinuationItemsCommand":{"continuationItems":[
                {"commentsHeaderRenderer":{"countText":{"runs":[{"text":"1 Comment"}]},"createRenderer":{"commentSimpleboxRenderer":{"prepareAccountEndpoint":{"signInEndpoint":{}}}}}},
                {"commentThreadRenderer":{"commentViewModel":${ownModel("a")}}}]}}],
                "frameworkUpdates":{"entityBatchUpdate":{"mutations":[${entity("a", "hi")},
                {"entityKey":"f-a","payload":{"engagementToolbarSurfaceEntityPayload":{"likeCommand":{"innertubeCommand":{"signInEndpoint":{}}},"replyCommand":{"innertubeCommand":{"signInEndpoint":{}}}}}}]}}}""",
            ),
        )
        assertNull(p.create)
        val a = p.comments.single()
        assertTrue(a.like == null && a.unlike == null && a.replyParams == null && !a.liked)
    }

    @Test
    fun readsAPostedCommentAndAReply() {
        val done = CommentParse.posted(json(made("createCommentAction", """{"commentThreadRenderer":{"commentViewModel":${ownModel("n")}}}""", "n", ""","actionResult":{"status":"STATUS_SUCCEEDED"}""")))
        val c = (done as PostAnswer.Done).comment!!
        assertEquals("n", c.id)
        assertEquals("hello", c.text)
        assertEquals("REPLY-n", c.replyParams)
        // A reply comes without a thread around it, and a status isn't always there.
        val reply = CommentParse.posted(json(made("createCommentReplyAction", ownModel("r"), "r")))
        assertEquals("r", (reply as PostAnswer.Done).comment?.id)
        // It is there, in a form that can't be read.
        assertEquals(PostAnswer.Done(null), CommentParse.posted(json("""{"actions":[{"createCommentAction":{"contents":{"commentThreadRenderer":{"comment":{}}}}}]}""")))
        assertEquals(PostAnswer.Done(null), CommentParse.posted(json("""{"actions":[{"createCommentReplyAction":{}}]}""")))
    }

    @Test
    fun aRefusedCommentIsNoSuccess() {
        val dialog = """{"openPopupAction":{"popup":{"confirmDialogRenderer":{"title":{"runs":[{"text":"Hold on"}]},"dialogMessages":[{"runs":[{"text":"Keep it "},{"text":"friendly"}]}]}}}}"""
        assertEquals(PostAnswer.Refused("Keep it friendly"), CommentParse.posted(json("""{"actionResult":{"status":"STATUS_FAILED"},"actions":[$dialog]}""")))
        assertEquals(PostAnswer.Refused(null), CommentParse.posted(json("""{"actionResult":{"status":"STATUS_FAILED"}}""")))
        // The reason beside the status comes before the dialog's words.
        val why = """"feedbackText":{"runs":[{"text":"Too many "},{"text":"comments"}]}"""
        assertEquals(PostAnswer.Refused("Too many comments"), CommentParse.posted(json("""{"actionResult":{"status":"STATUS_FAILED",$why},"actions":[$dialog]}""")))
        assertEquals(PostAnswer.Refused("No"), CommentParse.posted(json("""{"actionResult":{"status":"STATUS_FAILED","feedbackText":{"simpleText":"No"}}}""")))
        // Without a status or the comment it isn't a yes, and no sure no either.
        assertEquals(PostAnswer.Unclear, CommentParse.posted(json("""{"actions":[$dialog]}""")))
        assertEquals(PostAnswer.Unclear, CommentParse.posted(json("""{"responseContext":{}}""")))
    }

    @Test
    fun aCommentThatIsTakenButNotShownIsHeld() {
        val v = """{"actionResult":{"status":"STATUS_SUCCEEDED"},"actions":[{"openPopupAction":{"popup":{"notificationActionRenderer":{"responseText":{"simpleText":"Held for review"}}}}}]}"""
        assertEquals(PostAnswer.Held("Held for review"), CommentParse.posted(json(v)))
        assertEquals(PostAnswer.Held(null), CommentParse.posted(json("""{"actionResults":[{"status":"STATUS_SUCCEEDED"}]}""")))
    }

    @Test
    fun aLikeIsRefusedByStatusOrByAMessage() {
        assertFalse(CommentParse.refused(json("""{"actionResults":[{"status":"STATUS_SUCCEEDED"}]}""")))
        assertFalse(CommentParse.refused(json("""{"responseContext":{}}""")))
        assertTrue(CommentParse.refused(json("""{"actionResults":[{"status":"STATUS_FAILED"}]}""")))
        assertTrue(CommentParse.refused(json("""{"actions":[{"openPopupAction":{"popup":{"notificationActionRenderer":{}}}}]}""")))
    }

    @Test
    fun findsTheTimesInAText() {
        assertEquals(listOf(83, 3723), TextTimes.find("best at 1:23, and 1:02:03!", null).map { it.seconds })
        assertEquals(emptyList<Int>(), TextTimes.find("4:20 is past the end, 1:99 is none", 200).map { it.seconds })
    }
}
