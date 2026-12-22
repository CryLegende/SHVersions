package org.Cry_Legende.sHVersions;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChoixViaTest {

    private static List<Hangar.Sortie> sorties(String... versions) {
        return java.util.Arrays.stream(versions)
            .map(v -> new Hangar.Sortie(v, v.contains("SNAPSHOT") ? "Snapshot" : "Release", "Via-" + v + ".jar", "u", "s", 1))
            .toList();
    }

    private static List<ChoixVia.Choix> choisir(List<Hangar.Sortie> v, List<Hangar.Sortie> b, String enV, String enB) {
        return ChoixVia.candidats(v, b, enV, enB, Set.of());
    }

    @Test
    void lesDeuxPassentÀLaPlusRécente() {
        ChoixVia.Choix c = choisir(sorties("5.13.3", "5.13.2"), sorties("5.13.3", "5.13.2"), "5.13.2", "5.13.2").getFirst();
        assertEquals("5.13.3 + 5.13.3", c.paire());
        assertTrue(c.viaVersion() && c.viaBackwards());
    }

    @Test
    void leViaVersionDeDéveloppementPasseAvecLeDernierViaBackwards() {
        // Les vraies sorties du 19/12/2026 : ViaBackwards n'a pas de version de développement en 5.13
        List<ChoixVia.Choix> c = choisir(sorties("5.13.3-SNAPSHOT+1171", "5.13.3-SNAPSHOT+1170", "5.13.2"),
            sorties("5.13.2", "5.12.4-SNAPSHOT+683"), "5.13.2", "5.13.2");
        assertEquals("5.13.3-SNAPSHOT+1171 + 5.13.2", c.getFirst().paire());
        assertTrue(c.getFirst().viaVersion());
        assertEquals("5.13.3-SNAPSHOT+1170 + 5.13.2", c.get(1).paire());
        assertEquals(2, c.size());
    }

    @Test
    void jamaisUnViaBackwardsDUnNuméroPlusRécentQueLeViaVersion() {
        List<ChoixVia.Choix> c = choisir(sorties("5.13.2"), sorties("5.13.3", "5.13.2"), "5.13.1", "5.13.1");
        assertEquals(List.of("5.13.2 + 5.13.2", "5.13.2 + 5.13.1"), c.stream().limit(2).map(ChoixVia.Choix::paire).toList());
        assertTrue(c.stream().noneMatch(x -> x.cibleBackwards().equals("5.13.3")));
    }

    @Test
    void jamaisDeRetourEnArrièreEtRienQuandToutEstÀJour() {
        assertTrue(choisir(sorties("5.13.2"), sorties("5.13.2"), "5.13.2", "5.13.2").isEmpty());
        assertTrue(choisir(sorties("5.13.2"), sorties("5.13.2"), "5.13.3-SNAPSHOT+1171", "5.13.2").isEmpty());
        // La version publiée remplace la version de développement du même numéro
        assertEquals("5.13.3 + 5.13.3", choisir(sorties("5.13.3"), sorties("5.13.3"), "5.13.3-SNAPSHOT+1171", "5.13.2")
            .getFirst().paire());
    }

    @Test
    void unePaireRefuséeNEstPlusEssayée() {
        List<ChoixVia.Choix> c = ChoixVia.candidats(sorties("5.13.3", "5.13.2"), sorties("5.13.2"), "5.13.1", "5.13.1",
            Set.of("5.13.3 + 5.13.2", "5.13.3 + 5.13.1"));
        assertEquals("5.13.2 + 5.13.2", c.getFirst().paire());
    }

    @Test
    void sansViaBackwardsLeViaVersionSuitSaListe() {
        ChoixVia.Choix c = choisir(sorties("5.13.3", "5.13.2"), List.of(), "5.13.2", null).getFirst();
        assertEquals("5.13.3 + -", c.paire());
        assertTrue(c.viaVersion() && !c.viaBackwards());
    }

    @Test
    void leSecoursReprendLaDernièreVersionPubliéeCommuneMêmePlusAncienne() {
        ChoixVia.Choix c = ChoixVia.secours(sorties("5.13.3-SNAPSHOT+1171", "5.13.3", "5.13.2"), sorties("5.13.2", "5.13.1"),
            "5.13.3-SNAPSHOT+1171", "5.13.2", Set.of("5.13.3-SNAPSHOT+1171 + 5.13.2"));
        assertEquals("5.13.2 + 5.13.2", c.paire());
        assertTrue(c.viaVersion() && !c.viaBackwards());
        assertNull(ChoixVia.secours(sorties("5.13.2"), sorties("5.13.2"), "5.13.2", "5.13.2", Set.of("5.13.2 + 5.13.2")));
    }
}
