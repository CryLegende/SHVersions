package org.Cry_Legende.sHVersions;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/** Message sur le webhook Discord du staff. Une adresse vide ou « CHANGE_ME » : rien n'est envoyé. */
public final class Webhook {

    private static final int LIMITE = 1900;
    private static final HttpClient CLIENT = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    private Webhook() {
    }

    public static boolean configure(String url) {
        return url != null && !url.isBlank() && !url.contains("CHANGE_ME");
    }

    /**
     * Envoie le message et attend la réponse de Discord : à appeler depuis un fil de fond.
     *
     * @return {@code null} si le message est parti (ou si aucun webhook n'est configuré), sinon la raison de l'échec
     */
    public static String envoyer(String url, String nom, String contenu) {
        if (!configure(url)) {
            return null;
        }
        String texte = contenu.length() > LIMITE ? contenu.substring(0, LIMITE) + " …" : contenu;
        String charge = "{\"username\":" + json(nom) + ",\"content\":" + json(texte)
            + ",\"allowed_mentions\":{\"parse\":[]}}";
        try {
            URI uri = URI.create(url.trim());
            if (!"https".equalsIgnoreCase(uri.getScheme()) && !estLocal(uri)) {
                return "l'adresse du webhook doit commencer par https://";
            }
            HttpResponse<Void> reponse = CLIENT.send(HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(charge)).build(),
                HttpResponse.BodyHandlers.discarding());
            return reponse.statusCode() < 300 ? null : "réponse " + reponse.statusCode();
        } catch (IllegalArgumentException e) {
            return "adresse du webhook invalide";
        } catch (IOException e) {
            return "injoignable : " + e.getMessage();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return "interrompu";
        }
    }

    /** http est accepté vers cette machine seulement : les tests envoient à un serveur local. */
    private static boolean estLocal(URI uri) {
        return "http".equalsIgnoreCase(uri.getScheme()) && ("127.0.0.1".equals(uri.getHost())
            || "localhost".equalsIgnoreCase(uri.getHost()));
    }

    static String json(String texte) {
        String valeur = texte == null ? "" : texte;
        StringBuilder sortie = new StringBuilder("\"");
        for (char c : valeur.toCharArray()) {
            switch (c) {
                case '"' -> sortie.append("\\\"");
                case '\\' -> sortie.append("\\\\");
                case '\n' -> sortie.append("\\n");
                case '\r' -> {
                }
                default -> {
                    if (c < 0x20) {
                        sortie.append(String.format("\\u%04x", (int) c));
                    } else {
                        sortie.append(c);
                    }
                }
            }
        }
        return sortie.append('"').toString();
    }
}
