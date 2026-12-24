package dev.dominiklol.brokenportals.impl.compat.sable.natives

import org.slf4j.Logger
import org.slf4j.LoggerFactory
import java.io.*
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.*
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream

object PortalNativesLoader {
    private val LOG: Logger = LoggerFactory.getLogger("Portal/SableNatives")
    private const val BUNDLE = "natives/portal_rapier/portal_rapier_binaries.zip"
    private const val ABI = "natives/portal_rapier/sable_abi.txt"

    @JvmStatic
    fun prepare(rapier3d: Class<*>): Path? {
        try {
            if ("false".equals(System.getProperty("portal.sable.customNatives", "true"), ignoreCase = true)) {
                LOG.info("Custom Sable natives disabled by -Dportal.sable.customNatives=false; portal physics falls back to the basic mode")
                return null
            }

            val name = nativeName()

            if (name == null) {
                LOG.warn(
                    "No portal_rapier build for {} / {}; using Sable's natives",
                    System.getProperty("os.name"),
                    System.getProperty("os.arch")
                )
                return null
            }

            if (!abiMatches(rapier3d)) return null

            val library = readFromBundle(name)

            if (library == null) {
                LOG.warn("{} is not in {}; using Sable's natives", name, BUNDLE)
                return null
            }

            val hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(library)).substring(0, 16)
            val dot = name.lastIndexOf('.')
            val dir = Paths.get(".portal", "natives")

            Files.createDirectories(dir)

            val target = dir.resolve(name.substring(0, dot) + "-" + hash + name.substring(dot))

            if (!Files.exists(target) || Files.size(target) != library.size.toLong()) {
                val tmp = Files.createTempFile(dir, "portal_rapier", ".tmp")

                Files.write(tmp, library)

                try {
                    Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
                } catch (_: IOException) {
                    // atomic failed
                    Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING)
                }
            }

            return target.toAbsolutePath()
        } catch (t: Throwable) {
            LOG.error("Could not prepare portal_rapier natives; using Sable's natives", t)
            return null
        }
    }

    @JvmStatic
    fun loaded(path: Path) {
        PortalRapierNatives.markAvailable()
        LOG.info("Loaded portal_rapier natives from {}", path)
    }

    @JvmStatic
    fun failed(path: Path, t: Throwable) {
        LOG.error("Loading {} failed; using Sable's natives", path, t)
    }

    private fun nativeName(): String? {
        val os = System.getProperty("os.name", "").lowercase()
        val arch = System.getProperty("os.arch", "").lowercase()

        val a = when {
            arch == "arm" || arch.startsWith("aarch64") || arch == "arm64" -> "aarch64"
            arch == "amd64" || arch == "x86_64" -> "x86_64"
            else -> return null
        }

        if (os.contains("win")) return "portal_rapier_" + a + "_windows.dll"
        if (os.contains("mac") || os.contains("darwin")) return "portal_rapier_" + a + "_macos.dylib"
        if (os.contains("linux")) return "portal_rapier_" + a + "_linux.so"

        return null
    }

    @Throws(IOException::class)
    private fun abiMatches(rapier3d: Class<*>): Boolean {
        val expected = TreeSet<String>()

        open(ABI).use {
            if (it == null) {
                LOG.warn("{} missing from the portal jar; using Sable's natives", ABI)
                return false
            }

            val reader = BufferedReader(InputStreamReader(it, StandardCharsets.UTF_8))
            var line: String?

            while ((reader.readLine().also { l -> line = l }) != null) {
                line = line!!.trim()

                if (line.isNotEmpty() && !line.startsWith("#")) expected.add(line)
            }
        }

        val actual = TreeSet<String>()

        for (m in rapier3d.getDeclaredMethods()) {
            if (Modifier.isNative(m.modifiers)) actual.add(m.name + " " + descriptor(m))
        }

        if (actual == expected) return true

        val missing = TreeSet(actual)

        missing.removeAll(expected)

        val extra = TreeSet(expected)

        extra.removeAll(actual)

        LOG.warn(
            "This Sable version's native surface differs from the one portal_rapier was built for (Sable 2.0.6); " + "using Sable's natives. Portal physics falls back to the basic mode. New in Sable: {}; gone from Sable: {}",
            missing,
            extra
        )

        return false
    }

    private fun descriptor(m: Method): String {
        val sb = StringBuilder("(")

        for (p in m.parameterTypes) sb.append(p.descriptorString())

        return sb.append(')').append(m.returnType.descriptorString()).toString()
    }

    @Throws(IOException::class)
    private fun readFromBundle(name: String): ByteArray? {
        open(BUNDLE).use { raw ->
            if (raw == null) return null

            ZipInputStream(raw).use { zip ->
                var e: ZipEntry?

                while ((zip.getNextEntry().also { e = it }) != null) {
                    if (e!!.getName() != name) continue

                    val out = ByteArrayOutputStream(4 shl 20)

                    zip.transferTo(out)

                    return out.toByteArray()
                }
            }
        }

        return null
    }

    private fun open(path: String): InputStream? {
        var res = PortalNativesLoader::class.java.getResourceAsStream("/$path")

        if (res == null) res = PortalNativesLoader::class.java.getClassLoader().getResourceAsStream(path)

        return res
    }
}
