package org.Cry_Legende.sHVersions;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SondeTest {

    @Test
    void laListeDeViaVersionDonneLesVersionsAcceptees() throws IOException {
        Sonde.Reponse r = Sonde.lire("""
            {"version":{"name":"DivineMC 26.3","protocol":777,"supportedVersions":[762,763,777]},
             "players":{"max":20,"online":0},"description":"x"}""");
        assertEquals(777, r.protocole());
        assertEquals(Set.of(762, 763, 777), r.acceptes());
        assertTrue(r.liste());
    }

    @Test
    void unServeurBloquantLaVersionDeLaSondeDonneQuandMemeSaListe() throws IOException {
        Sonde.Reponse r = Sonde.lire("{\"version\":{\"name\":\"x\",\"protocol\":-1,\"supportedVersions\":[762]}}");
        assertEquals(Set.of(762), r.acceptes());
    }

    @Test
    void sansListeLeServeurNAccepteQueSaVersion() throws IOException {
        // Serveur sans ViaVersion, ou ViaVersion en send-supported-versions: false
        Sonde.Reponse r = Sonde.lire("{\"version\":{\"name\":\"Paper 26.4\",\"protocol\":778}}");
        assertEquals(Set.of(778), r.acceptes());
        assertFalse(r.liste());
        assertFalse(Sonde.lire("{\"version\":{\"name\":\"x\",\"protocol\":777,\"supportedVersions\":[]}}").liste());
    }

    @Test
    void uneReponseSansVersionEstUneErreur() {
        assertThrows(IOException.class, () -> Sonde.lire("{\"description\":\"x\"}"));
        assertThrows(IOException.class, () -> Sonde.lire("pas du json {"));
    }
}
