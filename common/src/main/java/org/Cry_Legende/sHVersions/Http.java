package org.Cry_Legende.sHVersions;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Set;

/**
 * Requêtes vers les sites officiels : https seulement (http vers cette machine, pour les tests), vers les hôtes de la
 * configuration seulement, sans aucune information sur le serveur (identifiant générique).
 */
public final class Http {

    private static final String AGENT = "version-check/1.0";

    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15))
        .followRedirects(HttpClient.Redirect.NEVER).build();
    private final Set<String> hotes;
    private final long tailleMax;

    /**
     * @param hotes     hôtes autorisés (hangar.papermc.io...), en minuscules
     * @param tailleMax taille maximale d'un fichier téléchargé, en octets
     */
    public Http(Set<String> hotes, long tailleMax) {
        this.hotes = Set.copyOf(hotes);
        this.tailleMax = tailleMax;
    }

    /** Refuse tout ce qui n'est pas une adresse https d'un hôte autorisé. */
    public void verifier(String url) throws IOException {
        URI uri;
        try {
            uri = URI.create(url);
        } catch (IllegalArgumentException e) {
            throw new IOException("adresse invalide : " + url);
        }
        String hote = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        boolean local = "127.0.0.1".equals(hote) || "localhost".equals(hote);
        boolean schemaPermis = "https".equalsIgnoreCase(uri.getScheme())
            || (local && "http".equalsIgnoreCase(uri.getScheme()));
        if (!schemaPermis || !hotes.contains(hote)) {
            throw new IOException("adresse refusée (https et hôtes autorisés seulement) : " + hote);
        }
    }

    /** Envoie la requête ; une redirection n'est suivie que vers un hôte autorisé, trois fois au plus. */
    private <T> HttpResponse<T> envoyer(String url, HttpResponse.BodyHandler<T> corps)
        throws IOException, InterruptedException {
        String courante = url;
        for (int i = 0; i <= 3; i++) {
            verifier(courante);
            HttpResponse<T> reponse = client.send(requete(courante), corps);
            if (reponse.statusCode() / 100 != 3) {
                return reponse;
            }
            String suite = reponse.headers().firstValue("Location").orElse(null);
            if (suite == null) {
                return reponse;
            }
            if (reponse.body() instanceof InputStream flux) {
                flux.close();
            }
            courante = URI.create(courante).resolve(suite).toString();
        }
        throw new IOException("trop de redirections : " + url);
    }

    public JsonElement json(String url) throws IOException, InterruptedException {
        HttpResponse<String> reponse = envoyer(url, HttpResponse.BodyHandlers.ofString());
        if (reponse.statusCode() != 200) {
            throw new IOException(url + " : HTTP " + reponse.statusCode());
        }
        try {
            return JsonParser.parseString(reponse.body());
        } catch (RuntimeException e) {
            throw new IOException(url + " : réponse illisible");
        }
    }

    /**
     * Écrit le fichier en calculant son empreinte au passage.
     *
     * @return l'empreinte en hexadécimal minuscule
     */
    public String telecharger(String url, Path cible, String algorithme) throws IOException, InterruptedException {
        HttpResponse<InputStream> reponse = envoyer(url, HttpResponse.BodyHandlers.ofInputStream());
        try (InputStream in = reponse.body()) {
            if (reponse.statusCode() != 200) {
                throw new IOException(url + " : HTTP " + reponse.statusCode());
            }
            MessageDigest md = MessageDigest.getInstance(algorithme);
            long total = 0;
            try (OutputStream out = Files.newOutputStream(cible)) {
                byte[] tampon = new byte[1 << 16];
                int lus;
                while ((lus = in.read(tampon)) > 0) {
                    total += lus;
                    if (total > tailleMax) {
                        throw new IOException("fichier trop gros (plus de " + tailleMax + " octets) : " + url);
                    }
                    md.update(tampon, 0, lus);
                    out.write(tampon, 0, lus);
                }
            }
            return HexFormat.of().formatHex(md.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
    }

    private static HttpRequest requete(String url) {
        return HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofMinutes(3)).header("User-Agent", AGENT)
            .GET().build();
    }
}
