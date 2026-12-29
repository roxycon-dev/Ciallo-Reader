package com.example.source.impl

import com.example.comments.CommentJson
import com.example.comments.commentValue
import com.example.source.SourceResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class ManagedComickCommentTest {
    @Test fun mapsOnlyPublicFieldsAndFlattensNestedChildren() = runBlocking {
        var requests = 0
        val source = ManagedComickSource(ManagedComickRules()) { url, accept ->
            requests++
            assertEquals("https://comick.art/api/comments/N3SLQsD-chapter-232-en", url.toString())
            assertEquals("application/json", accept)
            """{"data":[{"id":12973412,"content":"Root","username":"Reader","created_at":"2026-12-29",
                "up_vote":5,"down_vote":2,"user_email":"private@example.test","children":[
                  {"id":12978375,"content":"Reply","username":"Guest","created_at":"2026-12-30",
                   "up_vote":1,"down_vote":3,"user_email":{"secret":"nested@example.test"},"children":[
                     {"id":12978376,"content":"Nested","user_email":"missing-name@example.test","children":[]}
                   ]}
                ]}]}"""
        }
        val chapter = "a-comic\u0001N3SLQsD//chapter//232//en"
        assertTrue(source.supportsNovelComments)
        assertEquals(0, source.getChapterCommentSummary("a-comic", "").commentValue().chapterCommentCount)
        val page = source.getChapterComments("a-comic", chapter).commentValue()
        val root = page.items.single()
        assertEquals("Reader", root.author)
        assertEquals(3, root.likes)
        assertEquals(2, root.replyCount)
        assertTrue(root.hasReplies)
        assertFalse(root.canLoadMoreReplies)
        assertEquals(listOf("12978375", "12978376"), root.replies.map { it.id })
        assertEquals(listOf("Guest", ""), root.replies.map { it.author })
        assertEquals(0, root.replies.first().likes)
        val serialized = CommentJson.page(page).toString()
        assertFalse(serialized.contains("user_email") || serialized.contains("@example.test"))
        assertEquals(1, source.getChapterCommentSummary("a-comic", chapter).commentValue().chapterCommentCount)
        assertTrue(source.getChapterComments("different-book", chapter) is SourceResult.Error)
        assertEquals(2, requests)
    }
}
