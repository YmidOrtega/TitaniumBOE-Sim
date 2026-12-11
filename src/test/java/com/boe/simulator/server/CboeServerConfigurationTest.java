package com.boe.simulator.server;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Map;

import org.junit.jupiter.api.Test;

import com.boe.simulator.server.config.ServerConfiguration;

class CboeServerConfigurationTest {

    @Test
    void noEnvironment_usesTheDefaultPorts_andNoDefaultEfid() {
        ServerConfiguration config = CboeServer.configurationFrom(Map.of());

        assertEquals(8081, config.getPort());
        assertEquals(8082, config.getV3UnitizedPort());
        assertEquals(8083, config.getV3ConveniencePort());
        assertEquals(8084, config.getV3SecondaryPort());
        assertNull(config.getPortAttributes().defaultClearingFirm());
        assertNull(config.getTradeDeskUser(), "The Trade Desk stays closed");
    }

    @Test
    void environment_overridesPorts_andZeroClosesABoeV3Port() {
        ServerConfiguration config = CboeServer.configurationFrom(Map.of(
                "BOE_PORT", "9081", "BOE3_UNITIZED_PORT", "9082", "BOE3_CONVENIENCE_PORT", "0", "BOE3_SECONDARY_PORT", "0"));

        assertEquals(9081, config.getPort());
        assertEquals(9082, config.getV3UnitizedPort());
        assertEquals(0, config.getV3ConveniencePort());
        assertEquals(0, config.getV3SecondaryPort());
    }

    @Test
    void defaultEfid_isTrimmed_blankMeansNone_andInvalidStopsStartup() {
        assertEquals("DFLT", CboeServer.configurationFrom(Map.of("BOE_DEFAULT_EFID", " DFLT ")).getPortAttributes().defaultClearingFirm());
        assertNull(CboeServer.configurationFrom(Map.of("BOE_DEFAULT_EFID", "  ")).getPortAttributes().defaultClearingFirm());
        assertThrows(IllegalArgumentException.class, () -> CboeServer.configurationFrom(Map.of("BOE_DEFAULT_EFID", "AB1")));
    }

    @Test
    void tradeDeskUser_isTrimmed_andBlankKeepsTheDeskClosed() {
        assertEquals("DESK", CboeServer.configurationFrom(Map.of("BOE_TRADE_DESK_USER", " DESK ")).getTradeDeskUser());
        assertNull(CboeServer.configurationFrom(Map.of("BOE_TRADE_DESK_USER", " ")).getTradeDeskUser());
    }
}
