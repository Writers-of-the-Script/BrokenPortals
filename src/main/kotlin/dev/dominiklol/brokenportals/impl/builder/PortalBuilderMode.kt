package dev.dominiklol.brokenportals.impl.builder

enum class PortalBuilderMode(val id: Int, val label: String, val hint: String) {
    BUILD(31, "Build", "Click an opening, two corners or a portal"),
    CREATE(0, "Create", "Select two corners on the same plane"),
    CREATE_PAIR(1, "Create pair", "Select two corners for each end"),
    OPENING(2, "Detect opening", "Click inside a rectangular opening"),
    LINK(7, "Link", "Select two controllers"),
    MOVE_CONTROLLER(8, "Move controller", "Select a controller, then its new block"),
    COPY(9, "Copy", "Select a controller, then place a copy"),
    WIDER(10, "Width +", "Click a controller to widen it"),
    NARROWER(11, "Width -", "Click a controller to narrow it"),
    TALLER(12, "Height +", "Click a controller to increase its height"),
    SHORTER(13, "Height -", "Click a controller to decrease its height"),
    ROLL(14, "Roll +15°", "Click a controller to adjust roll"),
    PITCH(15, "Pitch 90°", "Click a controller to rotate around its right axis"),
    YAW(16, "Yaw 90°", "Click a controller to rotate around world up"),
    OFFSET_FORWARD(17, "Offset +", "Move the plane forward by 1/16 block"),
    OFFSET_BACK(18, "Offset -", "Move the plane backward by 1/16 block"),
    SHIFT(19, "Shift", "Click a controller face to move the plane by 1/4 block"),
    SIDE(20, "Cycle side", "Change which side accepts crossings"),
    PASS_THROUGH(21, "Pass-through", "Toggle pass-through collision"),
    EDIT(22, "Advanced editor", "Click a controller to open its editor"),
    CONVERT(23, "Convert legacy", "Convert extenders to a fixed-size shape"),
    UNLINK(24, "Unlink", "Click a controller to unlink it"),
    REMOVE(25, "Remove", "Click the same controller twice to remove it"),
    SET_MASTER(26, "Set N:1 master", "Choose the shared exit controller"),
    ADD_ENTRANCE(27, "Add entrance", "Choose a master, then click each entrance"),
    SET_DEFAULT(28, "Set default entrance", "Choose a master, then one of its entrances"),
    MIRROR(29, "Mirror", "Toggle a mirror on an unlinked controller"),
    GRAB_PLANE(30, "Grab plane", "Right-click a plane, aim and right-click to place");

    companion object {
        fun fromId(id: Int): PortalBuilderMode? = entries.firstOrNull { it.id == id }
    }
}
