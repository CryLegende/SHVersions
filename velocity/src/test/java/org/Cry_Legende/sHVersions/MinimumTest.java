package org.Cry_Legende.sHVersions;

import com.velocitypowered.api.network.ProtocolVersion;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MinimumTest {

    private static Map<String, Object> config(String version, String date) {
        Map<String, Object> section = new HashMap<>(Map.of("version", version, "date", date, "fuseau", "Europe/Paris",
            "rappel-pas-sur", List.of("Login")));
        return Map.of("version-minimum", section);
    }

    @Test
    void laDateEstLueALHeureDeParis() throws Exception {
        Minimum m = Minimum.lire(config("1.21.6", "01/02/2027 06:00"));
        assertFalse(m.enVigueur(Instant.parse("2027-02-01T04:59:59Z")));
        assertTrue(m.enVigueur(Instant.parse("2027-02-01T05:00:00Z")));
        assertEquals("1er février", m.jour());
        assertEquals("06:00", m.heure());
        assertEquals("15 mars", Minimum.lire(config("1.21.6", "15/03/2027 06:00")).jour());
    }

    @Test
    void seulesLesVersionsPlusAnciennesSontConcernees() throws Exception {
        Minimum m = Minimum.lire(config("1.21.6", "01/02/2027 06:00"));
        assertEquals(771, m.protocole());
        assertTrue(m.concerne(ProtocolVersion.MINECRAFT_1_19_4));
        assertTrue(m.concerne(ProtocolVersion.MINECRAFT_1_20));
        assertTrue(m.concerne(ProtocolVersion.MINECRAFT_1_21_5));
        assertFalse(m.concerne(ProtocolVersion.MINECRAFT_1_21_6));
        assertFalse(m.concerne(ProtocolVersion.MINECRAFT_1_21_7));
        assertFalse(m.concerne(ProtocolVersion.MAXIMUM_VERSION));
        assertFalse(m.concerne(ProtocolVersion.UNKNOWN));
        assertEquals(java.util.Set.of("login"), m.pasSur());
    }

    @Test
    void sansVersionIlNySePasseRienEtUneFauteEstRefusee() throws Exception {
        assertNull(Minimum.lire(Map.of()));
        assertNull(Minimum.lire(config("", "n'importe quoi")));
        assertThrows(SHVersions.ConfigException.class, () -> Minimum.lire(config("1.21.66", "01/02/2027 06:00")));
        assertThrows(SHVersions.ConfigException.class, () -> Minimum.lire(config("1.21.6", "31/02/2027 06:00")));
        assertThrows(SHVersions.ConfigException.class, () -> Minimum.lire(config("1.21.6", "2027-02-01")));
    }

    @Test
    void apresLaDateLaPlageCommenceALaVersionMinimum() {
        Plage p = Plage.calculer(List.of(762, 770, 771, 772), Map.of("opale", java.util.Set.of(762, 770, 771, 772)),
            n -> "min" + n, n -> "max" + n);
        Plage reste = p.depuis(771, n -> "min" + n);
        assertEquals("min771", reste.min());
        assertEquals("max772", reste.max());
        assertFalse(reste.accepte(770));
        assertTrue(reste.accepte(771));
        assertEquals(p, p.depuis(900, n -> "min" + n));
    }

    @Test
    void unRappelParJourEtParJoueurGardeApresUnRedemarrage(@TempDir Path dossier) {
        Path fichier = dossier.resolve("rappels.yml");
        UUID a = UUID.randomUUID();
        LocalDate lundi = LocalDate.of(2027, 1, 4);
        assertTrue(SHVersions.noterRappel(new Memoire(fichier), a, lundi, 1));
        Memoire relu = new Memoire(fichier);
        assertFalse(SHVersions.noterRappel(relu, a, lundi, 1));
        assertTrue(SHVersions.noterRappel(relu, UUID.randomUUID(), lundi, 1));
        assertTrue(SHVersions.noterRappel(relu, a, lundi.plusDays(1), 1));
        assertFalse(SHVersions.noterRappel(relu, a, lundi.plusDays(2), 2));
        assertTrue(SHVersions.noterRappel(relu, a, lundi.plusDays(3), 2));
    }
}
