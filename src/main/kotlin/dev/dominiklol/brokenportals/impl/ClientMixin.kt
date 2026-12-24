package dev.dominiklol.brokenportals.impl

/**
 * Should be used on mixins that mix into common classes but should run only on "Client" side
 */
@Retention(AnnotationRetention.BINARY)
@Target(AnnotationTarget.CLASS)
annotation class ClientMixin
