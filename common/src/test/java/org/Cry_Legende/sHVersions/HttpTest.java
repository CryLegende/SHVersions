package org.Cry_Legende.sHVersions;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Un site qui se tait, qui envoie trop, ou qui répond autre chose qu'un fichier. */
class HttpTest {

    @TempDir
    Path dossier;

    /** Le fil du plugin sert aussi à surveiller le proxy : il ne doit jamais rester sur une réponse à moitié envoyée. */
    @Test
    @Timeout(20)
    void uneReponseQuiSArreteAuMilieuEstAbandonnee() throws Exception {
        try (ServerSocket site = new ServerSocket(0, 5, InetAddress.getLoopbackAddress()); HttpClient client = HttpClient.newHttpClient()) {
            Thread fil = new Thread(() -> {
                try {
                    Socket s = site.accept();
                    s.getInputStream().read(new byte[4096]);
                    s.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 40000000\r\n\r\nPK".getBytes(StandardCharsets.UTF_8));
                    s.getOutputStream().flush();
                } catch (IOException e) {
                    // fin de l'essai
                }
            });
            fil.setDaemon(true);
            fil.start();
            HttpRequest requete = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + site.getLocalPort() + "/velocity.jar")).build();
            assertThrows(HttpTimeoutException.class, () -> Http.attendre(client, requete,
                HttpResponse.BodyHandlers.ofFile(dossier.resolve("moitie.jar")), Duration.ofSeconds(1)));
        }
    }

    @Test
    void unFichierTropGrosOuUnePageDErreurNeRestentPasPourUnJar() throws Exception {
        HttpServer site = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        site.createContext("/", echange -> {
            byte[] corps = echange.getRequestURI().getPath().equals("/gros") ? new byte[5000] : "un jar".getBytes(StandardCharsets.UTF_8);
            echange.sendResponseHeaders(echange.getRequestURI().getPath().equals("/panne") ? 503 : 200, corps.length);
            echange.getResponseBody().write(corps);
            echange.close();
        });
        site.start();
        try {
            String base = "http://127.0.0.1:" + site.getAddress().getPort();
            Http http = new Http(Set.of("127.0.0.1"), 1000);
            Path jar = dossier.resolve("a.jar");
            assertTrue(assertThrows(IOException.class, () -> http.telecharger(base + "/gros", jar, "SHA-256")).getMessage().contains("trop gros"));
            assertTrue(assertThrows(IOException.class, () -> http.telecharger(base + "/panne", jar, "SHA-256")).getMessage().contains("HTTP 503"));
            // Un reste plus long que le fichier suivant ne doit pas s'y coller
            Files.writeString(jar, "un reste beaucoup plus long que le vrai fichier");
            assertEquals(Jars.sha256(Files.writeString(dossier.resolve("b.jar"), "un jar")), http.telecharger(base + "/jar", jar, "SHA-256"));
            assertEquals("un jar", Files.readString(jar));
        } finally {
            site.stop(0);
        }
    }

    @Test
    void sansListeDHotesSeulesLesAdressesSuresPassent() throws Exception {
        Http http = new Http(null, 1000);
        http.verifier("https://piston-meta.mojang.com/mc/game/version_manifest_v2.json");
        assertThrows(IOException.class, () -> http.verifier("http://piston-meta.mojang.com/x"));
        assertThrows(IOException.class, () -> new Http(Set.of("hangar.papermc.io"), 1000).verifier("https://ailleurs.fr/x"));
    }
}
