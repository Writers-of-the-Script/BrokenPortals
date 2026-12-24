package dev.dominiklol.brokenportals.impl.data

import io.wispforest.endec.Endec
import io.wispforest.endec.StructEndec
import io.wispforest.endec.impl.StructEndecBuilder
import net.minecraft.world.phys.Vec3

data class PortalSnap(
    val id: Int, val x: Double, val y: Double, val z: Double, val yaw: Float, val pitch: Float, val portal: Long,
    val exitStart: Vec3, val crossingSpeed: Double,
) {
    companion object {
        internal val POSITION: StructEndec<Vec3> = StructEndecBuilder.of(
            Endec.DOUBLE.fieldOf("x") { pos: Vec3 -> pos.x },
            Endec.DOUBLE.fieldOf("y") { pos: Vec3 -> pos.y },
            Endec.DOUBLE.fieldOf("z") { pos: Vec3 -> pos.z },
            ::Vec3
        )

        val ENDEC: StructEndec<PortalSnap> = StructEndecBuilder.of(
            Endec.VAR_INT.fieldOf("id", PortalSnap::id),
            Endec.DOUBLE.fieldOf("x", PortalSnap::x),
            Endec.DOUBLE.fieldOf("y", PortalSnap::y),
            Endec.DOUBLE.fieldOf("z", PortalSnap::z),
            Endec.FLOAT.fieldOf("yaw", PortalSnap::yaw),
            Endec.FLOAT.fieldOf("pitch", PortalSnap::pitch),
            Endec.LONG.fieldOf("portal", PortalSnap::portal),
            POSITION.fieldOf("exitStart", PortalSnap::exitStart),
            Endec.DOUBLE.fieldOf("crossingSpeed", PortalSnap::crossingSpeed),
            ::PortalSnap
        )
    }
}
