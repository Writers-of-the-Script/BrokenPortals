package dev.dominiklol.brokenportals.impl.action

import kotlin.math.*

object PortalEasing {
    val TYPES = listOf("Linear", "Sine", "Quad", "Cubic", "Quart", "Quint", "Expo", "Circ", "Back", "Elastic", "Bounce")
    val MODES = listOf("In", "Out", "In-out")

    const val IN = 0
    const val OUT = 1
    const val IN_OUT = 2

    @JvmStatic
    fun ease(type: Int, mode: Int, t: Double): Double {
        val x = t.coerceIn(0.0, 1.0)
        return when (mode) {
            IN -> easeIn(type, x)
            OUT -> 1.0 - easeIn(type, 1.0 - x)
            else -> if (x < 0.5) easeIn(type, 2.0 * x) / 2.0 else 1.0 - easeIn(type, 2.0 - 2.0 * x) / 2.0
        }
    }

    private fun easeIn(type: Int, t: Double): Double = when (type) {
        0 -> t
        1 -> 1.0 - cos(t * PI / 2.0)
        2 -> t * t
        3 -> t * t * t
        4 -> t * t * t * t
        5 -> t * t * t * t * t
        6 -> if (t <= 0.0) 0.0 else 2.0.pow(10.0 * t - 10.0)
        7 -> 1.0 - sqrt((1.0 - t * t).coerceAtLeast(0.0))
        8 -> {
            val c1 = 1.70158
            (c1 + 1.0) * t * t * t - c1 * t * t
        }
        9 -> if (t <= 0.0 || t >= 1.0) t else -(2.0.pow(10.0 * t - 10.0)) * sin((t * 10.0 - 10.75) * (2.0 * PI / 3.0))
        10 -> 1.0 - bounceOut(1.0 - t)
        else -> t
    }

    private fun bounceOut(t: Double): Double {
        val n = 7.5625
        val d = 2.75
        return when {
            t < 1.0 / d -> n * t * t
            t < 2.0 / d -> (t - 1.5 / d).let { n * it * it + 0.75 }
            t < 2.5 / d -> (t - 2.25 / d).let { n * it * it + 0.9375 }
            else -> (t - 2.625 / d).let { n * it * it + 0.984375 }
        }
    }
}
