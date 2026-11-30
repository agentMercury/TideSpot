package com.tidespot.core.netopt

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DomainRegistryTest {

    @Test
    fun containsAllTideSpotHosts() {
        val hosts = DomainRegistry.hosts
        assertTrue("api.open-meteo.com" in hosts)
        assertTrue("marine-api.open-meteo.com" in hosts)
        assertTrue("geocoding-api.open-meteo.com" in hosts)
        assertTrue("api.bigdatacloud.net" in hosts)
        assertTrue("photon.komoot.io" in hosts)
        assertTrue("auth.marine.copernicus.eu" in hosts)
        assertTrue("wmts.marine.copernicus.eu" in hosts)
        assertTrue("tiles.openfreemap.org" in hosts)
        assertTrue("basemaps.cartocdn.com" in hosts)
    }

    @Test
    fun excludesThirdPartyHost() {
        assertFalse("evil.example.com" in DomainRegistry.hosts)
    }
}
