package dev.itedit.core.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class UpdatesFeedTest {
    private val releases = """[
      {"name":"","tag_name":"v0.1.9","body":"Fixes\r\n  text","html_url":"https://github.com/a/b/releases/v0.1.9","published_at":"2027-01-01T08:00:00Z"},
      {"name":"old","tag_name":"v0.1.1","html_url":"https://x","published_at":"2026-12-01T08:00:00Z"},
      {"name":"rc","tag_name":"v2","html_url":"https://x","published_at":"2027-02-01T08:00:00Z","prerelease":true},
      {"name":"d","tag_name":"v3","html_url":"https://x","published_at":null,"draft":true}]"""

    @Test fun releasesTakeNewestPublishedOnly() {
        val own = UpdatesFeed.parseReleases(UpdatesFeed.OWN_REPO, releases, limit = 5)
        assertEquals(listOf("ITEdit v0.1.9", "ITEdit v0.1.1"), own.map { it.title })
        assertEquals("Fixes text", own[0].body)
        assertEquals(UpdateItem.KIND_RELEASE, own[0].kind)
        val dep = UpdatesFeed.parseReleases("androidx/media", releases)
        assertEquals("media v0.1.9", dep.single().title)
        assertEquals(UpdateItem.KIND_DEPENDENCY, dep.single().kind)
    }

    @Test fun curatedDropsNonHttpsLinksAndBlankEntries() {
        val items = UpdatesFeed.parseCurated("""{"items":[{"id":"a","title":"A","url":"http://x"},{"id":"","title":"B"},{"id":"c","title":"C","url":"https://c"}]}""")
        assertEquals(listOf("a", "c"), items.map { it.id })
        assertEquals("", items[0].url)
        assertEquals("https://c", items[1].url)
    }

    @Test fun mergeSortsNewestFirstAndCountsUnread() {
        val a = UpdateItem("1", "one", date = "2026-12-01")
        val b = UpdateItem("2", "two", date = "2027-01-01T08:00:00Z")
        val merged = UpdatesFeed.merge(listOf(a, b), listOf(a.copy(title = "dup")))
        assertEquals(listOf("2", "1"), merged.map { it.id })
        assertEquals(2, UpdatesFeed.unread(merged, ""))
        assertEquals(1, UpdatesFeed.unread(merged, "2026-12-15"))
        assertEquals(0, UpdatesFeed.unread(merged, UpdatesFeed.newest(merged)))
        assertTrue(UpdatesFeed.decode(UpdatesFeed.encode(merged)) == merged)
    }

    @Test fun sameDaySuggestionIsUnreadAfterEarlierReleaseWasSeen() {
        val release = UpdateItem("r", "rel", date = "2027-01-01T08:00:00Z")
        val seen = UpdatesFeed.newest(listOf(release))
        val suggestion = UpdateItem("s", "sug", date = "2027-01-01")
        assertEquals(1, UpdatesFeed.unread(listOf(release, suggestion), seen))
        assertEquals(0, UpdatesFeed.unread(listOf(release, suggestion), UpdatesFeed.newest(listOf(release, suggestion))))
    }
}
