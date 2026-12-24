package com.crawlsight.api.jobs;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.net.URI;
import java.util.List;

class DestinationPolicyTest {
    @Test
    void acceptsOnlyValidatedPublicAddressesAndRetainsTheApprovedResolution() throws Exception {
        var addresses =
                List.of(InetAddress.getByName("8.8.8.8"), InetAddress.getByName("2606:4700::1111"));
        var destination =
                new DestinationPolicy(host -> addresses)
                        .approve(URI.create("https://EXAMPLE.com:443/a/../b#fragment"));
        assertEquals(URI.create("https://example.com/b"), destination.url());
        assertEquals(addresses, destination.addresses());
        assertThrows(UnsupportedOperationException.class, () -> destination.addresses().clear());
    }

    @Test
    void rejectsPrivateLocalAndSpecialUseAddressesEvenInMixedDnsAnswers() throws Exception {
        for (String value :
                List.of(
                        "0.0.0.0",
                        "10.0.0.1",
                        "100.64.1.1",
                        "127.0.0.1",
                        "169.254.169.254",
                        "172.16.0.1",
                        "192.168.0.1",
                        "192.0.2.1",
                        "198.18.0.1",
                        "224.0.0.1",
                        "::1",
                        "fc00::1",
                        "fe80::1",
                        "::ffff:127.0.0.1",
                        "64:ff9b::a00:1",
                        "2001:db8::1",
                        "2002::1")) {
            var addresses = List.of(InetAddress.getByName("8.8.8.8"), InetAddress.getByName(value));
            var policy = new DestinationPolicy(host -> addresses);
            assertThrows(
                    DestinationPolicy.ProhibitedDestinationException.class,
                    () -> policy.approve(URI.create("https://example.com")),
                    value);
        }
    }

    @Test
    void rejectsInvalidUrlsAndLocalNamesBeforeResolving() {
        var policy = new DestinationPolicy(host -> fail("Unexpected DNS lookup: " + host));
        for (String value :
                List.of(
                        "file:///tmp/site",
                        "http://user@example.com",
                        "https://example.com:8443",
                        "http://localhost",
                        "http://service.local",
                        "http://app.internal",
                        "http://router.home.arpa")) {
            assertThrows(
                    IllegalArgumentException.class, () -> policy.approve(URI.create(value)), value);
        }
    }
}
