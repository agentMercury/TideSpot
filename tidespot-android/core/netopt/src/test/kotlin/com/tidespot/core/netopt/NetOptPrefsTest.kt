package com.tidespot.core.netopt

import kotlin.test.Test
import kotlin.test.assertEquals

class NetOptPrefsTest {

    @Test
    fun constantsMatchFeatureSettingsContract() {
        // 必须与 :feature:settings SettingsKeys.NET_OPT_DNS_ENABLED 及 :app PREFS_NAME 一致
        assertEquals("settings.netOptDnsEnabled", NetOptPrefs.KEY_ENABLED)
        assertEquals("settings.netOptBasemapDnsEnabled", NetOptPrefs.KEY_BASEMAP_ENABLED)
        assertEquals("tidespot.settings", NetOptPrefs.PREFS_NAME)
    }
}
