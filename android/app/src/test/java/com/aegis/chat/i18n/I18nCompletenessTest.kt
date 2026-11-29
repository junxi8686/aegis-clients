package com.aegis.chat.i18n

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/**
 * Guards the shared i18n layer (Task-30).
 *
 * The five [Strings] implementations are written by hand in five languages, so the real
 * risks are: a member missing from one language (the compiler catches that), a member
 * left blank, Chinese left over in an English/Spanish/Russian file, and a parameterised
 * member whose placeholder never gets substituted (`"{n} members"`).
 *
 * Note on scripts: Japanese legitimately uses kanji, so "no CJK in anything but Chinese"
 * cannot be enforced literally. Instead:
 *  - `en` / `es` / `ru` must contain **no** CJK ideographs at all;
 *  - `ja` must contain no character that exists only in Simplified Chinese
 *    (们 / 这 / 时 / 发 …), which is what a forgotten translation actually looks like.
 */
class I18nCompletenessTest {

    private val implementations: Map<String, Strings> = linkedMapOf(
        "zh-CN" to StringsZh,
        "en" to StringsEn,
        "ja" to StringsJa,
        "es" to StringsEs,
        "ru" to StringsRu,
    )

    /** Every member of the contract, sorted for stable failure messages. */
    private fun contractMembers(): List<Method> =
        Strings::class.java.declaredMethods
            .filter { Modifier.isPublic(it.modifiers) }
            .filter { !it.isSynthetic }
            .filter { it.returnType == String::class.java }
            .filter { !it.name.contains('$') }
            .sortedBy { signature(it) }

    private fun implementationMembers(type: Class<*>): List<Method> =
        type.declaredMethods
            .filter { Modifier.isPublic(it.modifiers) }
            .filter { !it.isSynthetic }
            .filter { it.returnType == String::class.java }
            .filter { !it.name.contains('$') }
            .sortedBy { signature(it) }

    private fun signature(method: Method): String =
        method.name + method.parameterTypes.joinToString(",", "(", ")") { it.simpleName }

    /** Arguments that satisfy every parameter type used by [Strings]. */
    private fun argumentsFor(method: Method): Array<Any?> = Array(method.parameterTypes.size) { index ->
        when (method.parameterTypes[index]) {
            Int::class.javaPrimitiveType, Integer::class.java -> 3
            Long::class.javaPrimitiveType, java.lang.Long::class.java -> 3L
            Boolean::class.javaPrimitiveType, java.lang.Boolean::class.java -> true
            else -> "X"
        }
    }

    private fun read(strings: Strings, member: Method): String {
        val args = argumentsFor(member)
        val value = try {
            member.invoke(strings, *args)
        } catch (error: java.lang.reflect.InvocationTargetException) {
            fail("${strings.javaClass.simpleName}.${signature(member)} threw ${error.targetException}")
            error
        }
        return value as String
    }

    @Test
    fun `every language implements exactly the contract`() {
        val contract = contractMembers()
        assertTrue(
            "The copy inventory shrank unexpectedly: only ${contract.size} members",
            contract.size >= 1000,
        )
        val expected = contract.map { signature(it) }
        implementations.forEach { (tag, strings) ->
            val actual = implementationMembers(strings.javaClass).map { signature(it) }
            assertEquals("$tag does not match the Strings contract", expected, actual)
        }
    }

    @Test
    fun `no member is blank in any language`() {
        val blank = mutableListOf<String>()
        implementations.forEach { (tag, strings) ->
            contractMembers().forEach { member ->
                if (read(strings, member).isBlank()) blank += "$tag ${signature(member)}"
            }
        }
        assertTrue("Blank copy:\n" + blank.joinToString("\n"), blank.isEmpty())
    }

    @Test
    fun `latin implementations contain no CJK ideographs`() {
        val cjk = Regex("[\\u4E00-\\u9FFF]")
        val leftovers = mutableListOf<String>()
        listOf("en" to StringsEn, "es" to StringsEs, "ru" to StringsRu).forEach { (tag, strings) ->
            contractMembers().forEach { member ->
                val value = read(strings, member)
                if (cjk.containsMatchIn(value)) leftovers += "$tag ${member.name} = $value"
            }
        }
        assertTrue("Untranslated Chinese found:\n" + leftovers.joinToString("\n"), leftovers.isEmpty())
    }

