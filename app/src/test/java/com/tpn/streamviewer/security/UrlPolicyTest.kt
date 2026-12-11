package com.tpn.streamviewer.security

import java.net.InetAddress
import java.net.UnknownHostException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UrlPolicyTest {
    private var saved: String? = null
    private val resolved = HashMap<String, List<InetAddress>>()
    private val policy = UrlPolicy(
        { saved },
        { host -> resolved[host] ?: throw UnknownHostException(host) }
    )

    private fun ip(text: String): InetAddress = InetAddress.getByName(text)

    private fun ok(raw: String): String {
        val result = policy.check(raw)
        assertTrue("expected ok for $raw", result is UrlCheck.Ok)
        return (result as UrlCheck.Ok).url
    }

    private fun rejected(raw: String?) {
        assertTrue("expected rejection for $raw", policy.check(raw) is UrlCheck.Rejected)
    }

    @Test
    fun privateLinkLocalAndLoopbackAddressesAreAllowed() {
        for (u in listOf(
            "http://192.168.1.5:1984", "http://10.0.0.2:1984", "http://172.16.5.5:1984",
            "http://172.31.255.255:1984", "http://169.254.1.1:1984", "http://127.0.0.1:1984",
            "https://192.168.1.5", "http://[::1]:1984", "http://[fd00::1]:1984", "http://[fe80::1]:1984"
        )) {
            ok(u)
        }
    }

    @Test
    fun sharedAddressSpaceIsAllowedOnlyInsideItsRange() {
        ok("http://100.64.0.1:1984")
        ok("http://100.127.255.254:1984")
        rejected("http://100.63.255.255:1984")
        rejected("http://100.128.0.1:1984")
    }

    @Test
    fun publicAndUnspecifiedAddressesAreRefused() {
        for (u in listOf(
            "http://8.8.8.8:1984", "http://1.1.1.1", "http://172.32.0.1:1984", "http://172.15.0.1:1984",
            "http://192.169.1.1:1984", "http://0.0.0.0:1984", "http://224.0.0.1:1984",
            "http://[2001:db8::1]:1984", "http://[::]:1984"
        )) {
            rejected(u)
        }
    }

    @Test
    fun oddIpv4SpellingsAreNotTrusted() {
        rejected("http://010.0.0.1:1984")
        rejected("http://999.1.1.1:1984")
        rejected("http://192.168.1.256:1984")
    }

    @Test
    fun onlyHttpAndHttpsAreAccepted() {
        for (u in listOf("ftp://192.168.1.5", "file:///etc/passwd", "javascript:alert(1)", "gopher://192.168.1.5", "http://", "http:///path")) {
            rejected(u)
        }
        rejected(null)
        rejected("")
        rejected("   ")
    }

    @Test
    fun queryAndFragmentAreRefused() {
        rejected("http://192.168.1.5:1984?x=1")
        rejected("http://192.168.1.5:1984/#top")
    }

    @Test
    fun urlIsNormalised() {
        assertEquals("http://192.168.1.5:1984", ok("http://192.168.1.5:1984/"))
        assertEquals("http://192.168.1.5:1984", ok("  192.168.1.5:1984  "))
        assertEquals("https://10.0.0.2", ok("https://10.0.0.2"))
    }

    @Test
    fun namesMustResolveOnlyToAllowedAddresses() {
        resolved["nvr.local"] = listOf(ip("192.168.1.9"))
        resolved["mixed.example.com"] = listOf(ip("192.168.1.9"), ip("8.8.8.8"))
        resolved["public.example.com"] = listOf(ip("8.8.8.8"))
        resolved["localhost"] = listOf(ip("127.0.0.1"))
        ok("http://nvr.local:1984")
        ok("http://localhost:1984")
        rejected("http://mixed.example.com:1984")
        rejected("http://public.example.com:1984")
        rejected("http://unknown.example.com:1984")
    }

    @Test
    fun theSavedHostIsAlwaysAllowed() {
        saved = "http://go2rtc.example.com:1984"
        ok("https://go2rtc.example.com:1984")
        ok("http://GO2RTC.example.com")
        rejected("http://other.example.com:1984")
        assertTrue(policy.isSavedServer("http://go2rtc.example.com:1984/"))
        assertTrue(policy.isSavedServer("go2rtc.example.com:1984"))
        assertFalse(policy.isSavedServer("http://go2rtc.example.com:1985"))
        assertFalse(policy.isSavedServer(null))
    }

    @Test
    fun withNothingSavedNothingIsTheSavedServer() {
        assertFalse(policy.isSavedServer("http://192.168.1.5:1984"))
    }
}
