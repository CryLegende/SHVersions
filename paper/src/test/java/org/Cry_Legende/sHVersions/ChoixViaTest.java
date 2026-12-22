package org.Cry_Legende.sHVersions;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChoixViaTest {

    private static List<Hangar.Sortie> sorties(String... versions) {
        return java.util.Arrays.stream(versions)
            .map(v -> new Hangar.Sortie(v, v.contains("SNAPSHOT") ? "Snapshot" : "Release", "Via-" + v + ".jar", "u", "s", 1))
            .toList();
    }

    @Test
    void lesDeuxPassentÀLaPlusRécenteSortieQueLesDeuxOnt() {
        ChoixVia.Choix c = ChoixVia.choisir(sorties("5.13.3", "5.13.2", "5.13.0"), sorties("5.13.3", "5.13.2", "5.13.0"),
            "5.13.2", "5.13.2");
        assertEquals("5.13.3", c.cible());
        assertTrue(c.viaVersion());
        assertTrue(c.viaBackwards());
    }

    @Test
    void unViaVersionPlusRécentQueLaDernièreSortieDeViaBackwardsEstLaisséDeCôté() {
        ChoixVia.Choix c = ChoixVia.choisir(sorties("5.13.3", "5.13.2"), sorties("5.13.2", "5.13.1"), "5.13.1", "5.13.1");
        assertEquals("5.13.2", c.cible());
        assertTrue(c.viaVersion() && c.viaBackwards());
    }

    @Test
    void ceQuiEstDéjàÀJourNeBougePas() {
        ChoixVia.Choix c = ChoixVia.choisir(sorties("5.13.3", "5.13.2"), sorties("5.13.2"), "5.13.2", "5.13.2");
        assertFalse(c.aPoser());
        assertNull(c.cible());
        assertTrue(c.raison().contains("5.13.2"));
    }

    @Test
    void jamaisDeRetourEnArrière() {
        // Le jar en place est une version de développement plus récente que la dernière version publiée
        ChoixVia.Choix c = ChoixVia.choisir(sorties("5.13.2"), sorties("5.13.2"), "5.13.3-SNAPSHOT", "5.13.3-SNAPSHOT");
        assertFalse(c.aPoser());
        // Un seul des deux est plus ancien : seul celui-là change
        ChoixVia.Choix un = ChoixVia.choisir(sorties("5.13.2"), sorties("5.13.2"), "5.13.2", "5.13.1");
        assertFalse(un.viaVersion());
        assertTrue(un.viaBackwards());
    }

    @Test
    void jamaisUnViaBackwardsPlusRécentQueLeViaVersion() {
        // ViaBackwards déjà plus récent que toute sortie commune : poser ViaVersion ne le rattrape pas, rien n'est posé
        ChoixVia.Choix c = ChoixVia.choisir(sorties("5.13.2"), sorties("5.13.9", "5.13.2"), "5.13.1", "5.13.9");
        assertFalse(c.aPoser());
        assertTrue(c.raison().contains("plus récent"));
    }

    @Test
    void uneVersionDeDéveloppementDeLaListeNEstJamaisChoisie() {
        ChoixVia.Choix c = ChoixVia.choisir(sorties("5.13.4-SNAPSHOT", "5.13.2"), sorties("5.13.4-SNAPSHOT", "5.13.2"),
            "5.13.0", "5.13.0");
        assertEquals("5.13.2", c.cible());
    }

    @Test
    void sansViaBackwardsInstalléLeViaVersionSuitSaPropreListe() {
        ChoixVia.Choix c = ChoixVia.choisir(sorties("5.13.3", "5.13.2"), List.of(), "5.13.2", null);
        assertEquals("5.13.3", c.cible());
        assertTrue(c.viaVersion());
        assertFalse(c.viaBackwards());
    }

    @Test
    void sansViaVersionOuSansSortieCommuneRienNEstPosé() {
        assertFalse(ChoixVia.choisir(sorties("5.13.2"), sorties("5.13.2"), null, "5.13.2").aPoser());
        ChoixVia.Choix aucune = ChoixVia.choisir(sorties("5.13.3"), sorties("5.13.2"), "5.13.1", "5.13.1");
        assertFalse(aucune.aPoser());
        assertTrue(aucune.raison().contains("commune"));
        assertFalse(ChoixVia.choisir(List.of(), List.of(), "5.13.1", null).aPoser());
    }
}
