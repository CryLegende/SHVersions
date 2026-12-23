package org.Cry_Legende.sHVersions;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.stream.Stream;

/**
 * Remplace le jar de Floodgate du proxy par le dernier build du site de GeyserMC, quand il est plus récent. Le jar est
 * vérifié (empreinte SHA-256 du site), essayé avec nos autres plugins sur un proxy jetable, puis posé sous le nom du jar en
 * place : le proxy en marche garde l'ancien fichier, le prochain démarrage prend le nouveau.
 */
final class MajFloodgate {

    private static final String PLATEFORME = "velocity";
    /** Identifiant du plugin, et son nom dans {@link Precedents}. */
    static final String FLOODGATE = "floodgate";

    enum Etat { A_JOUR, POSE, NON_OFFICIEL, ERREUR, ABSENT }

    /**
     * Résultat d'une recherche.
     *
     * @param cible    build visé (« 2.2.5 b150 »), {@code null} si la recherche n'a pas pu le déterminer
     * @param detail   explication pour la console et /shversions status
     * @param annoncer le staff n'en a pas encore été prévenu (webhook)
     */
    record Bilan(Instant quand, Etat etat, String cible, String detail, boolean annoncer) {
    }

    /** Un build de Floodgate publié par GeyserMC. */
    record Build(String version, int id, String sha256) {

        String nom() {
            return version + " b" + id;
        }

        boolean plusRecentQue(String versionEnPlace, int buildEnPlace) {
            int c = Versions.ORDRE.compare(version, versionEnPlace);
            return c > 0 || (c == 0 && id > buildEnPlace);
        }
    }

    /** L'empreinte du fichier téléchargé n'est pas celle du site. */
    static final class EmpreinteException extends IOException {
        EmpreinteException(String message) {
            super(message);
        }
    }

    private final Path travail;
    private final SHVersions.ReglagesFloodgate reglages;
    private final Memoire memoire;
    private final Precedents precedents;
    private final Http http;
    /** Builds qui ont raté leur essai : pas retentés avant le prochain démarrage du proxy (un de nos plugins a pu être mis à jour). */
    private final Set<String> rates = ConcurrentHashMap.newKeySet();

    MajFloodgate(Path travail, SHVersions.ReglagesFloodgate reglages, Memoire memoire, Precedents precedents) {
        this.travail = travail;
        this.reglages = reglages;
        this.memoire = memoire;
        this.precedents = precedents;
        this.http = new Http(reglages.hotes(), reglages.tailleMax());
    }

    /**
     * @param jarEnPlace jar de Floodgate du proxy, {@code null} s'il n'est pas installé
     * @param testeur    essaie le nouveau jar avec nos autres plugins ; {@code null} : pas d'essai
     */
    Bilan verifier(Path jarEnPlace, EssaiProxy.Testeur testeur) throws InterruptedException {
        try {
            nettoyer();
            return chercher(jarEnPlace, testeur);
        } catch (EmpreinteException e) {
            String cle = "floodgate.empreinte";
            boolean nouveau = !memoire.dejaAnnonce(cle, e.getMessage());
            if (nouveau) {
                memoire.retenir(cle, e.getMessage());
            }
            return new Bilan(Instant.now(), Etat.ERREUR, null, e.getMessage(), nouveau);
        } catch (IOException | RuntimeException e) {
            return new Bilan(Instant.now(), Etat.ERREUR, null, String.valueOf(e.getMessage()), false);
        } finally {
            try {
                nettoyer();
            } catch (IOException e) {
                // Le dossier de travail est vidé à la prochaine recherche
            }
        }
    }

    private Bilan chercher(Path jarEnPlace, EssaiProxy.Testeur testeur) throws IOException, InterruptedException {
        if (jarEnPlace == null) {
            return bilan(Etat.ABSENT, null, "Floodgate n'est pas installé : rien à suivre", false);
        }
        Jars.Identite identite = Jars.identite(jarEnPlace);
        if (identite == null || identite.build() < 0) {
            return bilan(Etat.ERREUR, null, "version de Floodgate illisible dans " + jarEnPlace.getFileName(), false);
        }
        String version = Versions.nombres(identite.version());
        int build = identite.build();
        Build dernier = dernierBuild(Versions.majeure(version));
        if (dernier == null) {
            return bilan(Etat.ERREUR, null, "aucun build de Floodgate " + Versions.majeure(version) + ".x trouvé", false);
        }
        if (!dernier.plusRecentQue(version, build)) {
            return bilan(Etat.A_JOUR, dernier.nom(), "Floodgate " + version + " b" + build + " est le dernier build",
                false);
        }
        if (reglages.verifierEnPlace()) {
            String refus = refusOfficiel(jarEnPlace, version, build);
            if (refus != null) {
                String sha = Jars.sha256(jarEnPlace);
                boolean nouveau = !memoire.dejaAnnonce("floodgate.non-officiel", sha);
                if (nouveau) {
                    memoire.retenir("floodgate.non-officiel", sha);
                }
                return bilan(Etat.NON_OFFICIEL, dernier.nom(), "Floodgate " + version + " b" + build + " : " + refus,
                    nouveau);
            }
        }
        if (precedents.refusee(FLOODGATE, dernier.nom())) {
            return bilan(Etat.A_JOUR, dernier.nom(), "Floodgate " + dernier.nom() + " a fait échouer un redémarrage, le build suivant "
                + "est attendu", false);
        }
        if (rates.contains(dernier.nom())) {
            return bilan(Etat.ERREUR, dernier.nom(), "Floodgate " + dernier.nom() + " a raté son essai", false);
        }
        Files.createDirectories(travail);
        Path jar = travail.resolve("floodgate-" + dernier.version() + "-" + dernier.id() + ".jar");
        String sha = http.telecharger(url(dernier), jar, "SHA-256");
        if (!sha.equalsIgnoreCase(dernier.sha256())) {
            throw new EmpreinteException("Floodgate " + dernier.nom() + " : empreinte différente de celle du site");
        }
        Jars.Identite recu = Jars.identite(jar);
        if (recu == null || !recu.nom().equalsIgnoreCase(identite.nom()) || recu.build() != dernier.id()) {
            throw new IOException("le fichier téléchargé n'est pas Floodgate " + dernier.nom());
        }
        String test = "";
        if (testeur != null) {
            String erreur = testeur.tester(jar);
            if (erreur != null) {
                rates.add(dernier.nom());
                String cle = "floodgate.test-rate";
                boolean nouveau = !memoire.dejaAnnonce(cle, dernier.nom());
                if (nouveau) {
                    memoire.retenir(cle, dernier.nom());
                }
                return bilan(Etat.ERREUR, dernier.nom(), "Floodgate " + dernier.nom() + " a raté son essai sur un proxy jetable : "
                    + erreur, nouveau);
            }
            test = ", essayé avec tous nos plugins";
        }
        precedents.garder(FLOODGATE, jarEnPlace);
        precedents.attendre(FLOODGATE, jarEnPlace, dernier.nom(), jar, version + " b" + build);
        Pose.poser(jar, jarEnPlace, jarEnPlace);
        return bilan(Etat.POSE, dernier.nom(), "Floodgate " + dernier.nom() + " posé à la place de " + version + " b"
            + build + test, true);
    }

