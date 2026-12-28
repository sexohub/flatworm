package dev.flatworm.app

import dev.flatworm.app.projects.ProjectRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ProjectRulesTest {

    @Test
    fun acceptsNormalNames() {
        assertNull(ProjectRules.validate("mi-app", emptyList()))
        assertNull(ProjectRules.validate("  Proyecto con espacios  ", listOf("otro")))
        assertNull(ProjectRules.validate("app_v2.final", emptyList()))
        assertNull(ProjectRules.validate("ñandú", emptyList()))
    }

    @Test
    fun rejectsEmptyAndDangerousNames() {
        assertNotNull(ProjectRules.validate("", emptyList()))
        assertNotNull(ProjectRules.validate("   ", emptyList()))
        assertNotNull(ProjectRules.validate("a/b", emptyList()))
        assertNotNull(ProjectRules.validate("a\\b", emptyList()))
        assertNotNull(ProjectRules.validate(".hidden", emptyList()))
        assertNotNull(ProjectRules.validate("..", emptyList()))
        assertNotNull(ProjectRules.validate("con\u0007bell", emptyList()))
        assertNotNull(ProjectRules.validate("x".repeat(ProjectRules.MAX_NAME_LENGTH + 1), emptyList()))
        assertNull(ProjectRules.validate("x".repeat(ProjectRules.MAX_NAME_LENGTH), emptyList()))
    }

    @Test
    fun rejectsCaseInsensitiveDuplicates() {
        assertNotNull(ProjectRules.validate("Blog", listOf("blog")))
        assertNotNull(ProjectRules.validate("  BLOG ", listOf("blog", "app")))
        // Renaming "blog" to "Blog" is allowed because the old name is ignored.
        assertNull(ProjectRules.validate("Blog", listOf("blog", "app"), ignore = "blog"))
        // Trimming happens before comparing.
        assertEquals("blog", "  blog  ".trim())
    }
}
