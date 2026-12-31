package org.Cry_Legende.sHVersions;

import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SettingsTest {

    private static Map<String, Object> yaml(String ressource) throws IOException {
        try (InputStream in = SettingsTest.class.getResourceAsStream("/" + ressource)) {
            return new Yaml().load(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    private static Map<String, String> messages() throws IOException {
        Map<String, String> m = new HashMap<>();
        yaml("messages.yml").forEach((k, v) -> m.put(k, String.valueOf(v)));
        return m;
    }

    @Test
    void laConfigDuJarSeLit() throws Exception {
        SHVersions.Settings s = SHVersions.parse(yaml("config.yml"), messages());
        assertEquals(Set.of("test"), s.serveursIgnores());
        assertEquals(Set.of("STABLE", "BETA"), s.sources().canaux());
        assertEquals("https://fill.papermc.io/v3/projects/velocity", s.sources().projet());
        assertTrue(s.sources().manifeste().startsWith("https://piston-meta.mojang.com/"));
        assertEquals(5, s.validation());
        assertEquals(LocalTime.of(3, 0), s.heureRedemarrage());
        assertEquals(List.of(5, 1), s.annonces());
        assertTrue(s.listeServeurs() && s.refuser() && s.majActive() && s.testDemarrage());
        SHVersions.ReglagesFloodgate f = s.floodgate();
        assertTrue(f.actif() && f.verifierEnPlace() && f.testDemarrage());
        assertEquals(360, f.intervalle());
        assertEquals(10, f.delaiDemarrage());
        assertEquals("https://download.geysermc.org/v2/projects/floodgate", f.source());
        assertEquals(Set.of("download.geysermc.org"), f.hotes());
        assertEquals("", s.webhook());
        assertNull(s.minimum());
    }

    @Test
    void laSectionFloodgateEstVérifiée() throws Exception {
        Map<String, Object> config = yaml("config.yml");
        @SuppressWarnings("unchecked") Map<String, Object> f = (Map<String, Object>) config.get("floodgate");
        f.put("intervalle-minutes", 2);
        assertThrows(SHVersions.ConfigException.class, () -> SHVersions.parse(config, messages()));
        f.put("intervalle-minutes", 60);
        f.put("source", "https://download.geysermc.org/v2/projects/floodgate/");
        assertThrows(SHVersions.ConfigException.class, () -> SHVersions.parse(config, messages()));
        f.put("source", "https://download.geysermc.org/v2/projects/floodgate");
        f.put("actif", false);
        assertEquals(false, SHVersions.parse(config, messages()).floodgate().actif());
    }

    @Test
    void uneHeureSansGuillemetsEstLueEnMinutes() throws Exception {
        Map<String, Object> config = yaml("config.yml");
        @SuppressWarnings("unchecked") Map<String, Object> maj = (Map<String, Object>) config.get("mise-a-jour");
        maj.put("heure-redemarrage", 180);
        assertEquals(LocalTime.of(3, 0), SHVersions.parse(config, messages()).heureRedemarrage());
        maj.put("heure-redemarrage", "");
        assertNull(SHVersions.parse(config, messages()).heureRedemarrage());
    }

    @Test
    void lesValeursInvalidesSontRefusees() throws Exception {
        Map<String, Object> config = yaml("config.yml");
        @SuppressWarnings("unchecked") Map<String, Object> maj = (Map<String, Object>) config.get("mise-a-jour");
        maj.put("canaux", List.of());
        assertThrows(SHVersions.ConfigException.class, () -> SHVersions.parse(config, messages()));
        maj.put("canaux", List.of("BETA"));
        maj.put("source", "http://exemple.fr/velocity");
        assertThrows(SHVersions.ConfigException.class, () -> SHVersions.parse(config, messages()));
        maj.put("source", "https://fill.papermc.io/v3/projects/velocity");
        maj.put("validation-minutes", 0);
        assertThrows(SHVersions.ConfigException.class, () -> SHVersions.parse(config, messages()));
        maj.put("validation-minutes", 5);
        maj.put("heure-redemarrage", "trois heures");
        assertThrows(SHVersions.ConfigException.class, () -> SHVersions.parse(config, messages()));
        maj.put("heure-redemarrage", "03:00");
        maj.put("fuseau", "Lune/Base");
        assertThrows(SHVersions.ConfigException.class, () -> SHVersions.parse(config, messages()));
    }

    /** Le numéro affiché par le proxy vient de l'annotation : il doit suivre celui du pom. */
    @Test
    void laVersionAfficheeEstCelleDuPom() throws Exception {
        String pom = java.nio.file.Files.readString(java.nio.file.Path.of("pom.xml"));
        String version = pom.replaceAll("(?s).*?<parent>.*?<version>([^<]+)</version>.*", "$1");
        assertEquals(version, SHVersions.class.getAnnotation(com.velocitypowered.api.plugin.Plugin.class).version());
    }

    @Test
    void lesTextesDuRetourSontLa() throws Exception {
        Map<String, String> m = messages();
        for (String cle : List.of("version-minimum-rappel", "version-minimum-refus", "status-minimum-prevu", "status-minimum-en-vigueur",
            "essai-rate-velocity", "essai-impossible", "echec-velocity", "echec-floodgate", "echec-boucle", "suite-date", "suite-prochain",
            "status-validation", "maj-essai-rate", "redemarrage-retour-annonce", "redemarrage-retour-deconnexion")) {
            assertTrue(m.containsKey(cle), cle);
        }
        for (String cle : List.of("echec-velocity", "echec-floodgate", "echec-boucle")) {
            assertTrue(m.get(cle).contains("{build}") && m.get(cle).contains("{avant}") && m.get(cle).contains("{suite}"), cle);
        }
    }
}
