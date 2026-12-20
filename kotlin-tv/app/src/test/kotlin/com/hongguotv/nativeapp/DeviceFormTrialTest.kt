// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp

import android.content.pm.PackageManager
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * 「电视设备仅试用一次手机界面」状态机验证。
 *
 * 覆盖：
 * 1. 真电视 + 标记位 + 偏好=手机 → 冷启动回归 AUTO（硬件判定回电视），并清除标记。
 * 2. 电视上用户后来手动改回电视/自动 → 尊重最后选择，不强行回 AUTO（但标记仍清除）。
 * 3. 手机硬件即使误写标记与手机偏好 → 不触发回归（两端都能用，无需强制）。
 * 4. 标记位的清除：消费一次后不再重复触发。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DeviceFormTrialTest {

    private val app get() = RuntimeEnvironment.getApplication()

    @After
    fun tearDown() {
        DeviceFormDetector.resetForTest()
        DeviceFormPrefs.markPhoneTrial(app, false)
        DeviceFormPrefs.writeMode(app, DisplayMode.AUTO)
    }

    @Suppress("DEPRECATION")
    private fun forceHardware(isTv: Boolean) {
        DeviceFormDetector.resetForTest()
        val pm = shadowOf(app.packageManager)
        if (isTv) {
            pm.setSystemFeature(PackageManager.FEATURE_TELEVISION, true)
            pm.setSystemFeature(PackageManager.FEATURE_LEANBACK, true)
            pm.setSystemFeature(PackageManager.FEATURE_TOUCHSCREEN, false)
        } else {
            pm.setSystemFeature(PackageManager.FEATURE_TELEVISION, false)
            pm.setSystemFeature(PackageManager.FEATURE_LEANBACK, false)
            pm.setSystemFeature(PackageManager.FEATURE_TOUCHSCREEN, true)
        }
    }

    @Test
    fun `tv hardware trial returns to auto and clears flag`() {
        forceHardware(isTv = true)
        assertEquals(DeviceForm.TV, DeviceFormDetector.hardwareForm(app))
        DeviceFormPrefs.writeMode(app, DisplayMode.PHONE)
        DeviceFormPrefs.markPhoneTrial(app, true)

        assertTrue(DeviceFormPrefs.consumePhoneTrial(app))

        assertEquals(DisplayMode.AUTO, DeviceFormPrefs.readMode(app))
        assertEquals(DeviceForm.TV, DeviceFormDetector.detect(app))
    }

    @Test
    fun `tv hardware respects manual switch back to tv`() {
        forceHardware(isTv = true)
        DeviceFormPrefs.writeMode(app, DisplayMode.TV)
        DeviceFormPrefs.markPhoneTrial(app, true)

        assertFalse(DeviceFormPrefs.consumePhoneTrial(app))

        assertEquals(DisplayMode.TV, DeviceFormPrefs.readMode(app))
    }

    @Test
    fun `phone hardware never forced back regardless of flag`() {
        forceHardware(isTv = false)
        assertEquals(DeviceForm.PHONE, DeviceFormDetector.hardwareForm(app))
        DeviceFormPrefs.writeMode(app, DisplayMode.PHONE)
        DeviceFormPrefs.markPhoneTrial(app, true)

        assertFalse(DeviceFormPrefs.consumePhoneTrial(app))

        assertEquals(DisplayMode.PHONE, DeviceFormPrefs.readMode(app))
        assertEquals(DeviceForm.PHONE, DeviceFormDetector.detect(app))
    }

    @Test
    fun `flag consumed only once`() {
        forceHardware(isTv = true)
        DeviceFormPrefs.writeMode(app, DisplayMode.PHONE)
        DeviceFormPrefs.markPhoneTrial(app, true)

        assertTrue(DeviceFormPrefs.consumePhoneTrial(app))
        // 消费后 mode 已是 AUTO；再手动写回 PHONE，也不该再触发回归（标记已清）。
        DeviceFormPrefs.writeMode(app, DisplayMode.PHONE)
        assertFalse(DeviceFormPrefs.consumePhoneTrial(app))
        assertEquals(DisplayMode.PHONE, DeviceFormPrefs.readMode(app))
    }
}
