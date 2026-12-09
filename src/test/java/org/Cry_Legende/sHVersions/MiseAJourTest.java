package org.Cry_Legende.sHVersions;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MiseAJourTest {

    @Test
    void laVersionDuProxyEstLueDansLeTexteDeVelocity() {
        MiseAJour.VersionVelocity v = MiseAJour.VersionVelocity.lire("4.3.2-SNAPSHOT (git-e9292c9f-b56)");
        assertEquals("4.3.2-SNAPSHOT", v.version());
        assertEquals(56, v.build());
        assertEquals(4, v.majeure());
        MiseAJour.VersionVelocity sansBuild = MiseAJour.VersionVelocity.lire("4.3.0");
        assertEquals(-1, sansBuild.build());
        assertEquals(-1, MiseAJour.VersionVelocity.lire("custom").majeure());
    }

    @Test
    void lesVersionsSontTriéesCommeDesNombres() {
        List<String> v = new ArrayList<>(List.of("4.3.1", "4.10.0", "4.3.2-SNAPSHOT", "4.3.2", "4.0.0"));
        v.sort(MiseAJour.COMPARER_VERSIONS.reversed());
        assertEquals(List.of("4.10.0", "4.3.2", "4.3.2-SNAPSHOT", "4.3.1", "4.0.0"), v);
    }

    @Test
    void unBuildPlusRecentEstUneVersionPlusGrandeOuUnNumeroPlusGrand() {
        MiseAJour.VersionVelocity enPlace = MiseAJour.VersionVelocity.lire("4.3.0 (git-abc-b44)");
        assertTrue(new MiseAJour.Build("4.3.2-SNAPSHOT", 56, "BETA", "u", "s").plusRecentQue(enPlace));
        assertTrue(new MiseAJour.Build("4.3.0", 45, "STABLE", "u", "s").plusRecentQue(enPlace));
        assertFalse(new MiseAJour.Build("4.3.0", 44, "STABLE", "u", "s").plusRecentQue(enPlace));
        assertFalse(new MiseAJour.Build("4.2.0", 99, "STABLE", "u", "s").plusRecentQue(enPlace));
        // Numéro de build inconnu : seule une version plus grande compte
        MiseAJour.VersionVelocity inconnu = MiseAJour.VersionVelocity.lire("4.3.0");
        assertFalse(new MiseAJour.Build("4.3.0", 99, "STABLE", "u", "s").plusRecentQue(inconnu));
    }

    @Test
    void lesChainesDUneClasseSontLuesSansLaCharger() throws IOException {
        byte[] classe;
        try (InputStream in = MiseAJourTest.class.getResourceAsStream("MiseAJourTest$Versions.class")) {
            classe = in.readAllBytes();
        }
        Set<String> chaines = MiseAJour.chainesDeClasse(classe);
        assertTrue(chaines.contains("26.4"));
        assertTrue(chaines.contains("1.19.4"));
        assertFalse(chaines.contains("26.5"));
    }

    @SuppressWarnings("unused")
    private enum Versions {
        A(762, "1.19.4"), B(778, "26.4");

        Versions(int protocole, String nom) {
        }
    }
}
