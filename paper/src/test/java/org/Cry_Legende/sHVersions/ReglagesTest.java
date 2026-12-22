package org.Cry_Legende.sHVersions;

import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReglagesTest {

    @SuppressWarnings("unchecked")
    private static Map<String, Object> yaml(String nom) throws IOException {
        try (InputStream in = ReglagesTest.class.getResourceAsStream("/" + nom)) {
            return (Map<String, Object>) new Yaml().load(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    private static Map<String, String> messages() throws IOException {
        Map<String, String> m = new HashMap<>();
        yaml("messages.yml").forEach((k, v) -> m.put(k, String.valueOf(v)));
        return m;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> via(Map<String, Object> config) {
        return (Map<String, Object>) config.get("via");
    }

    @Test
    void laConfigurationDuJarEstValide() throws Exception {
        Reglages r = Reglages.lire(yaml("config.yml"), messages());
        assertTrue(r.actif());
        assertEquals(10, r.delaiDemarrage());
        assertEquals(60, r.intervalle());
        assertEquals(java.util.List.of("Release", "Snapshot"), r.canaux());
        assertTrue(r.verifierEnPlace());
        assertEquals("https://hangar.papermc.io/api/v1", r.hangar());
        assertTrue(r.hotes().contains("hangarcdn.papermc.io"));
        assertEquals(64L * 1024 * 1024, r.tailleMax());
        assertEquals("", r.webhook());
        assertEquals("Europe/Paris", r.fuseau().getId());
    }

    @Test
    void uneValeurIncohérenteEstRefuséeEtNomméeSansRienCasser() throws Exception {
        Map<String, Object> config = yaml("config.yml");
        via(config).put("intervalle-minutes", 1);
        assertTrue(assertThrows(Reglages.ConfigException.class, () -> Reglages.lire(config, messages()))
            .getMessage().contains("via.intervalle-minutes"));
        Map<String, Object> sansCanal = yaml("config.yml");
        via(sansCanal).put("canaux", java.util.List.of());
        assertThrows(Reglages.ConfigException.class, () -> Reglages.lire(sansCanal, messages()));
        Map<String, Object> mauvaisFuseau = yaml("config.yml");
        @SuppressWarnings("unchecked") Map<String, Object> serveur = (Map<String, Object>) mauvaisFuseau.get("serveur");
        serveur.put("fuseau", "Nulle/Part");
        assertThrows(Reglages.ConfigException.class, () -> Reglages.lire(mauvaisFuseau, messages()));
        Map<String, String> sansMessage = messages();
        sansMessage.remove("pose-via");
        assertEquals("messages.yml", assertThrows(Reglages.ConfigException.class,
            () -> Reglages.lire(yaml("config.yml"), sansMessage)).fichier);
    }

    @Test
    void leSuiviSeCoupeAvecActifFalse() throws Exception {
        Map<String, Object> config = yaml("config.yml");
        via(config).put("actif", false);
        assertFalse(Reglages.lire(config, messages()).actif());
    }
}
