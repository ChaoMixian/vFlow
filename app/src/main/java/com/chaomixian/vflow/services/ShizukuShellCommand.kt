package com.chaomixian.vflow.services

import android.os.DeadObjectException
import android.os.RemoteException
import android.os.TransactionTooLargeException

internal fun IShizukuUserService.execShizukuShellCommand(command: String): ShellManager.ShellCommandResult {
    val result = try {
        execWithLargeResult(command)
    } catch (e: IncompatibleClassChangeError) {
        if (e !is NoSuchMethodError && e !is AbstractMethodError) throw e
        null
    } catch (e: RemoteException) {
        if (!e.isMissingLargeResultMethod()) throw e
        null
    } catch (e: RuntimeException) {
        if (!e.isMissingLargeResultMethod()) throw e
        null
    }
    if (result != null) return result.result

    // An unversioned AIDL proxy can return null for an unhandled transaction with an empty reply.
    // Retry only when the service did not handle the new method, since shell commands may mutate state.
    val legacy = try {
        execWithResult(command)
    } catch (e: TransactionTooLargeException) {
        return ShellManager.ShellCommandResult(
            output = "Error: Shell command or output exceeded the legacy Binder transaction limit",
            exitCode = -1,
            success = false
        )
    }
    return ShellManager.ShellCommandResult(
        output = legacy.getString("output").orEmpty(),
        exitCode = legacy.getInt("exitCode", -1),
        success = legacy.getBoolean("success", false)
    )
}

private fun Exception.isMissingLargeResultMethod(): Boolean {
    if (this is DeadObjectException || this is TransactionTooLargeException) return false
    val detail = message.orEmpty()
    return detail.contains("unknown transaction", ignoreCase = true) ||
        detail.contains("UNKNOWN_TRANSACTION", ignoreCase = true) ||
        (detail.contains("execWithLargeResult", ignoreCase = true) &&
            (detail.contains("unimplemented", ignoreCase = true) ||
                detail.contains("not implemented", ignoreCase = true)))
}
