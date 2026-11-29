package com.aegis.chat.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.aegis.chat.i18n.Strings
import com.aegis.chat.i18n.stringsNow

/**
 * Vendor ROMs hide "auto-start" (自启动) and "run in background" behind their own
 * settings apps; there is no public API. WeChat/Telegram solve this with a guided
 * walk-through — this file is the jump table plus its fallback chain.
 *
 * The decision part ([candidates], [pick]) is pure data so the fallback order can
 * be unit-tested; only [open] touches Android, and every step is wrapped in
 * `runCatching` so a stripped OEM build can never crash the settings screen — the
 * last resort is always the stock app-details page, which every device has.
 *
 * Copy: only the text we write ourselves ([RomFamily.label], [RomFamily.hint],
 * [RomAutoStart.guidance]) comes from the string catalog. The individual vendor
 * settings pages keep the vendor's own name (e.g. "MIUI 自启动管理") — translating
 * those would make the entry harder to find on the phone, not easier.
 */
enum class RomFamily {
    Xiaomi,
    Huawei,
    Oppo,
    Vivo,
    Meizu,
    Samsung,
    Other,
    ;

    /** Brand name of the family; brand spellings are the same in every language. */
    val label: String get() = when (this) {
        Xiaomi -> stringsNow().romLabelXiaomi
        Huawei -> stringsNow().romLabelHuawei
        Oppo -> stringsNow().romLabelOppo
        Vivo -> stringsNow().romLabelVivo
        Meizu -> stringsNow().romLabelMeizu
        Samsung -> stringsNow().romLabelSamsung
        Other -> stringsNow().romLabelOther
    }

    /** The short "what to switch" line shown under [label]. */
    val hint: String get() = when (this) {
        Xiaomi -> stringsNow().romHintXiaomi
        Huawei -> stringsNow().romHintHuawei
        Oppo -> stringsNow().romHintOppo
        Vivo -> stringsNow().romHintVivo
        Meizu -> stringsNow().romHintMeizu
        Samsung -> stringsNow().romHintSamsung
        Other -> stringsNow().romHintOther
    }

    val isDomestic: Boolean get() = this != Samsung && this != Other
}

/** One attempt in the fallback chain. */
enum class JumpKind { Component, Action }

/**
 * A place we can try to open. [kind] `Component` targets a vendor settings
 * activity by name; `Action` is a stock intent action (battery list, app details).
 */
data class JumpTarget(
    val kind: JumpKind,
    val label: String,
    val packageName: String? = null,
    val className: String? = null,
    val action: String? = null,
    /** True for the guaranteed last resort (stock app-details page). */
    val isFallback: Boolean = false,
)

object RomAutoStart {

    // The stock settings actions are spelled out instead of reading
    // `android.provider.Settings`, so the whole table stays testable as pure data.
    /** Stock "app info" page — present on every Android device. */
    const val ACTION_APP_DETAILS: String = "android.settings.APPLICATION_DETAILS_SETTINGS"

    /** Battery-optimisation list (no direct per-app request needed). */
    const val ACTION_BATTERY_LIST: String =
        "android.settings.IGNORE_BATTERY_OPTIMIZATION_SETTINGS"

    /** Direct "ignore battery optimisations for this package" dialog. */
    const val ACTION_REQUEST_IGNORE_BATTERY: String =
        "android.settings.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS"

    /**
     * Manufacturer/brand → family. Matches on substrings because OEMs report
     * things like "Redmi", "POCO", "HONOR", "realme", "iQOO" in either field.
     */
    fun familyFor(manufacturer: String?, brand: String?): RomFamily {
        val haystack = listOfNotNull(manufacturer, brand).joinToString(" ").lowercase()
        if (haystack.isBlank()) return RomFamily.Other
        return when {
            listOf("xiaomi", "redmi", "poco", "miui", "hyperos").any { it in haystack } -> RomFamily.Xiaomi
            listOf("huawei", "honor", "harmony", "emui").any { it in haystack } -> RomFamily.Huawei
            listOf("oppo", "realme", "oneplus", "oplus", "coloros").any { it in haystack } -> RomFamily.Oppo
            listOf("vivo", "iqoo", "origin").any { it in haystack } -> RomFamily.Vivo
            listOf("meizu", "flyme").any { it in haystack } -> RomFamily.Meizu
            listOf("samsung", "one ui", "oneui").any { it in haystack } -> RomFamily.Samsung
            else -> RomFamily.Other
        }
    }

