package com.hongguotv.core

import org.junit.Assert.*
import org.junit.Test
import java.util.Locale

class PlaybackSpeedTest {
    @Test fun invalidSavedSpeedsResetToNormal() {
        // 3f 现已是合法的最高档位，用 2.1f / 4f 这类非档位值验证非法回退。
        for(value in listOf(Float.NaN,Float.POSITIVE_INFINITY,0f,-1f,2.1f,4f)) {
            assertEquals(1f,PlaybackSpeed.normalize(value))
        }
        assertEquals(1.5f,PlaybackSpeed.normalize(1.5f))
        // 新增的高倍速档位必须能被 normalize 保留。
        for(value in listOf(2.25f,2.5f,2.75f,3f)) {
            assertEquals(value,PlaybackSpeed.normalize(value))
        }
    }

    @Test fun sliderIndexRoundTripsAcrossAllSteps() {
        assertEquals(10, PlaybackSpeed.options.size)
        for (index in PlaybackSpeed.options.indices) {
            assertEquals(index, PlaybackSpeed.indexOf(PlaybackSpeed.valueAt(index)))
        }
        // 非法值/越界索引回退到 1×。
        assertEquals(PlaybackSpeed.options.indexOf(1f), PlaybackSpeed.indexOf(2.1f))
        assertEquals(1f, PlaybackSpeed.valueAt(-1))
        assertEquals(1f, PlaybackSpeed.valueAt(999))
        assertEquals("3×", PlaybackSpeed.label(3f))
    }

    @Test fun labelsRemainReadableAcrossDeviceLocales() {
        val original=Locale.getDefault()
        try {
            Locale.setDefault(Locale.GERMANY)
            assertEquals("1×",PlaybackSpeed.label(1f))
            assertEquals("1.25×",PlaybackSpeed.label(1.25f))
        } finally { Locale.setDefault(original) }
    }

    @Test fun missingOrUnknownContentPreferenceDefaultsToShort() {
        assertEquals(ContentType.SHORT,ContentType.fromStored(null))
        assertEquals(ContentType.SHORT,ContentType.fromStored("unknown"))
        assertEquals(ContentType.SHORT,ContentType.fromStored("short"))
        assertEquals(ContentType.COMIC,ContentType.fromStored("comic"))
    }
}
