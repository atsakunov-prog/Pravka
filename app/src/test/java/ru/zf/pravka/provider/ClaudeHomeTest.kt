package ru.zf.pravka.provider

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import ru.zf.pravka.data.Settings

/** Дорога Claude Правки семьи (`docs/family.md`): ключ владельца — в Anthropic, маркер дома — на дверь Дел. */
class ClaudeHomeTest {

    @Test
    fun `ключ владельца — прямо в Anthropic, как было`() {
        val e = ClaudeHome.endpoint("sk-ant-test", door = "https://dela.example/" to "tok")
        assertEquals(ClaudeHome.ANTHROPIC, e.url)
        assertEquals("x-api-key", e.authHeader)
        assertEquals("sk-ant-test", e.authValue)
        assertFalse(e.home)
    }

    @Test
    fun `маркер дома — на дверь Дел токеном устройства, ключа в запросе нет`() {
        val e = ClaudeHome.endpoint(Settings.HOME_CLAUDE, door = "https://dela.example/" to "tok-123")
        assertEquals("https://dela.example/api/claude", e.url)
        assertEquals("Authorization", e.authHeader)
        assertEquals("Bearer tok-123", e.authValue)
        assertTrue(e.home)
    }

    @Test
    fun `маркер дома без подключения — понятный отказ, а не запрос в Anthropic с мусорным ключом`() {
        try {
            ClaudeHome.endpoint(Settings.HOME_CLAUDE, door = null)
            fail("должен был отказать")
        } catch (e: ClaudeProvider.ApiException) {
            assertTrue(e.message!!.contains("не подключён к дому"))
        }
    }

    @Test
    fun `отказы дома — словами для семьи, слово сервера не теряется`() {
        val body = """{"type":"error","error":{"type":"rate_limit_error","message":"На сегодня хватит: 300 чисток диктовки"}}"""
        assertTrue(ClaudeHome.error(401, "").contains("подключи Правку к дому заново"))
        assertEquals("На сегодня хватит: 300 чисток диктовки", ClaudeHome.error(429, body))
        assertTrue(ClaudeHome.error(502, body).startsWith("Домашний сервер не дозвался Claude (502)"))
        assertFalse(ClaudeHome.error(403, "").contains("API-ключ"))
    }
}
