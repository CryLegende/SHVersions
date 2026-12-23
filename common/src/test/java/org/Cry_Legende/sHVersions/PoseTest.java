package org.Cry_Legende.sHVersions;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PoseTest {

    @TempDir
    Path dossier;

    @Test
    void laPoseRemplaceLeFichierSansRienLaisserÀCôté() throws IOException {
        Path ancien = Files.writeString(dossier.resolve("ViaVersion.jar"), "ancien");
        Path nouveau = Files.writeString(dossier.resolve("nouveau.bin"), "nouveau");
        Pose.poser(nouveau, ancien, ancien);
        assertEquals("nouveau", Files.readString(ancien));
        try (var liste = Files.list(dossier)) {
            assertEquals(Set.of("ViaVersion.jar", "nouveau.bin"),
                liste.map(p -> p.getFileName().toString()).collect(java.util.stream.Collectors.toSet()));
        }
    }

    @Test
    void laPoseCréeLeDossierUpdateEtGardeLeNomDuJar() throws IOException {
        Path ancien = Files.writeString(dossier.resolve("ViaVersion.jar"), "ancien");
        Path nouveau = Files.writeString(dossier.resolve("nouveau.bin"), "nouveau");
        Path cible = dossier.resolve("update").resolve("ViaVersion.jar");
        Pose.poser(nouveau, cible, ancien);
        assertEquals("nouveau", Files.readString(cible));
        assertEquals("ancien", Files.readString(ancien));
    }

    @Test
    void lAdresseDoitÊtreEnHttpsSurUnHôteAutorisé() {
        Http http = new Http(Set.of("hangar.papermc.io"), 1000);
        assertThrows(IOException.class, () -> http.verifier("http://hangar.papermc.io/x"));
        assertThrows(IOException.class, () -> http.verifier("https://autre.example/x"));
        assertThrows(IOException.class, () -> http.verifier("https://hangar.papermc.io.autre.example/x"));
        assertThrows(IOException.class, () -> http.verifier("pas une adresse"));
        assertNull(assertDoesNotThrow(() -> {
            http.verifier("https://hangar.papermc.io/api/v1/projects");
            return null;
        }));
    }

    private static <T> T assertDoesNotThrow(java.util.concurrent.Callable<T> c) {
        try {
            return c.call();
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    @Test
    void leTéléchargementCalculeL_empreinteEtRefuseLesFichiersTropGros() throws Exception {
        HttpServer serveur = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        byte[] contenu = "contenu du jar".getBytes(StandardCharsets.UTF_8);
        serveur.createContext("/jar", ex -> {
            ex.sendResponseHeaders(200, contenu.length);
            ex.getResponseBody().write(contenu);
            ex.close();
        });
        serveur.start();
        try {
            String base = "http://127.0.0.1:" + serveur.getAddress().getPort();
            Http http = new Http(Set.of("127.0.0.1"), 1000);
            Path cible = dossier.resolve("t.jar");
            String sha = http.telecharger(base + "/jar", cible, "SHA-256");
            assertEquals(Jars.sha256(cible), sha);
            Http petit = new Http(Set.of("127.0.0.1"), 5);
            assertThrows(IOException.class, () -> petit.telecharger(base + "/jar", dossier.resolve("p.jar"), "SHA-256"));
        } finally {
            serveur.stop(0);
        }
    }

    @Test
    void leWebhookPostLeMessageEnJsonEtNeFaitRienSansAdresse() throws Exception {
        AtomicReference<String> recu = new AtomicReference<>();
        HttpServer serveur = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        serveur.createContext("/hook", ex -> {
            recu.set(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            ex.sendResponseHeaders(204, -1);
            ex.close();
        });
        serveur.start();
        try {
            assertNull(Webhook.envoyer("", "SkyHand", "x"));
            assertNull(Webhook.envoyer("CHANGE_ME", "SkyHand", "x"));
            assertNull(recu.get());
            String url = "http://127.0.0.1:" + serveur.getAddress().getPort() + "/hook";
            assertNull(Webhook.envoyer(url, "SkyHand", "**opale** · ViaVersion 5.13.3 \"posé\"\nligne 2"));
            assertEquals("{\"username\":\"SkyHand\",\"content\":\"**opale** · ViaVersion 5.13.3 \\\"posé\\\"\\nligne 2\","
                + "\"allowed_mentions\":{\"parse\":[]}}", recu.get());
            assertTrue(Webhook.envoyer("http://exemple.invalid/x", "SkyHand", "x").contains("https"));
        } finally {
            serveur.stop(0);
        }
        assertFalse(Webhook.configure(" "));
    }

    @Test
    void laDateDUnePoseSeRelitAprèsUnRedémarrage() throws IOException {
        Path jar = Files.writeString(dossier.resolve("Velocity.jar"), "ancien");
        Path nouveau = Files.writeString(dossier.resolve("nouveau.bin"), "nouveau");
        Path etat = dossier.resolve("etat.yml");
        Precedents p = new Precedents(dossier, new Memoire(etat));
        Instant avant = Instant.now();
        p.garder("Velocity", jar);
        p.attendre("Velocity", jar, "4.5.0 b60", nouveau, "4.4.1 b57");
        Instant pose = new Precedents(dossier, new Memoire(etat)).attente("Velocity").pose();
        assertFalse(pose.isBefore(avant) || pose.isAfter(Instant.now()), String.valueOf(pose));
        // Illisible : plus tard que tout, ce qui tourne passe pour plus ancien
        new Memoire(etat).retenir("attente.Velocity.pose", "hier");
        assertEquals(Instant.MAX, new Precedents(dossier, new Memoire(etat)).attente("Velocity").pose());
        new Precedents(dossier, new Memoire(etat)).oublier("Velocity");
        assertFalse(Files.readString(etat).contains("attente"));
    }

    @Test
    void laMémoireNeRéannoncePasCeQuiEstDéjàDit() {
        Path fichier = dossier.resolve("etat.yml");
        Memoire m = new Memoire(fichier);
        assertFalse(m.dejaAnnonce("via.ViaVersion.non-officiel", "abc"));
        m.retenir("via.ViaVersion.non-officiel", "abc");
        assertTrue(m.dejaAnnonce("via.ViaVersion.non-officiel", "abc"));
        assertFalse(m.dejaAnnonce("via.ViaVersion.non-officiel", "def"));
        // Après un redémarrage
        Memoire apres = new Memoire(fichier);
        assertTrue(apres.dejaAnnonce("via.ViaVersion.non-officiel", "abc"));
        apres.oublier("via.ViaVersion.non-officiel");
        assertFalse(new Memoire(fichier).dejaAnnonce("via.ViaVersion.non-officiel", "abc"));
    }
}
