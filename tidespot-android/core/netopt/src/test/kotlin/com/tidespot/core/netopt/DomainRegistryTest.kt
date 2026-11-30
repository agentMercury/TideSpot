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

    @Test
    fun apiHostsAndBasemapHostsAreSplit() {
        // API 域归属 apiHosts，不含底图 CDN
        assertTrue("api.open-meteo.com" in DomainRegistry.apiHosts)
        assertTrue("photon.komoot.io" in DomainRegistry.apiHosts)
        assertFalse("tiles.openfreemap.org" in DomainRegistry.apiHosts)
        assertFalse("basemaps.cartocdn.com" in DomainRegistry.apiHosts)
        // 底图域归属 basemapHosts，不含 API
        assertTrue("tiles.openfreemap.org" in DomainRegistry.basemapHosts)
        assertTrue("basemaps.cartocdn.com" in DomainRegistry.basemapHosts)
        assertFalse("api.open-meteo.com" in DomainRegistry.basemapHosts)
        // 并集 = hosts
        assertTrue(DomainRegistry.hosts.containsAll(DomainRegistry.apiHosts))
        assertTrue(DomainRegistry.hosts.containsAll(DomainRegistry.basemapHosts))
    }
}