    /**
     * Ordered attempts for [family]. The list always ends with the app-details
     * fallback, so the caller can walk it top to bottom and never come up empty.
     *
     * Activity names come from the vendors' own settings apps; they change between
     * ROM versions, which is exactly why several are listed and why the failure
     * path is a normal case, not an exception. Their labels stay untranslated on
     * purpose: that is the name the user sees on that vendor's settings app.
     */
    fun candidates(family: RomFamily, strings: Strings = stringsNow()): List<JumpTarget> = when (family) {
        RomFamily.Xiaomi -> listOf(
            component("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity", "MIUI 自启动管理"),
            component("com.miui.securitycenter", "com.miui.permcenter.permissions.PermissionsEditorActivity", "MIUI 权限管理"),
            component("com.miui.powerkeeper", "com.miui.powerkeeper.ui.HiddenAppsConfigActivity", "MIUI 省电策略"),
            component("com.hyperos.securitycenter", "com.hyperos.permcenter.autostart.AutoStartManagementActivity", "HyperOS 自启动管理"),
        )
        RomFamily.Huawei -> listOf(
            component("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity", "华为 应用启动管理"),
            component("com.huawei.systemmanager", "com.huawei.systemmanager.optimize.process.ProtectActivity", "华为 受保护应用"),
            component("com.hihonor.systemmanager", "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity", "荣耀 应用启动管理"),
        )
        RomFamily.Oppo -> listOf(
            component("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity", "ColorOS 自启动管理"),
            component("com.coloros.safecenter", "com.coloros.safecenter.startupapp.StartupAppListActivity", "ColorOS 自启动（旧版）"),
            component("com.oplus.safecenter", "com.oplus.safecenter.permission.startup.StartupAppListActivity", "ColorOS 12+ 自启动管理"),
            component("com.oplus.battery", "com.oplus.powermanager.fuelgaue.PowerUsageModelActivity", "ColorOS 耗电管理"),
        )
        RomFamily.Vivo -> listOf(
            component("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity", "OriginOS 后台启动"),
            component("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity", "iQOO 后台白名单"),
            component("com.vivo.abe", "com.vivo.applicationbehaviorengine.ui.ExcessivePowerManagerActivity", "OriginOS 耗电管理"),
        )
        RomFamily.Meizu -> listOf(
            component("com.meizu.safe", "com.meizu.safe.security.SHOW_APPSEC", "Flyme 应用权限"),
            component("com.meizu.safe", "com.meizu.safe.permission.SmartBGActivity", "Flyme 后台管理"),
        )
        RomFamily.Samsung -> listOf(
            component("com.samsung.android.lool", "com.samsung.android.sm.ui.battery.BatteryActivity", "One UI 电池"),
            component("com.samsung.android.sm", "com.samsung.android.sm.ui.battery.BatteryActivity", "One UI 电池（旧版）"),
            component("com.samsung.android.lool", "com.samsung.android.sm.ui.battery.BatteryActivity", "One UI 后台限制"),
        )
        RomFamily.Other -> emptyList()
    } + listOf(
        action(ACTION_BATTERY_LIST, strings.romBatteryOptimizationList),
        fallbackDetails(strings),
    )

    /**
     * Walks [targets] in order and returns the first one the device can actually
     * handle. When nothing resolves, the app-details fallback is returned anyway
     * so the caller can still make one blind attempt. [canOpen] is injected (real
     * code asks `PackageManager`, tests pass a predicate), which keeps the
     * ordering and the fallback verifiable without a device.
     */
    fun pick(targets: List<JumpTarget>, canOpen: (JumpTarget) -> Boolean): JumpTarget? =
        targets.firstOrNull { canOpen(it) } ?: targets.lastOrNull { it.isFallback }

