package dev.dominiklol.brokenportals.impl.data

import io.wispforest.endec.Endec
import io.wispforest.endec.StructEndec
import io.wispforest.endec.impl.StructEndecBuilder

data class PortalReject(
    val portal: Long, val x: Double, val y: Double, val z: Double,
    val stopSide: Int = 0, val retryable: Boolean = false,
) {
    companion object {
        val ENDEC: StructEndec<PortalReject> = StructEndecBuilder.of(
            Endec.LONG.fieldOf("portal", PortalReject::portal),
            Endec.DOUBLE.fieldOf("x", PortalReject::x),
            Endec.DOUBLE.fieldOf("y", PortalReject::y),
            Endec.DOUBLE.fieldOf("z", PortalReject::z),
            Endec.INT.fieldOf("stopSide", PortalReject::stopSide),
            Endec.BOOLEAN.fieldOf("retryable", PortalReject::retryable),
            ::PortalReject
        )
    }
}