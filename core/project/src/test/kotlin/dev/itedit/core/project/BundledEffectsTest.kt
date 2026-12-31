package dev.itedit.core.project

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Every effect shipped in core:media assets must pass the same check as a user import. */
class BundledEffectsTest {
    @Test fun bundledEffectsParse() {
        val dir = File("../media/src/main/assets/effects")
        val files = dir.listFiles { f -> f.extension == "glsl" }.orEmpty()
        assertTrue(files.isNotEmpty(), "no bundled effects at ${dir.absolutePath}")
        for (f in files) {
            val r = ShaderPackFormat.parse(f.readText(), f.name)
            assertTrue(r is ShaderPackFormat.Result.Ok, "${f.name}: $r")
            assertTrue((r as ShaderPackFormat.Result.Ok).pack.commercialOk, "${f.name} licence")
        }
        assertEquals(files.size, files.map { (ShaderPackFormat.parse(it.readText(), it.name) as ShaderPackFormat.Result.Ok).pack.id }.toSet().size)
    }
}
