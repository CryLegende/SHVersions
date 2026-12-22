package org.Cry_Legende.sHVersions;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VersionsTest {

    @Test
    void lesVersionsSontTriéesCommeDesNombres() {
        List<String> v = new ArrayList<>(List.of("5.9.1", "5.13.2", "5.13.10", "5.13.3-SNAPSHOT", "5.13.3", "5.2"));
        v.sort(Versions.ORDRE.reversed());
        assertEquals(List.of("5.13.10", "5.13.3", "5.13.3-SNAPSHOT", "5.13.2", "5.9.1", "5.2"), v);
    }

    @Test
    void deuxPréversionsDuMêmeNuméroSeDépartagentParLeBuild() {
        assertTrue(Versions.ORDRE.compare("5.13.3-SNAPSHOT+1171", "5.13.3-SNAPSHOT+1170") > 0);
        assertTrue(Versions.ORDRE.compare("5.13.3", "5.13.3-SNAPSHOT+1171") > 0);
        assertEquals(0, Versions.ORDRE.compare("5.13.2", "5.13.2"));
        // 5.13 et 5.13.0 sont la même version
        assertEquals(0, Versions.ORDRE.compare("5.13", "5.13.0"));
    }

    @Test
    void uneVersionPubliéeNeContientQueDesNombres() {
        assertTrue(Versions.estRelease("5.13.2"));
        assertFalse(Versions.estRelease("5.13.3-SNAPSHOT"));
        assertFalse(Versions.estRelease("5.13.0-skyhand"));
        assertFalse(Versions.estRelease("5.13.0-mc26.4-SNAPSHOT"));
        assertFalse(Versions.estRelease(""));
        assertFalse(Versions.estRelease(null));
    }

    @Test
    void lesNombresSeulsServentÀComparerUnJarÀUneSortie() {
        assertEquals("2.2.5", Versions.nombres("2.2.5-SNAPSHOT (b143-822957f)"));
        assertEquals("2.2.5", Versions.nombres("2.2.5"));
        assertEquals("5.13.3", Versions.nombres("5.13.3-SNAPSHOT+1171"));
        assertEquals(2, Versions.majeure("2.2.5-SNAPSHOT"));
        assertEquals(-1, Versions.majeure("custom"));
    }
}
