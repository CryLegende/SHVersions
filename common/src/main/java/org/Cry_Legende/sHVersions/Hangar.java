package org.Cry_Legende.sHVersions;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;

/** Versions publiées d'un plugin sur Hangar (hangar.papermc.io), avec l'empreinte SHA-256 donnée par le site. */
public final class Hangar {

    /** Nombre de versions demandées par recherche : les plus récentes. */
    private static final int LIMITE = 40;

    private Hangar() {
    }

    /**
     * Une version publiée.
     *
     * @param version numéro (5.13.2)
     * @param canal   canal de Hangar (Release, Snapshot)
     * @param nom     nom du fichier
     * @param url     adresse du téléchargement
     * @param sha256  empreinte donnée par Hangar, en minuscules
     * @param taille  taille du fichier en octets
     */
    public record Sortie(String version, String canal, String nom, String url, String sha256, long taille) {
    }

    /** Les dernières versions de ces canaux, de la plus récente à la plus ancienne (ordre des numéros). */
    public static List<Sortie> sorties(Http http, String base, String projet, Collection<String> canaux,
                                       String plateforme) throws IOException, InterruptedException {
        List<Sortie> toutes = new ArrayList<>();
        for (String canal : canaux) {
            String url = base + "/projects/" + projet + "/versions?limit=" + LIMITE + "&offset=0&platform="
                + plateforme + "&channel=" + canal;
            toutes.addAll(lire(http.json(url), plateforme, Set.of(canal.toLowerCase(Locale.ROOT))));
        }
        toutes.sort((a, b) -> Versions.ORDRE.compare(b.version(), a.version()));
        return toutes;
    }

    /** Une version précise (celle d'un jar en place), {@code null} si Hangar ne la connaît pas. */
    public static Sortie sortie(Http http, String base, String projet, String version, String plateforme)
        throws IOException, InterruptedException {
        String url = base + "/projects/" + projet + "/versions/" + version.replace("+", "%2B");
        JsonElement racine;
        try {
            racine = http.json(url);
        } catch (IOException e) {
            if (String.valueOf(e.getMessage()).contains("HTTP 404")) {
                return null;
            }
            throw e;
        }
        return lireUne(racine.getAsJsonObject(), plateforme);
    }

    /**
     * Versions d'une réponse de Hangar.
     *
     * @param canaux canaux gardés, en minuscules (la réponse peut en mêler d'autres)
     */
    static List<Sortie> lire(JsonElement racine, String plateforme, Set<String> canaux) {
        List<Sortie> sorties = new ArrayList<>();
        JsonArray resultat = racine.getAsJsonObject().getAsJsonArray("result");
        if (resultat == null) {
            return sorties;
        }
        for (JsonElement e : resultat) {
            Sortie s = lireUne(e.getAsJsonObject(), plateforme);
            if (s != null && canaux.contains(s.canal().toLowerCase(Locale.ROOT))) {
                sorties.add(s);
            }
        }
        return sorties;
    }

    private static Sortie lireUne(JsonObject v, String plateforme) {
        if (!v.has("name") || !v.has("downloads") || !v.getAsJsonObject("downloads").has(plateforme)) {
            return null;
        }
        JsonObject telechargement = v.getAsJsonObject("downloads").getAsJsonObject(plateforme);
        JsonObject fichier = telechargement.has("fileInfo") && !telechargement.get("fileInfo").isJsonNull()
            ? telechargement.getAsJsonObject("fileInfo") : null;
        if (fichier == null || !telechargement.has("downloadUrl") || telechargement.get("downloadUrl").isJsonNull()
            || !fichier.has("sha256Hash")) {
            return null;
        }
        String canal = v.has("channel") && v.get("channel").isJsonObject()
            ? v.getAsJsonObject("channel").get("name").getAsString() : "";
        return new Sortie(v.get("name").getAsString(), canal, fichier.get("name").getAsString(),
            telechargement.get("downloadUrl").getAsString(), fichier.get("sha256Hash").getAsString().toLowerCase(Locale.ROOT),
            fichier.has("sizeBytes") ? fichier.get("sizeBytes").getAsLong() : -1);
    }

    /** Les versions de la liste qui sont des versions publiées (5.13.2, jamais 5.13.3-SNAPSHOT). */
    public static List<Sortie> publiees(List<Sortie> sorties) {
        return sorties.stream().filter(s -> Versions.estRelease(s.version())).toList();
    }

    /** Numéros de version d'une liste, triés du plus récent au plus ancien. */
    public static Set<String> numeros(List<Sortie> sorties) {
        Set<String> numeros = new TreeSet<>(Versions.ORDRE.reversed());
        sorties.forEach(s -> numeros.add(s.version()));
        return numeros;
    }
}
