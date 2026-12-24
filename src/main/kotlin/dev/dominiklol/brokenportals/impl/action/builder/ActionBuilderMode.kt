package dev.dominiklol.brokenportals.impl.action.builder

internal enum class ActionBuilderMode(val label: String, val hint: String) {
    PLACE("Place action", "Place and select an Action block"),
    TARGET("Set target", "Select an action, then the portal it moves"),
    ADD_AREA("Add trigger area", "Add an area by choosing two corners"),
    REMOVE_AREA("Remove trigger area", "Select an action, then aim at an area to remove"),
    TEST("Test action", "Run the clicked action silently"),
    RESET("Reset action", "Undo movement from the clicked action"),
}