    // ------------------------------------------------------------------ site de GeyserMC

    /** Dernier build de la plus récente version de la même version majeure ; {@code null} s'il n'y en a aucun. */
    Build dernierBuild(int majeure) throws IOException, InterruptedException {
        return dernierBuild(http.json(reglages.source()), v -> {
            try {
                return http.json(reglages.source() + "/versions/" + v + "/builds");
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new java.io.UncheckedIOException(new IOException("interrompu"));
            }
        }, majeure);
    }

    /**
     * @param projet réponse du projet (liste des versions)
     * @param builds réponse des builds d'une version
     */
    static Build dernierBuild(JsonElement projet, Function<String, JsonElement> builds, int majeure)
        throws IOException {
        List<String> versions = new ArrayList<>();
        JsonArray liste = projet.getAsJsonObject().getAsJsonArray("versions");
        if (liste != null) {
            liste.forEach(v -> {
                if (Versions.majeure(v.getAsString()) == majeure) {
                    versions.add(v.getAsString());
                }
            });
        }
        versions.sort(Versions.ORDRE.reversed());
        try {
            for (String version : versions) {
                Build meilleur = null;
                for (Build b : lireBuilds(version, builds.apply(version))) {
                    if (meilleur == null || b.id() > meilleur.id()) {
                        meilleur = b;
                    }
                }
                if (meilleur != null) {
                    return meilleur;
                }
            }
        } catch (java.io.UncheckedIOException e) {
            throw e.getCause();
        }
        return null;
    }

    /** Builds d'une version qui ont un téléchargement pour Velocity. */
    static List<Build> lireBuilds(String version, JsonElement racine) {
        List<Build> resultat = new ArrayList<>();
        JsonArray liste = racine.getAsJsonObject().getAsJsonArray("builds");
        if (liste == null) {
            return resultat;
        }
        for (JsonElement e : liste) {
            JsonObject b = e.getAsJsonObject();
            JsonObject telechargements = b.has("downloads") ? b.getAsJsonObject("downloads") : null;
            if (telechargements == null || !telechargements.has(PLATEFORME)
                || !telechargements.getAsJsonObject(PLATEFORME).has("sha256")) {
                continue;
            }
            resultat.add(new Build(version, b.get("build").getAsInt(),
                telechargements.getAsJsonObject(PLATEFORME).get("sha256").getAsString().toLowerCase(java.util.Locale.ROOT)));
        }
        return resultat;
    }

    private String url(Build build) {
        return reglages.source() + "/versions/" + build.version() + "/builds/" + build.id() + "/downloads/" + PLATEFORME;
    }

    /** @return {@code null} si le jar en place est le build officiel qu'il dit être, sinon ce qui l'en distingue */
    private String refusOfficiel(Path jarEnPlace, String version, int build) throws IOException, InterruptedException {
        Build officiel = lireBuilds(version, http.json(reglages.source() + "/versions/" + version + "/builds")).stream()
            .filter(b -> b.id() == build).findFirst().orElse(null);
        if (officiel == null) {
            return "le build " + build + " n'existe pas sur le site de GeyserMC (jar maison ?)";
        }
        if (!Jars.sha256(jarEnPlace).equalsIgnoreCase(officiel.sha256())) {
            return "son contenu n'est pas celui du build " + build + " du site de GeyserMC (jar modifié)";
        }
        return null;
    }

    // ------------------------------------------------------------------ divers

    private static Bilan bilan(Etat etat, String cible, String detail, boolean annoncer) {
        return new Bilan(Instant.now(), etat, cible, detail, annoncer);
    }

    void nettoyer() throws IOException {
        if (Files.notExists(travail)) {
            return;
        }
        try (Stream<Path> tout = Files.walk(travail)) {
            for (Path p : tout.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(p);
            }
        }
    }
}