    @Test
    fun `japanese contains no simplified-chinese-only characters`() {
        val simplifiedOnly = Regex(
            "[们这说时发从么对给见让问题业样电关开终结还边门铁钱银认识读语页录删键击输设备频链选择确请员务记账码图]"
        )
        val leftovers = mutableListOf<String>()
        contractMembers().forEach { member ->
            val value = read(StringsJa, member)
            if (simplifiedOnly.containsMatchIn(value)) leftovers += "ja ${member.name} = $value"
        }
        assertTrue("Untranslated Chinese found:\n" + leftovers.joinToString("\n"), leftovers.isEmpty())
    }

    @Test
    fun `parameterised members substitute every placeholder`() {
        val functions = contractMembers().filter { it.parameterCount > 0 }
        assertTrue("Expected parameterised copy to exist", functions.isNotEmpty())
        val broken = mutableListOf<String>()
        implementations.forEach { (tag, strings) ->
            functions.forEach { member ->
                val value = read(strings, member)
                if (value.isBlank() || value.contains('{') || value.contains('}')) {
                    broken += "$tag ${signature(member)} = $value"
                }
            }
        }
        assertTrue("Unsubstituted placeholders:\n" + broken.joinToString("\n"), broken.isEmpty())
    }

    @Test
    fun `lang resolution accepts full tags and falls back to the system locale`() {
        assertEquals(Lang.ZH_CN, Lang.fromTag("zh-CN"))
        assertEquals(Lang.ZH_CN, Lang.fromTag("zh"))
        assertEquals(Lang.ZH_CN, Lang.fromTag("zh-Hans-CN"))
        assertEquals(Lang.EN, Lang.fromTag("en"))
        assertEquals(Lang.EN, Lang.fromTag("en-GB"))
        assertEquals(Lang.JA, Lang.fromTag("ja-JP"))
        assertEquals(Lang.ES, Lang.fromTag("es-MX"))
        assertEquals(Lang.RU, Lang.fromTag("ru-RU"))
        assertEquals(Lang.fromSystem(), Lang.fromTag(Lang.SYSTEM))
        assertEquals(Lang.fromSystem(), Lang.fromTag(""))
        assertEquals(Lang.fromSystem(), Lang.fromTag("kl-GL"))
        assertEquals(Lang.fromSystem(), Lang.fromTag(" SYSTEM "))
    }

    @Test
    fun `stringsFor returns the implementation for each language`() {
        assertSame(StringsZh, stringsFor(Lang.ZH_CN))
        assertSame(StringsEn, stringsFor(Lang.EN))
        assertSame(StringsJa, stringsFor(Lang.JA))
        assertSame(StringsEs, stringsFor(Lang.ES))
        assertSame(StringsRu, stringsFor(Lang.RU))
        assertSame(StringsJa, stringsFor("ja-JP"))
    }

    @Test
    fun `provider preference beats caller default and caller default beats system`() {
        assertEquals("ja", resolveLangTag("en", "ja"))
        assertEquals("ru", resolveLangTag("ru", "system"))
        assertEquals("ru", resolveLangTag(Lang.SYSTEM, "ru"))
        assertEquals(Lang.systemTag(), resolveLangTag(Lang.SYSTEM, Lang.SYSTEM))
        assertFalse(resolveLangTag("", "").isBlank())
    }

    /**
     * `stringsNow` consults the stored preference, which other tests may have changed, so
     * only the "always returns real copy, never null/blank" part is asserted here; the
     * preference precedence itself is covered by the pure [resolveLangTag] test above.
     */
    @Test
    fun `non-composable accessor returns real copy`() {
        listOf("en", "zh-CN", "ja", "es", "ru", Lang.SYSTEM, "", "unsupported-tag").forEach { tag ->
            val strings = stringsNow(tag)
            assertFalse("blank copy for tag '$tag'", strings.commonCancel.isBlank())
            assertFalse("blank copy for tag '$tag'", strings.appName.isBlank())
        }
    }
}
