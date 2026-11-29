package com.aegis.chat.data

import com.aegis.chat.i18n.Strings
import com.aegis.chat.i18n.stringsNow

/*
 * 备份容器相关的三个异常（S4-3 后 MigrateClient 已在 shared/jvmCommonMain，
 * 需要能解析它们；原来它们和 BackupCrypto 一起留在 android，导致
 * shared 编译时 unresolved）。
 */

/** The container is malformed, truncated, or was modified after writing. */
class BackupFormatException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** The container is intact but the password does not open it. */
class BackupPasswordException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** The archive belongs to another account and the caller did not allow that. */
class BackupAccountMismatchException(
    val accountId: String,
    val accountNickname: String,
    strings: Strings = stringsNow(),
) : Exception(strings.backupAccountMismatch(accountNickname.ifBlank { accountId }))
