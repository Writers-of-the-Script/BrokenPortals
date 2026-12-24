package dev.dominiklol.brokenportals.api

sealed interface PortalResult<out T> {
    data class Ok<T>(val value: T) : PortalResult<T>
    data class Err(val failure: PortalFailure) : PortalResult<Nothing>

    fun getOrNull(): T? = (this as? Ok<T>)?.value
    val isOk: Boolean get() = this is Ok
}