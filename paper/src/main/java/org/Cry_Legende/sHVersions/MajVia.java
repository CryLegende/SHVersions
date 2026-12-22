package org.Cry_Legende.sHVersions;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;
import java.util.stream.Stream;

/**
 * Pose les nouvelles versions de ViaVersion et de ViaBackwards dans le dossier update de Paper, sous le nom du jar en
 * place : Paper les met en service au prochain démarrage, rien ne change avant. Les deux jars sont de la même sortie,
 * vérifiés (empreinte de Hangar, nom et version lus dans le jar) avant d'en poser un seul.
 */
final class MajVia {

    static final String VIA_VERSION = "ViaVersion";
    static final String VIA_BACKWARDS = "ViaBackwards";
    private static final String PLATEFORME = "PAPER";

    enum Etat { A_JOUR, POSE, NON_OFFICIEL, ERREUR, ABSENT }

    /**
     * Résultat d'une recherche.
     *
     * @param cible    sortie visée, {@code null} si la recherche n'a pas pu la déterminer
     * @param poses    jars posés par cette recherche (« ViaVersion 5.13.3 »)
     * @param detail   explication pour la console et /shversions status
     * @param plugin   plugin concerné par un jar non officiel ou une empreinte refusée, sinon {@code null}
     * @param annoncer le staff n'en a pas encore été prévenu (webhook)
     */
    record Bilan(Instant quand, Etat etat, String cible, List<String> poses, String detail, String plugin,
                 boolean annoncer) {
    }

    /** Jar en place d'un des deux plugins. */
    record EnPlace(String plugin, Path jar, String version, String enAttente) {

        /** Version la plus récente entre le jar en place et celui qui attend le prochain démarrage. */
        String effective() {
            return enAttente != null && Versions.ORDRE.compare(enAttente, version) > 0 ? enAttente : version;
        }
    }

    /** L'empreinte du fichier téléchargé n'est pas celle que Hangar donne. */
    static final class EmpreinteException extends IOException {
        EmpreinteException(String message) {
            super(message);
        }
    }

    private record CacheJar(long modifie, long taille, Jars.Identite identite) {
    }

    private final Path plugins;
    private final Path travail;
    private final Http http;
    private final Reglages reglages;
    private final Memoire memoire;
    private final Map<Path, CacheJar> cache = new HashMap<>();

    MajVia(Path plugins, Path travail, Reglages reglages, Memoire memoire) {
        this.plugins = plugins;
        this.travail = travail;
        this.reglages = reglages;
        this.memoire = memoire;
        this.http = new Http(reglages.hotes(), reglages.tailleMax());
    }

    Bilan verifier() throws InterruptedException {
        try {
            nettoyer();
            return chercher();
        } catch (EmpreinteException e) {
            return erreurEmpreinte(e);
        } catch (IOException | RuntimeException e) {
            return bilan(Etat.ERREUR, null, List.of(), String.valueOf(e.getMessage()), null, false);
        } finally {
            try {
                nettoyer();
            } catch (IOException e) {
                // Le dossier de travail est vidé à la prochaine recherche
            }
        }
    }

    private Bilan chercher() throws IOException, InterruptedException {
        EnPlace via = trouver(VIA_VERSION);
        EnPlace backwards = trouver(VIA_BACKWARDS);
        if (via == null) {
            return bilan(Etat.ABSENT, null, List.of(), "ViaVersion n'est pas installé : rien à suivre", null, false);
        }
        List<Hangar.Sortie> sortiesVia = Hangar.sorties(http, reglages.hangar(), VIA_VERSION, reglages.canaux(),
            PLATEFORME);
        List<Hangar.Sortie> sortiesBackwards = backwards == null ? List.of()
            : Hangar.sorties(http, reglages.hangar(), VIA_BACKWARDS, reglages.canaux(), PLATEFORME);
        ChoixVia.Choix choix = ChoixVia.choisir(sortiesVia, sortiesBackwards, via.effective(),
            backwards == null ? null : backwards.effective());
        if (!choix.aPoser()) {
            String attente = via.enAttente() != null || (backwards != null && backwards.enAttente() != null)
                ? " (posé, actif au prochain démarrage)" : "";
            return bilan(Etat.A_JOUR, choix.cible(), List.of(), choix.raison() + attente, null, false);
        }
        List<EnPlace> remplaces = new ArrayList<>();
        if (choix.viaVersion()) {
            remplaces.add(via);
        }
        if (choix.viaBackwards()) {
            remplaces.add(backwards);
        }
        if (reglages.verifierEnPlace()) {
            for (EnPlace p : remplaces) {
                String refus = refusOfficiel(p);
                if (refus != null) {
                    String cle = "via." + p.plugin() + ".non-officiel";
                    String sha = Jars.sha256(p.jar());
                    boolean nouveau = !memoire.dejaAnnonce(cle, sha);
                    if (nouveau) {
                        memoire.retenir(cle, sha);
                    }
                    return bilan(Etat.NON_OFFICIEL, choix.cible(), List.of(), p.plugin() + " " + p.version() + " : "
                        + refus, p.plugin(), nouveau);
                }
            }
        }
        Files.createDirectories(travail);
        Map<EnPlace, Path> pretes = new HashMap<>();
        for (EnPlace p : remplaces) {
            Hangar.Sortie sortie = (p.plugin().equals(VIA_VERSION) ? sortiesVia : sortiesBackwards).stream()
                .filter(s -> s.version().equals(choix.cible())).findFirst().orElseThrow();
            pretes.put(p, telecharger(p.plugin(), sortie));
        }
        List<Path> posees = new ArrayList<>();
        List<String> noms = new ArrayList<>();
        try {
            for (EnPlace p : remplaces) {
                Path destination = plugins.resolve("update").resolve(p.jar().getFileName().toString());
                Pose.poser(pretes.get(p), destination, p.jar());
                posees.add(destination);
                noms.add(p.plugin() + " " + choix.cible());
            }
        } catch (IOException e) {
            for (Path p : posees) {
                Files.deleteIfExists(p);
            }
            throw new IOException("pose impossible, rien n'est posé : " + e.getMessage());
        }
        return bilan(Etat.POSE, choix.cible(), List.copyOf(noms), "posé dans update : " + String.join(", ", noms),
            null, true);
    }

