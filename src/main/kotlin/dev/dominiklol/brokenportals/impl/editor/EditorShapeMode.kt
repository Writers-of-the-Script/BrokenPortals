package dev.dominiklol.brokenportals.impl.editor

object EditorShapeMode {
    @Deprecated("Legacy world compatibility")
    const val EXTENDERS = 0
    const val FIXED = 1
    const val INFINITE = 2

    val NAMES = listOf("Extender blocks (legacy)", "Fixed size", "Infinite")
}