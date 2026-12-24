// anything that you want without an import goes here!
@file:Suppress("NOTHING_TO_INLINE")

import net.thebrokenscript.gradle.BuildInfo
import net.thebrokenscript.gradle.BuildInfo.Companion.buildInfo
import org.gradle.api.NamedDomainObjectContainer
import org.gradle.api.NamedDomainObjectProvider
import org.gradle.api.Project
import org.gradle.jvm.toolchain.JavaLanguageVersion
import org.gradle.jvm.toolchain.JavaToolchainSpec
import org.gradle.jvm.toolchain.JvmVendorSpec
import org.gradle.kotlin.dsl.assign

val Project.build: BuildInfo
    get() = buildInfo

/**
 * note that this can't be used in buildscripts and must be copied:
 * `operator fun String.invoke() = prop(this)`
 * because you can't enable context receivers in buildscripts :(
 */
context(proj: Project)
inline operator fun String.invoke() = proj.prop(this)

// for when you're not in a Project context
fun Project.prop(name: String): String =
    findProperty(name) as? String
        ?: error("Property $name not found for project $path")

fun Project.propOr(name: String, default: String): String =
    findProperty(name) as? String ?: default

// gradle doesn't have a lazy version of this? idk why
inline fun <T : Any> NamedDomainObjectContainer<T>.maybeRegister(
    name: String, noinline config: T.() -> Unit = {}
): NamedDomainObjectProvider<T> {
    val provider = if (this.names.contains(name)) this.named(name) else this.register(name)
    provider.configure(config)
    return provider
}

fun configureJava(tc: JavaToolchainSpec) {
    tc.languageVersion = JavaLanguageVersion.of(21)

    // Use JBR so we get better hot reloading
    tc.vendor = JvmVendorSpec.JETBRAINS
}