    // ------------------------------------------------------------------ jar officiel

    /**
     * @return {@code null} si le jar en place est le jar officiel de sa version, sinon ce qui l'en distingue
     */
    private String refusOfficiel(EnPlace p) throws IOException, InterruptedException {
        if (!Versions.estRelease(p.version())) {
            return "version " + p.version() + " : ce n'est pas une version publiée (développement ou jar maison)";
        }
        Hangar.Sortie officielle = Hangar.sortie(http, reglages.hangar(), p.plugin(), p.version(), PLATEFORME);
        if (officielle == null) {
            return "version " + p.version() + " inconnue de Hangar (jar maison ?)";
        }
        if (Jars.sha256(p.jar()).equalsIgnoreCase(officielle.sha256())) {
            return null;
        }
        Files.createDirectories(travail);
        Path reference = travail.resolve("officiel-" + officielle.nom());
        String sha = http.telecharger(officielle.url(), reference, "SHA-256");
        if (!sha.equalsIgnoreCase(officielle.sha256())) {
            throw new EmpreinteException("l'empreinte de " + p.plugin() + " " + p.version() + " différente de Hangar");
        }
        TreeSet<String> differences = Jars.differences(p.jar(), reference, reglages.fichiersDeBuild());
        if (differences.isEmpty()) {
            return null;
        }
        return differences.size() + " fichier(s) différent(s) du jar officiel de la " + p.version() + " (par exemple "
            + differences.first() + ") : jar modifié";
    }

    private Path telecharger(String plugin, Hangar.Sortie sortie) throws IOException, InterruptedException {
        Path fichier = travail.resolve(sortie.nom());
        String sha = http.telecharger(sortie.url(), fichier, "SHA-256");
        if (!sha.equalsIgnoreCase(sortie.sha256())) {
            throw new EmpreinteException(plugin + " " + sortie.version() + " : empreinte différente de celle de Hangar");
        }
        Jars.Identite identite = Jars.identite(fichier);
        if (identite == null || !identite.nom().equalsIgnoreCase(plugin) || !identite.version().equals(sortie.version())) {
            throw new IOException("le fichier téléchargé n'est pas " + plugin + " " + sortie.version());
        }
        return fichier;
    }

    private Bilan erreurEmpreinte(EmpreinteException e) {
        String cle = "via.empreinte";
        boolean nouveau = !memoire.dejaAnnonce(cle, e.getMessage());
        if (nouveau) {
            memoire.retenir(cle, e.getMessage());
        }
        return bilan(Etat.ERREUR, null, List.of(), e.getMessage(), "empreinte", nouveau);
    }

    // ------------------------------------------------------------------ jars en place

    /** Jar du plugin dans le dossier plugins (trouvé par le nom de son plugin.yml), {@code null} s'il n'y est pas. */
    synchronized EnPlace trouver(String plugin) throws IOException {
        List<Path> jars;
        try (Stream<Path> liste = Files.list(plugins)) {
            jars = liste.filter(f -> f.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".jar")
                && Files.isRegularFile(f)).sorted().toList();
        }
        Path trouve = null;
        Jars.Identite identite = null;
        for (Path jar : jars) {
            Jars.Identite i = identite(jar);
            if (i != null && i.nom().equalsIgnoreCase(plugin)) {
                if (trouve != null) {
                    throw new IOException("deux jars de " + plugin + " dans plugins : " + trouve.getFileName() + " et "
                        + jar.getFileName());
                }
                trouve = jar;
                identite = i;
            }
        }
        if (trouve == null) {
            return null;
        }
        Path attente = plugins.resolve("update").resolve(trouve.getFileName().toString());
        Jars.Identite enAttente = Files.isRegularFile(attente) ? Jars.identite(attente) : null;
        return new EnPlace(plugin, trouve, identite.version(),
            enAttente != null && enAttente.nom().equalsIgnoreCase(plugin) ? enAttente.version() : null);
    }

    private Jars.Identite identite(Path jar) throws IOException {
        long modifie = Files.getLastModifiedTime(jar).toMillis();
        long taille = Files.size(jar);
        CacheJar c = cache.get(jar);
        if (c != null && c.modifie() == modifie && c.taille() == taille) {
            return c.identite();
        }
        Jars.Identite i = Jars.identite(jar);
        cache.put(jar, new CacheJar(modifie, taille, i));
        return i;
    }

    // ------------------------------------------------------------------ divers

    private static Bilan bilan(Etat etat, String cible, List<String> poses, String detail, String plugin,
                               boolean annoncer) {
        return new Bilan(Instant.now(), etat, cible, poses, detail, plugin, annoncer);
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

    /** Jar d'un plugin en place, pour /shversions status. */
    Optional<EnPlace> enPlace(String plugin) {
        try {
            return Optional.ofNullable(trouver(plugin));
        } catch (IOException e) {
            return Optional.empty();
        }
    }
}
