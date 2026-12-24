package org.Cry_Legende.sHVersions;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Requêtes vers les sites officiels : https seulement (http vers cette machine, pour les tests), vers les hôtes de la
 * configuration seulement, sans aucune information sur le serveur (identifiant générique).
 * <p>
 * Chaque réponse a un délai pour arriver en entier. Celui d'une requête Java s'arrête aux en-têtes : un site qui se tait au milieu
 * bloquerait le seul fil du plugin, donc aussi la surveillance du proxy et le relevé des versions acceptées.
 */
public final class Http {

    private static final String AGENT = "version-check/1.0";
    private static final Duration DELAI_JSON = Duration.ofMinutes(1);
    private static final Duration DELAI_FICHIER = Duration.ofMinutes(10);
    private static final long JSON_MAX = 32L * 1024 * 1024;

    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15))
        .followRedirects(HttpClient.Redirect.NEVER).build();
    private final Set<String> hotes;
    private final long tailleMax;

    /**
     * @param hotes     hôtes autorisés (hangar.papermc.io...), en minuscules ; {@code null} : tous
     * @param tailleMax taille maximale d'un fichier téléchargé, en octets
     */
    public Http(Set<String> hotes, long tailleMax) {
        this.hotes = hotes == null ? null : Set.copyOf(hotes);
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
        if (!schemaPermis || (hotes != null && !hotes.contains(hote))) {
            throw new IOException("adresse refusée (https et hôtes autorisés seulement) : " + hote);
        }
    }

    /** Envoie la requête ; une redirection n'est suivie que vers un hôte autorisé, trois fois au plus. */
    private <T> HttpResponse<T> envoyer(String url, HttpResponse.BodyHandler<T> corps, Duration delai)
        throws IOException, InterruptedException {
        String courante = url;
        for (int i = 0; i <= 3; i++) {
            verifier(courante);
            HttpResponse<T> reponse = attendre(client, requete(courante), corps, delai);
            if (reponse.statusCode() / 100 != 3) {
                return reponse;
            }
            String suite = reponse.headers().firstValue("Location").orElse(null);
            if (suite == null) {
                return reponse;
            }
            courante = URI.create(courante).resolve(suite).toString();
        }
        throw new IOException("trop de redirections : " + url);
    }

    /** La réponse entière dans ce délai, connexion comprise, sinon {@link HttpTimeoutException}. */
    static <T> HttpResponse<T> attendre(HttpClient client, HttpRequest requete, HttpResponse.BodyHandler<T> corps, Duration delai)
        throws IOException, InterruptedException {
        CompletableFuture<HttpResponse<T>> appel = client.sendAsync(requete, corps);
        try {
            return appel.get(delai.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            throw new HttpTimeoutException(requete.uri().getHost() + " : pas de réponse complète en " + delai.toSeconds() + " s");
        } catch (ExecutionException e) {
            throw e.getCause() instanceof IOException cause ? cause : new IOException(e.getCause());
        } finally {
            appel.cancel(true);
        }
    }

    public JsonElement json(String url) throws IOException, InterruptedException {
        HttpResponse<String> reponse = envoyer(url,
            HttpResponse.BodyHandlers.limiting(HttpResponse.BodyHandlers.ofString(), JSON_MAX), DELAI_JSON);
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
     * Écrit le fichier, sans dépasser la taille maximale.
     *
     * @return son empreinte en hexadécimal minuscule
     */
    public String telecharger(String url, Path cible, String algorithme) throws IOException, InterruptedException {
        HttpResponse.BodyHandler<Path> fichier = HttpResponse.BodyHandlers.limiting(HttpResponse.BodyHandlers.ofFile(cible,
            StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING), tailleMax);
        HttpResponse<Path> reponse;
        try {
            reponse = envoyer(url, infos -> infos.statusCode() == 200 ? fichier.apply(infos) : HttpResponse.BodySubscribers.replacing(null),
                DELAI_FICHIER);
        } catch (IOException e) {
            // Texte de Java quand la limite est dépassée
            throw String.valueOf(e.getMessage()).contains("exceeds capacity")
                ? new IOException("fichier trop gros (plus de " + tailleMax + " octets) : " + url) : e;
        }
        if (reponse.statusCode() != 200) {
            throw new IOException(url + " : HTTP " + reponse.statusCode());
        }
        return Jars.empreinte(cible, algorithme);
    }

    private static HttpRequest requete(String url) {
        return HttpRequest.newBuilder(URI.create(url)).header("User-Agent", AGENT).GET().build();
    }
}
