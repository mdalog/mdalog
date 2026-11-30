package com.mdalog.mcp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.InetAddress;
import org.junit.jupiter.api.Test;

/** Bind 127.0.0.1, refuse anything else. */
class LoopbackBindGuardTest {

    @Test
    void anUnsetAddressBindsLoopback() {
        assertEquals(InetAddress.getLoopbackAddress().isLoopbackAddress(), LoopbackBindGuard.check("").isLoopbackAddress());
        assertEquals("127.0.0.1", LoopbackBindGuard.check("").getHostAddress());
    }

    @Test
    void loopbackFormsAreAccepted() {
        assertTrue(LoopbackBindGuard.check("127.0.0.1").isLoopbackAddress());
        assertTrue(LoopbackBindGuard.check("localhost").isLoopbackAddress());
        assertTrue(LoopbackBindGuard.check("::1").isLoopbackAddress());
    }

    @Test
    void everyOtherBindAddressIsRefusedWithTheReason() {
        for (String address : new String[]{"0.0.0.0", "10.1.2.3", "::", "192.168.1.10"}) {
            IllegalStateException e = assertThrows(IllegalStateException.class,
                    () -> LoopbackBindGuard.check(address), address + " must be refused");
            assertTrue(e.getMessage().startsWith("mdalog-mcp: refusing to bind " + address), e.getMessage());
            assertTrue(e.getMessage().contains("no CORS and no auth on the MCP endpoint"), e.getMessage());
            assertTrue(e.getMessage().contains("mdalog + workflow-write surface"), e.getMessage());
        }
    }
}
