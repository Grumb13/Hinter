package dev.grumb13.hinter.services

/** The process might already have applied a mutation before the reply was lost. */
internal fun commandUncertain(result: String?): Boolean =
    result == "Error: command timed out" || result == "Error: incomplete command output"

/** Null exit status means timeout. Partial output is not a successful command. */
internal fun commandOutcome(exitCode: Int?, output: String, complete: Boolean): String = when {
    exitCode == null -> "Error: command timed out"
    exitCode != 0 -> when {
        output.contains("not supported", true) -> "Error: mode not supported"
        output.contains("is not of game type", true) -> "Error: package is not of game type"
        else -> "Error: command exited with status $exitCode"
    }
    !complete -> "Error: incomplete command output"
    else -> output
}
