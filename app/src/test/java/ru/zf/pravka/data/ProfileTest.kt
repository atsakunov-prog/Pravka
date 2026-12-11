package ru.zf.pravka.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Assume.assumeTrue
import org.junit.Test
import ru.zf.pravka.core.Prompts

// Профиль установки (25.09.2026): кто пользуется и какие режимы включены.
// Держим то, что легко сломать: ключ владельца, «ждём ответа», род в чистке
// и то, что у владельца промпт остаётся байт в байт прежним (кэш промпта).
class ProfileTest {

    @Test
    fun `владелец — только ключ sasha, другой Саша владельцем не становится`() {
        assumeFalse("в Правке семьи владельца нет", Profile.FAMILY)
        assertTrue(Profile.of(Profile.Preset.SASHA).owner)
        assertFalse(Profile.of(Profile.Preset.MARIANNA).owner)
        assertEquals("sasha-2", Profile.idFor("Саша"))
        assertEquals("misha", Profile.idFor("Миша"))
        assertEquals("anna-mariya", Profile.idFor("Анна Мария"))
        assertEquals("user", Profile.idFor("  ***  "))
    }

    @Test
    fun `профиль переживает файл, а «ждём ответа» — не профиль`() {
        val p = Profile("misha", "Миша", female = false, modes = setOf(Profile.Mode.SPORT, Profile.Mode.FOOD))
        assertEquals(p, Profile.fromJson(Profile.toJson(p)))
        assertNull(Profile.fromJson(Profile.PENDING_JSON))
    }

    @Test
    fun `незнакомый режим в файле пропускается, пустой список — ничего кроме Правки`() {
        val p = Profile.fromJson("""{"id":"x","name":"X","female":true,"modes":["zasechka","telepatia"]}""")!!
        assertEquals(setOf(Profile.Mode.ZASECHKA), p.modes)
        val none = Profile.fromJson("""{"id":"x","name":"X","modes":[]}""")!!
        assertTrue(none.modes.isEmpty())
    }

    @Test
    fun `у владельца шаблон чистки не меняется ни на байт`() {
        val t = Prompts.CLEAN_CLAUDE
        assertEquals(t, Prompts.forAuthor(t, Prompts.Author.OWNER))
    }

    @Test
    fun `у Марианны — промпт владельца, но женский род и без прозы`() {
        // Владелец, 25.09.2026: «промпты надо ей дать мои, но без художественной
        // прозы и с пониманием, что диктует женщина».
        val t = Prompts.CLEAN_CLAUDE
        val her = Prompts.forAuthor(t, Prompts.Author("Марианна", female = true, owner = false))
        assertTrue(her.contains("Кто диктует: Марианна, женщина."))
        assertTrue(her.contains("в женском роде (\"я подумала\", не \"я подумал\")"))
        assertTrue(her.contains("Она диктует:"))
        assertFalse(her.contains("Кто диктует: мужчина"))
        // Темы владельца на месте…
        assertTrue(her.contains("сделки M&A"))
        assertTrue(her.contains("психотерапия в терминах IFS; еврейские традиции."))
        // …кроме прозы и «жене».
        assertFalse(her.contains("художественную прозу: главы книги"))
        assertFalse(her.contains("эротические"))
        assertFalse(her.contains("род определяется персонажем"))
        assertFalse(her.contains("сообщения жене"))
        assertTrue(her.contains("сообщения родным, детям и коллегам"))
        // Всё до и после абзаца — прежнее.
        assertTrue(her.startsWith(t.substringBefore("Кто диктует:")))
        assertTrue(her.endsWith(t.substring(t.indexOf("Сначала пойми по содержанию"))))
    }

    @Test
    fun `свой текст без маркеров — только род первой строкой`() {
        val own = "Правь текст бережно.\n{DICT}\n{INPUT}"
        val her = Prompts.forAuthor(own, Prompts.Author("Марианна", female = true, owner = false))
        assertTrue(her.startsWith("Кто диктует: Марианна, женщина."))
        assertTrue(her.endsWith(own))
        assertEquals(own, Prompts.forAuthor(own, Prompts.Author.OWNER))
    }

