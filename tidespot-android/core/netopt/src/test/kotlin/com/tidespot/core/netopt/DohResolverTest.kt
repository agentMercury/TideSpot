package com.tidespot.core.netopt

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DohResolverTest {

    @Test
    fun parsesGoogleStyleAnswer() {
        val body = """{"Status":0,"Answer":[{"name":"api.open-meteo.com","type":1,"TTL":60,"data":"1.2.3.4"},{"name":"api.open-meteo.com","type":1,"TTL":60,"data":"5.6.7.8"}]}"""
        val ips = DohResolver.parseAnswerIps(body, DohEndpoint.ParseStyle.GOOGLE)
        assertEquals(listOf("1.2.3.4", "5.6.7.8"), ips)
    }

    @Test
    fun nonZeroStatusReturnsEmpty() {
        val body = """{"Status":3,"Answer":[]}"""
        assertTrue(DohResolver.parseAnswerIps(body, DohEndpoint.ParseStyle.GOOGLE).isEmpty())
    }

    @Test
    fun aliStyleWithoutTypeParses() {
        val body = """{"Status":0,"Answer":[{"name":"x","data":"9.9.9.9"}]}"""
        assertEquals(listOf("9.9.9.9"), DohResolver.parseAnswerIps(body, DohEndpoint.ParseStyle.ALI))
    }

    @Test
    fun filtersNonUsableAddresses() {
        val body = """{"Status":0,"Answer":[{"type":1,"data":"0.0.0.0"},{"type":1,"data":"127.0.0.1"},{"type":1,"data":"1.2.3.4"}]}"""
        assertEquals(listOf("1.2.3.4"), DohResolver.parseAnswerIps(body, DohEndpoint.ParseStyle.GOOGLE))
    }

    @Test
    fun isUsableIpv4Checks() {
        assertTrue(DohResolver.isUsableIpv4("1.2.3.4"))
        assertFalse(DohResolver.isUsableIpv4("0.0.0.0"))
        assertFalse(DohResolver.isUsableIpv4("127.0.0.1"))
        assertFalse(DohResolver.isUsableIpv4("::1"))
    }

    @Test
    fun malformedReturnsEmpty() {
        assertTrue(DohResolver.parseAnswerIps("not-json", DohEndpoint.ParseStyle.GOOGLE).isEmpty())
    }
}
