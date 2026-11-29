package com.aegis.chat

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aegis.chat.data.HomeRow
import com.aegis.chat.i18n.Lang
import com.aegis.chat.i18n.SelectedLangTag
import com.aegis.chat.ui.NotificationPrefs
import com.aegis.chat.ui.NotificationPrefsStore
import com.aegis.chat.ui.ThemeAccent
import com.aegis.chat.ui.buildDarkScheme
import com.aegis.chat.ui.buildLightScheme
import com.aegis.chat.ui.CustomChatBackground
import com.aegis.chat.ui.rowRecencyRank
import com.aegis.chat.ui.sortHomeRows
import com.aegis.chat.ui.totalUnreadOf
import com.aegis.chat.ui.unreadBadgeText
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * Theme + unread presentation invariants:
 *  - every accent really repaints the M3 background roles (not just primary),
 *  - text/background pairs keep WCAG AA contrast in light and dark mode,
 *  - unread ordering/badges/counters behave as specified,
 *  - the custom chat background store persists per scope and can be reset.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class ThemeAndUnreadTest {

    // -- colour maths ---------------------------------------------------------

    private fun channel(value: Float): Double {
        val c = value.toDouble()
        return if (c <= 0.03928) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
    }

    private fun luminance(color: Color): Double =
        0.2126 * channel(color.red) + 0.7152 * channel(color.green) + 0.0722 * channel(color.blue)

    private fun contrast(a: Color, b: Color): Double {
        val la = luminance(a)
        val lb = luminance(b)
        return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
    }

    private fun assertContrast(label: String, foreground: Color, background: Color, minimum: Double = 4.5) {
        val ratio = contrast(foreground, background)
        assertTrue("$label contrast was $ratio", ratio >= minimum)
    }

    // -- theme -----------------------------------------------------------------

    @Test
    fun everyAccentRepaintsBackgroundRoles() {
        val tealLight = buildLightScheme(ThemeAccent.Teal)
        val tealDark = buildDarkScheme(ThemeAccent.Teal)
        ThemeAccent.entries.forEach { accent ->
            val light = buildLightScheme(accent)
            val dark = buildDarkScheme(accent)
            assertTrue(
                "${accent.label} light background must change with the accent",
                channelDistance(light.background, tealLight.background) > 0.01 ||
                    accent == ThemeAccent.Teal,
            )
            assertTrue(
                "${accent.label} light top/bottom bar role must change with the accent",
                channelDistance(light.surfaceContainer, tealLight.surfaceContainer) > 0.01 ||
                    accent == ThemeAccent.Teal,
            )
            assertTrue(
                "${accent.label} dark surfaces must change with the accent",
                channelDistance(dark.background, tealDark.background) > 0.01 ||
                    accent == ThemeAccent.Teal,
            )
            // Light is light, dark is dark.
            assertTrue("${accent.label} light bg luminance", luminance(light.background) > 0.6)
            assertTrue("${accent.label} dark bg luminance", luminance(dark.background) < 0.2)
            // Bars are distinguishable from the page background.
            assertNotEquals("${accent.label} light bar/page identical", light.surfaceContainer, light.background)
            assertNotEquals("${accent.label} dark bar/page identical", dark.surfaceContainer, dark.background)
        }
    }

    @Test
    fun textRolesKeepReadableContrastInLightMode() {
        ThemeAccent.entries.forEach { accent ->
            val scheme = buildLightScheme(accent)
            assertContrast("${accent.label} onSurface/surface", scheme.onSurface, scheme.surface)
            assertContrast("${accent.label} onBackground/background", scheme.onBackground, scheme.background)
            assertContrast(
                "${accent.label} onSurfaceVariant/surfaceContainer",
                scheme.onSurfaceVariant,
                scheme.surfaceContainer,
            )
            assertContrast("${accent.label} onPrimary/primary", scheme.onPrimary, scheme.primary)
            assertContrast(
                "${accent.label} onPrimaryContainer/primaryContainer",
                scheme.onPrimaryContainer,
                scheme.primaryContainer,
            )
            assertContrast("${accent.label} onSecondary/secondary", scheme.onSecondary, scheme.secondary)
            assertContrast(
                "${accent.label} onSecondaryContainer/secondaryContainer",
                scheme.onSecondaryContainer,
                scheme.secondaryContainer,
            )
            assertContrast("${accent.label} onTertiary/tertiary", scheme.onTertiary, scheme.tertiary)
            assertContrast(
                "${accent.label} onTertiaryContainer/tertiaryContainer",
                scheme.onTertiaryContainer,
                scheme.tertiaryContainer,
            )
            assertContrast("${accent.label} onError/error", scheme.onError, scheme.error)
        }
    }

    @Test
    fun textRolesKeepReadableContrastInDarkMode() {
        ThemeAccent.entries.forEach { accent ->
            val scheme = buildDarkScheme(accent)
            assertContrast("${accent.label} dark onSurface/surface", scheme.onSurface, scheme.surface)
            assertContrast("${accent.label} dark onBackground/background", scheme.onBackground, scheme.background)
            assertContrast(
                "${accent.label} dark onSurfaceVariant/surfaceContainer",
                scheme.onSurfaceVariant,
                scheme.surfaceContainer,
            )
            assertContrast("${accent.label} dark onPrimary/primary", scheme.onPrimary, scheme.primary)
            assertContrast(
                "${accent.label} dark onPrimaryContainer/primaryContainer",
                scheme.onPrimaryContainer,
                scheme.primaryContainer,
            )
            assertContrast("${accent.label} dark onSecondary/secondary", scheme.onSecondary, scheme.secondary)
            assertContrast("${accent.label} dark onTertiary/tertiary", scheme.onTertiary, scheme.tertiary)
        }
    }

    private fun channelDistance(a: Color, b: Color): Double =
        (kotlin.math.abs(a.red - b.red) + kotlin.math.abs(a.green - b.green) +
            kotlin.math.abs(a.blue - b.blue)).toDouble()

    // -- unread UI helpers -----------------------------------------------------

    private fun row(
        id: String,
        unread: Int,
        time: String = "",
        lastMessageAtMillis: Long = 0L,
        muted: Boolean = false,
        kind: String = "",
    ) = HomeRow(
        id = id,
        channel = kind != "dm",
        title = id,
        preview = "",
        time = time,
        unread = unread,
        color = Color(0xFF006A67),
        initial = "?",
        kind = kind,
        muted = muted,
        lastMessageAtMillis = lastMessageAtMillis,
    )

    @Test
    fun unreadConversationsComeFirstThenRecency() {
        val sorted = sortHomeRows(
            listOf(
                row("read-new", 0, lastMessageAtMillis = 900),
                row("unread-old", 2, lastMessageAtMillis = 100),
                row("read-old", 0, lastMessageAtMillis = 50),
                row("unread-new", 5, lastMessageAtMillis = 800),
                row("muted-unread", 1, lastMessageAtMillis = 300, muted = true),
            ),
        )
        assertEquals(listOf("unread-new", "muted-unread", "unread-old", "read-new", "read-old"), sorted.map { it.id })
    }

    @Test
    fun recencyFallsBackToFormattedTimeWhenNoTimestamp() {
        val sorted = sortHomeRows(
            listOf(
                row("morning", 0, time = "09:10"),
                row("evening", 0, time = "21:30"),
                row("unknown", 0, time = "昨天"),
                row("older", 0, time = "10-20 18:00"),
            ),
        )
        // Today labels beat older dates; unknown labels keep their trailing order.
        assertEquals(listOf("evening", "morning", "older", "unknown"), sorted.map { it.id })
        assertTrue(rowRecencyRank("21:30") > rowRecencyRank("09:10"))
        assertTrue(rowRecencyRank("09:10") > rowRecencyRank("10-20 18:00"))
    }

    @Test
    fun unreadTotalCountsMutedChatsAndBadgeCapsAt99() {
        assertEquals(9, totalUnreadOf(listOf(row("a", 2), row("b", 0), row("c", 7, muted = true))))
        assertEquals("5", unreadBadgeText(5))
        assertEquals("99", unreadBadgeText(99))
        assertEquals("99+", unreadBadgeText(100))
    }

    // -- custom chat background store -----------------------------------------

    @Test
    fun customBackgroundPersistsPerScopeAndCanBeReset() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val png = java.util.Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNkYPhfDwAChwGA60e6kgAAAABJRU5ErkJggg==",
        )
        try {
            val global = CustomChatBackground.storeBytes(context, png)
            assertNotNull(global)
            assertEquals(global, CustomChatBackground.getBackground(context))
            assertTrue(CustomChatBackground.hasCustomBackground())

            val scoped = CustomChatBackground.storeBytes(context, png, scopeKey = "srv/acc")
            assertNotNull(scoped)
            assertEquals(scoped, CustomChatBackground.getBackground(context, "srv/acc"))
            // Different scope must not leak into the global default.
            assertEquals(global, CustomChatBackground.getBackground(context))
        } finally {
            CustomChatBackground.clearBackground(context)
            CustomChatBackground.clearBackground(context, "srv/acc")
        }
        assertEquals(null, CustomChatBackground.getBackground(context))
        assertTrue(!CustomChatBackground.hasCustomBackground())
    }

    // -- notification prefs store ---------------------------------------------

    @Test
    fun notificationPrefsPersistAndSummariseRealState() {
        // 0.1.x：`summary` 走 i18n（stringsNow()），Robolectric 默认系统语言是 en，
        // 写死中文的断言会拿到 "On: Direct chats"。这里固定中文，验证的仍是
        // 「按真实开关状态拼摘要」这件事，而不是默认语言的巧合。
        SelectedLangTag.tag = Lang.ZH_CN.tag
        try {
            val context = ApplicationProvider.getApplicationContext<android.content.Context>()
            try {
                NotificationPrefsStore.update(
                    context,
                    NotificationPrefs(privateChats = true, channels = false, groups = false, sound = false, vibrate = true),
                )
                NotificationPrefsStore.attach(context)
                val stored = NotificationPrefsStore.current
                assertEquals(true, stored.privateChats)
                assertEquals(false, stored.channels)
                assertEquals("已开启：私聊", stored.summary)
            } finally {
                NotificationPrefsStore.update(context, NotificationPrefs())
            }
            assertEquals("全部开启 · 声音 + 震动", NotificationPrefsStore.current.summary)
        } finally {
            SelectedLangTag.reset()
        }
    }
}
