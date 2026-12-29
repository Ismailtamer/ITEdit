package dev.itedit.core.ai

import dev.itedit.core.project.Captions
import dev.itedit.core.project.ProjectDocument
import dev.itedit.core.subtitle.SubtitleCue
import dev.itedit.core.timeline.Timeline
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class AgentToolsTest {
    private var n = 0
    private val ids = { "id${n++}" }
    private fun empty() = ProjectDocument(id = "p", name = "P", createdAtMs = 0, modifiedAtMs = 0, timeline = Timeline.empty())
    private fun send(doc: ProjectDocument, json: String) = AgentTools.handle(json, doc, ids) { emptyList() }
    private fun obj(s: String?) = Json.parseToJsonElement(s!!).jsonObject

    @Test fun `lists every tool with a schema`() {
        val r = obj(send(empty(), """{"jsonrpc":"2.0","id":1,"method":"tools/list"}""").response)
        val names = r["result"]!!.jsonObject["tools"]!!.jsonArray.map { it.jsonObject["name"]!!.jsonPrimitive.content }
        assertEquals(listOf("get_project", "remove_silences", "remove_fillers", "caption_style", "transitions", "snap_to_beats", "cut_sentences"), names)
    }

    @Test fun `initialize answers and notifications get no reply`() {
        val r = obj(send(empty(), """{"jsonrpc":"2.0","id":"a","method":"initialize","params":{}}""").response)
        assertEquals("itedit", r["result"]!!.jsonObject["serverInfo"]!!.jsonObject["name"]!!.jsonPrimitive.content)
        assertNull(send(empty(), """{"jsonrpc":"2.0","method":"notifications/initialized"}""").response)
    }

    @Test fun `a tool call is one step and returns the new document`() {
        val (doc, _) = Captions.import(empty(), listOf(SubtitleCue(0, 1_000_000, "Hi")), ids)
        val reply = send(doc, """{"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"caption_style","arguments":{"color":"yellow","bold":true}}}""")
        assertNotEquals(doc, reply.doc)
        assertEquals(false, obj(reply.response)["result"]!!.jsonObject["isError"]!!.jsonPrimitive.boolean)
        assertTrue(Captions.style(reply.doc, "s1").bold)
    }

    @Test fun `a blocked or invalid call changes nothing and says why`() {
        val doc = empty()
        val blocked = send(doc, """{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"remove_fillers"}}""")
        assertSame(doc, blocked.doc)
        assertTrue(obj(blocked.response)["result"]!!.jsonObject["isError"]!!.jsonPrimitive.boolean)
        val bad = send(doc, """{"jsonrpc":"2.0","id":4,"method":"tools/call","params":{"name":"transitions","arguments":{"kind":"nope"}}}""")
        assertSame(doc, bad.doc)
        assertTrue(obj(bad.response)["result"]!!.jsonObject["isError"]!!.jsonPrimitive.boolean)
    }

    @Test fun `unknown tools, unknown methods and garbage are errors`() {
        val doc = empty()
        assertEquals(-32602, obj(send(doc, """{"jsonrpc":"2.0","id":5,"method":"tools/call","params":{"name":"delete_everything"}}""").response)["error"]!!.jsonObject["code"]!!.jsonPrimitive.content.toInt())
        assertEquals(-32601, obj(send(doc, """{"jsonrpc":"2.0","id":6,"method":"resources/list"}""").response)["error"]!!.jsonObject["code"]!!.jsonPrimitive.content.toInt())
        assertEquals(-32700, obj(send(doc, "not json").response)["error"]!!.jsonObject["code"]!!.jsonPrimitive.content.toInt())
    }

    @Test fun `get_project is read only`() {
        val doc = empty()
        val r = send(doc, """{"jsonrpc":"2.0","id":7,"method":"tools/call","params":{"name":"get_project"}}""")
        assertSame(doc, r.doc)
        assertTrue(r.response!!.contains("Project"))
    }
}
