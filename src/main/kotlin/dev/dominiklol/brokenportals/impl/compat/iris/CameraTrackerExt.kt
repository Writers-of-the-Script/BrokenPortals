package dev.dominiklol.brokenportals.impl.compat.iris

interface CameraTrackerExt {
    fun `bp$save`(): DoubleArray?
    fun `bp$restore`(state: DoubleArray?)
}
