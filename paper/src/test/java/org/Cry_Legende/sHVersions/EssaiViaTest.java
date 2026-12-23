package org.Cry_Legende.sHVersions;

import org.junit.jupiter.api.Test;

import java.time.LocalTime;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EssaiViaTest {

    @Test
    void lEssaiSeFaitDansLaPlageMêmeSiElleePasseMinuit() {
        LocalTime debut = LocalTime.of(3, 30);
        LocalTime fin = LocalTime.of(5, 15);
        assertTrue(EssaiVia.dans(debut, debut, fin));
        assertFalse(EssaiVia.dans(fin, debut, fin));
        assertFalse(EssaiVia.dans(LocalTime.of(14, 0), debut, fin));
        assertTrue(EssaiVia.dans(LocalTime.of(23, 50), LocalTime.of(23, 0), LocalTime.of(2, 0)));
        assertTrue(EssaiVia.dans(LocalTime.of(1, 0), LocalTime.of(23, 0), LocalTime.of(2, 0)));
        assertFalse(EssaiVia.dans(LocalTime.of(3, 0), LocalTime.of(23, 0), LocalTime.of(2, 0)));
        assertTrue(EssaiVia.dans(LocalTime.NOON, LocalTime.MIDNIGHT, LocalTime.MIDNIGHT), "deux heures égales : toute la journée");
    }

    @Test
    void lesVersionsPerduesSontNommées() {
        assertEquals(Set.of(762, 763), EssaiVia.perdues(Set.of(762, 763, 778), Set.of(778, 779)));
        assertEquals(Set.of(), EssaiVia.perdues(Set.of(778), Set.of(762, 778)));
        assertEquals("1.19.4, 1.20.1", EssaiVia.noms(List.of(763, 762), p -> p == 762 ? "1.19.4" : "1.20.1"));
    }

    @Test
    void uneErreurDeDémarrageSeRésumeEnUnePhrase() {
        Essai.Resultat r = new Essai.Resultat(false, List.of("[12:00:00 INFO]: Starting", "[12:00:01 ERROR]: java.lang.NoSuchMethodError: 'void a.B.c()'",
            "\tat a.B.d(B.java:1)"), 1, 2.5);
        assertEquals("arrêté tout seul (code 1) : java.lang.NoSuchMethodError: 'void a.B.c()'", r.raison());
        assertEquals("pas prêt en 60 s : Loading", new Essai.Resultat(false, List.of("Loading"), null, 60.2).raison());
        assertEquals("arrêté tout seul (code 137)", new Essai.Resultat(false, List.of(), 137, 1).raison());
    }
}