    @Test
    fun `приписка режимам — у владельца пусто, у Марианны её имя и род`() {
        assertEquals("", Prompts.speakerNote(Prompts.Author.OWNER))
        val note = Prompts.speakerNote(Prompts.Author("Марианна", female = true, owner = false))
        assertTrue(note.contains("диктует не Саша, а Марианна (женщина)"))
        assertTrue(note.contains("«я купила», не «я купил»"))
    }


    @Test
    fun `приписка к разговору — в роде автора`() {
        val him = Prompts.assemble("{DICT}\n{INPUT}", "", conversation = "привет")
        val her = Prompts.assemble(
            "{DICT}\n{INPUT}", "", conversation = "привет",
            author = Prompts.Author("Марианна", female = true, owner = false),
        )
        val all = { p: Prompts.PromptParts -> p.stablePrefix + p.dictPart }
        assertTrue(all(him).contains("автор — мужчина, «говорил», а не «говорила»"))
        assertTrue(all(her).contains("автор — женщина, «говорила», а не «говорил»"))
    }

    @Test
    fun `нейтральные категории — без личного владельца, с опорными именами кода`() {
        val names = ZasechkaStore.neutralCategories().map { it.name }
        assertFalse(names.any { it.startsWith("Секс") })
        assertTrue("Учёба" in names)
        for (need in listOf("Сон", "Потери", "Не размечено", "Звонки", "Семья")) assertTrue(need, need in names)
        val hints = ZasechkaStore.neutralCategories().joinToString { it.hint }
        assertFalse(hints.contains("Мариан"))
        assertFalse(hints.contains("Правки"))
    }

    @Test
    fun `Засечка молчит у всех, кроме владельца, пока тумблер не тронут`() {
        assumeFalse("в Правке семьи владельца нет", Profile.FAMILY)
        val sasha = Profile.of(Profile.Preset.SASHA)
        val marianna = Profile.of(Profile.Preset.MARIANNA)
        assertFalse(Profile.zasechkaQuiet(null, sasha))
        assertTrue(Profile.zasechkaQuiet(null, marianna))
        // Слово человека сильнее профиля — в обе стороны.
        assertTrue(Profile.zasechkaQuiet(true, sasha))
        assertFalse(Profile.zasechkaQuiet(false, marianna))
        // Профиль не прочитан (база недоступна) — как было до тумблера.
        assertFalse(Profile.zasechkaQuiet(null, null))
    }

    @Test
    fun `тело у не-владельца — без Сашиных цифр, у владельца промпт байт в байт`() {
        assertEquals("", Prompts.bodyNote(Prompts.Author("Саша", female = false, owner = true)))
        val her = Prompts.bodyNote(Prompts.Author("Марианна", female = true, owner = false))
        assertTrue(her.startsWith(Prompts.speakerNote(Prompts.Author("Марианна", female = true, owner = false))))
        assertTrue(her.contains("«гиря 16 кг»") && her.contains("Сашины, не её"))
        assertTrue(her.contains("Марианна не назвала"))
    }

    @Test
    fun `Правка семьи — без владельца и без режимов, даже если в файле они есть`() {
        assumeTrue("только сборка -Pfamily", Profile.FAMILY)
        val p = Profile.fromJson("""{"id":"sasha","name":"Саша","modes":["zasechka","dela","money"]}""")!!
        assertFalse(p.owner)
        Profile.Mode.entries.forEach { assertFalse(it.title, p.has(it)) }
        assertFalse("не выбран — тоже ничего", Profile.on(null, Profile.Mode.ZASECHKA))
    }

    @Test
    fun `у владельца не выбранный профиль — всё включено, как до профилей`() {
        assumeFalse("в Правке семьи режимов нет", Profile.FAMILY)
        assertTrue(Profile.on(null, Profile.Mode.DELA))
        assertFalse(Profile.on(Profile.of(Profile.Preset.MARIANNA, emptySet()), Profile.Mode.DELA))
    }
}
