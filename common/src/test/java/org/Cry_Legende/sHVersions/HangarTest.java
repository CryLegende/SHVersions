package org.Cry_Legende.sHVersions;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HangarTest {

    private static String version(String nom, String canal, String sha) {
        return "{\"name\":\"" + nom + "\",\"channel\":{\"name\":\"" + canal + "\"},\"downloads\":{\"PAPER\":{"
            + "\"fileInfo\":{\"name\":\"Via-" + nom + ".jar\",\"sizeBytes\":42,\"sha256Hash\":\"" + sha + "\"},"
            + "\"downloadUrl\":\"https://hangarcdn.papermc.io/x/" + nom + ".jar\"}}}";
    }

    @Test
    void lesVersionsDuCanalDemandéSontLuesAvecLeurEmpreinte() {
        String json = "{\"pagination\":{},\"result\":[" + version("5.13.3-SNAPSHOT+1171", "Snapshot", "AA") + ","
            + version("5.13.2", "Release", "BB") + "," + version("5.13.1", "Release", "CC") + "]}";
        List<Hangar.Sortie> sorties = Hangar.lire(JsonParser.parseString(json), "PAPER", Set.of("release"));
        assertEquals(2, sorties.size());
        assertEquals("5.13.2", sorties.get(0).version());
        assertEquals("bb", sorties.get(0).sha256());
        assertEquals("https://hangarcdn.papermc.io/x/5.13.2.jar", sorties.get(0).url());
        assertEquals(42, sorties.get(0).taille());
    }

    @Test
    void uneVersionSansTéléchargementPourLaPlateformeEstIgnorée() {
        String sansPaper = "{\"name\":\"5.13.4\",\"channel\":{\"name\":\"Release\"},\"downloads\":{\"VELOCITY\":{}}}";
        String sansUrl = "{\"name\":\"5.13.5\",\"channel\":{\"name\":\"Release\"},\"downloads\":{\"PAPER\":{"
            + "\"fileInfo\":{\"name\":\"a.jar\",\"sha256Hash\":\"aa\"},\"externalUrl\":\"https://x\"}}}";
        String json = "{\"result\":[" + sansPaper + "," + sansUrl + "," + version("5.13.2", "Release", "BB") + "]}";
        assertEquals(1, Hangar.lire(JsonParser.parseString(json), "PAPER", Set.of("release")).size());
    }

    @Test
    void seulesLesVersionsPubliéesRestentEtLesNumérosSontTriés() {
        List<Hangar.Sortie> sorties = List.of(new Hangar.Sortie("5.13.2", "Release", "n", "u", "s", 1),
            new Hangar.Sortie("5.13.3-SNAPSHOT", "Release", "n", "u", "s", 1),
            new Hangar.Sortie("5.13.10", "Release", "n", "u", "s", 1));
        assertEquals(2, Hangar.publiees(sorties).size());
        assertEquals(List.of("5.13.10", "5.13.3-SNAPSHOT", "5.13.2"), List.copyOf(Hangar.numeros(sorties)));
        assertTrue(Hangar.publiees(sorties).stream().noneMatch(s -> s.version().contains("SNAPSHOT")));
    }
}
