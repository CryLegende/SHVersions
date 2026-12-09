package org.Cry_Legende.sHVersions;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class SondeTest {

    @Test
    void laListeDeViaVersionDonneLesVersionsAcceptees() throws IOException {
        Sonde.Reponse r = Sonde.lire("""
            {"version":{"name":"DivineMC 26.3","protocol":777,"supportedVersions":[762,763,777]},
             "players":{"max":20,"online":0},"description":"x"}""");
        assertEquals(777, r.protocole());
        assertEquals(Set.of(762, 763, 777), r.acceptes());
    }

    @Test
    void unServeurBloquantLaVersionDeLaSondeDonneQuandMemeSaListe() throws IOException {
        Sonde.Reponse r = Sonde.lire("{\"version\":{\"name\":\"x\",\"protocol\":-1,\"supportedVersions\":[762]}}");
        assertEquals(Set.of(762), r.acceptes());
    }

    @Test
    void sansViaVersionLeServeurNAccepteQueSaVersion() throws IOException {
        assertEquals(Set.of(778), Sonde.lire("{\"version\":{\"name\":\"Paper 26.4\",\"protocol\":778}}").acceptes());
    }

    @Test
    void uneReponseSansVersionEstUneErreur() {
        assertThrows(IOException.class, () -> Sonde.lire("{\"description\":\"x\"}"));
        assertThrows(IOException.class, () -> Sonde.lire("pas du json {"));
    }
}
