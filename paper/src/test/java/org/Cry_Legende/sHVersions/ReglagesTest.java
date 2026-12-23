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

    @Test
    void lesNouveautésSontEssayéesLaNuitEtLeServeurNeRedémarrePasSeulParDéfaut() throws Exception {
        Reglages r = Reglages.lire(yaml("config.yml"), messages());
        assertEquals(new Reglages.Essai(java.time.LocalTime.of(3, 30), java.time.LocalTime.of(5, 15), 60, 1024, "", 0), r.essai());
        assertEquals(5, r.validation());
        assertFalse(r.redemarrer());
        assertEquals("", r.proxy());
        assertEquals(3, r.proxyDelai());

        Map<String, Object> config = yaml("config.yml");
        // Sans guillemets, 3:45 arrive comme un nombre de minutes
        config.put("essai", new HashMap<>(Map.of("debut", 225, "coeurs", "8-15,24-31")));
        config.put("proxy", new HashMap<>(Map.of("dossier", "../bungee")));
        via(config).put("redemarrer-apres-echec", true);
        r = Reglages.lire(config, messages());
        assertEquals(java.time.LocalTime.of(3, 45), r.essai().debut());
        assertEquals("8-15,24-31", r.essai().coeurs());
        assertTrue(r.redemarrer());
        assertEquals("../bungee", r.proxy());

        config.put("essai", new HashMap<>(Map.of("actif", false)));
        assertEquals(null, Reglages.lire(config, messages()).essai());
        config.put("essai", new HashMap<>(Map.of("coeurs", "8; rm -rf /")));
        assertThrows(Reglages.ConfigException.class, () -> Reglages.lire(config, messages()));
        config.put("essai", new HashMap<>(Map.of("fin", "tard")));
        assertThrows(Reglages.ConfigException.class, () -> Reglages.lire(config, messages()));
    }

    /** Chaque texte demandé par le code est dans messages.yml, avec les valeurs que le code remplit. */
    @Test
    void lesTextesDuRetourSontLà() throws Exception {
        Map<String, String> m = messages();
        for (String cle : java.util.List.of("essai-rate", "essai-impossible", "validee-via", "echec-via", "echec-via-erreur", "raison-via",
            "raison-backwards", "raison-versions", "raison-boucle", "suite-demarrage", "suite-redemarrage", "perte-via", "perte-backwards",
            "perte-versions", "proxy-remis", "proxy-muet", "maj-trouve", "maj-essai-rate", "maj-a-valider", "retour-via")) {
            assertTrue(m.containsKey(cle), cle);
        }
        for (String valeur : java.util.List.of("{plugins}", "{raison}", "{avant}", "{suite}", "{perte}")) {
            assertTrue(m.get("echec-via").contains(valeur), valeur);
        }
    }
}
