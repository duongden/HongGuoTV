// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

object PlaybackSpeed {
    /** 可选倍速档位。滑块以索引 0..lastIndex 逐档推进，UI 用 [label] 展示。 */
    val options = listOf(0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f, 2.25f, 2.5f, 2.75f, 3f)
    /** 滑块档位（索引）→ 倍速值；越界时回退到 1×。 */
    fun valueAt(index: Int): Float = options.getOrNull(index) ?: 1f
    /** 倍速值 → 滑块档位（索引）；不在档位表时回退到 1× 的索引，供滑块初值使用。 */
    fun indexOf(value: Float): Int {
        val i = options.indexOf(value)
        return if (i >= 0) i else options.indexOf(1f)
    }
    fun normalize(value: Float) = value.takeIf { it in options } ?: 1f
    fun label(value: Float) = value.toString().removeSuffix(".0") + "×"
}