    /**
     * Opens the vendor page for [family]; returns the label that was opened, or
     * null when even the app-details page refused (nothing to open at all).
     *
     * Strategy: try each resolvable candidate in order; if `startActivity` still
     * throws (`SecurityException` on MIUI's protected activities,
     * `ActivityNotFoundException` on a renamed one), move to the next; the chain
     * always ends at app details.
     */
    fun open(context: Context, family: RomFamily): String? {
        val targets = candidates(family)
        for (target in targets) {
            if (!resolvable(context, target)) continue
            val intent = intentFor(context, target) ?: continue
            if (runCatching { context.startActivity(intent) }.isSuccess) return target.label
        }
        // Last resort: even if `resolveActivity` lied, app details is worth one
        // blind attempt before we give up and just tell the user where to go.
        val details = fallbackDetails()
        val intent = intentFor(context, details) ?: return null
        return if (runCatching { context.startActivity(intent) }.isSuccess) details.label else null
    }

    /** Direct "ignore battery optimization" dialog, then the list, then app details. */
    fun openBatteryOptimization(context: Context, strings: Strings = stringsNow()): String? {
        val request = Intent(ACTION_REQUEST_IGNORE_BATTERY).apply {
            data = Uri.parse("package:${context.packageName}")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (runCatching { context.startActivity(request) }.isSuccess) return strings.notifIgnoreBattery
        val list = Intent(ACTION_BATTERY_LIST).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (runCatching { context.startActivity(list) }.isSuccess) return strings.romBatteryOptimizationList
        return open(context, RomFamily.Other)
    }

    /** Manual walk-through shown when the jump lands somewhere unexpected. */
    fun guidance(family: RomFamily, strings: Strings = stringsNow()): List<String> = when (family) {
        RomFamily.Xiaomi -> listOf(
            strings.romGuideXiaomi1,
            strings.romGuideXiaomi2,
            strings.romGuideXiaomi3,
            strings.romGuideXiaomi4,
        )
        RomFamily.Huawei -> listOf(
            strings.romGuideHuawei1,
            strings.romGuideHuawei2,
            strings.romGuideHuawei3,
        )
        RomFamily.Oppo -> listOf(
            strings.romGuideOppo1,
            strings.romGuideOppo2,
            strings.romGuideOppo3,
        )
        RomFamily.Vivo -> listOf(
            strings.romGuideVivo1,
            strings.romGuideVivo2,
            strings.romGuideVivo3,
        )
        RomFamily.Meizu -> listOf(
            strings.romGuideMeizu1,
            strings.romGuideMeizu2,
        )
        RomFamily.Samsung -> listOf(
            strings.romGuideSamsung1,
            strings.romGuideSamsung2,
        )
        RomFamily.Other -> listOf(
            strings.romGuideOther1,
            strings.romGuideOther2,
        )
    }

    // -- internals ------------------------------------------------------------

    private fun component(pkg: String, cls: String, label: String) = JumpTarget(
        kind = JumpKind.Component,
        label = label,
        packageName = pkg,
        className = cls,
    )

    private fun action(actionName: String, label: String) = JumpTarget(
        kind = JumpKind.Action,
        label = label,
        action = actionName,
    )

    private fun fallbackDetails(strings: Strings = stringsNow()) = JumpTarget(
        kind = JumpKind.Action,
        label = strings.romAppDetails,
        action = ACTION_APP_DETAILS,
        isFallback = true,
    )

    private fun resolvable(context: Context, target: JumpTarget): Boolean {
        val intent = intentFor(context, target) ?: return false
        return runCatching {
            context.packageManager.resolveActivity(intent, 0) != null
        }.getOrDefault(false)
    }

    /** Builds the concrete intent; null when the target is malformed. */
    fun intentFor(context: Context, target: JumpTarget): Intent? {
        val flags = Intent.FLAG_ACTIVITY_NEW_TASK
        return when (target.kind) {
            JumpKind.Component -> {
                val pkg = target.packageName ?: return null
                val cls = target.className ?: return null
                Intent().setClassName(pkg, cls).addFlags(flags)
            }
            JumpKind.Action -> {
                val actionName = target.action ?: return null
                val intent = Intent(actionName).addFlags(flags)
                if (actionName == ACTION_APP_DETAILS || actionName == ACTION_REQUEST_IGNORE_BATTERY) {
                    intent.data = Uri.parse("package:${context.packageName}")
                }
                intent
            }
        }
    }
}
