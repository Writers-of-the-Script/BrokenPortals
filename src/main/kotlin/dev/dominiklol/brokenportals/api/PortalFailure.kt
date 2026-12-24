package dev.dominiklol.brokenportals.api

enum class PortalFailure {
    INVALID_ORIENTATION,
    PLACE_FAILED,
    OCCUPIED,
    NOT_LOADED,
    NOT_A_PORTAL,
    NOT_LINKED,
    SAME_PORTAL,
    OUT_OF_RANGE,
    MIRROR_MISMATCH,
    SIZE_MISMATCH,
    INCOMPATIBLE,
    FILTERED,
    NO_ROOM,
}