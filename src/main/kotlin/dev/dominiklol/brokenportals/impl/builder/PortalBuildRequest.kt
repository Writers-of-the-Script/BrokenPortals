package dev.dominiklol.brokenportals.impl.builder

import io.wispforest.endec.Endec
import io.wispforest.endec.StructEndec
import io.wispforest.endec.impl.StructEndecBuilder

data class PortalBuildRequest(
    val action: Int,
    val pos: Long = 0L,
    val other: Long = 0L,
    val front: Int = 0,
    val top: Int = 0,
    val flag: Boolean = false,
    val values: List<Double> = emptyList(),
) {
    enum class Action { CREATE, CONTINUE, FINISH, EDIT, LINK, SIDE, ONE_WAY, MIRROR, UNLINK, REMOVE, UNDO, REDO }

    companion object {
        val ENDEC: StructEndec<PortalBuildRequest> = StructEndecBuilder.of(
            Endec.VAR_INT.fieldOf("action", PortalBuildRequest::action),
            Endec.LONG.fieldOf("pos", PortalBuildRequest::pos),
            Endec.LONG.fieldOf("other", PortalBuildRequest::other),
            Endec.VAR_INT.fieldOf("front", PortalBuildRequest::front),
            Endec.VAR_INT.fieldOf("top", PortalBuildRequest::top),
            Endec.BOOLEAN.fieldOf("flag", PortalBuildRequest::flag),
            Endec.DOUBLE.listOf().fieldOf("values", PortalBuildRequest::values),
            ::PortalBuildRequest
        )
    }
}
