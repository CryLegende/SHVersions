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
 * place : Paper les met en service au prochain démarrage, rien ne change avant. Les jars sont vérifiés (empreinte de
 * Hangar, nom et version lus dans le jar, ViaBackwards retrouve dans ViaVersion tout ce qu'il y appelle) avant d'en
 * poser un seul. Une paire qui n'a pas démarré est écartée et remplacée par la dernière version publiée.
 */
final class MajVia {

    static final String VIA_VERSION = "ViaVersion";
    static final String VIA_BACKWARDS = "ViaBackwards";
    private static final String PLATEFORME = "PAPER";
    private static final String PAQUET = "com/viaversion/";
    private static final String CANAL_SUR = "Release";
    /** Paires essayées par recherche : au-delà, la prochaine recherche aura du nouveau. */
    private static final int ESSAIS = 4;
    private static final String REFUSEES = "via.paires-refusees";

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

    /**
     * Jar en place d'un des deux plugins.
     *
     * @param attente   jar qui le remplacera au prochain démarrage, {@code null} s'il n'y en a pas
     * @param enAttente version de ce jar
     */
    record EnPlace(String plugin, Path jar, String version, Path attente, String enAttente) {

        /** Version en service après le prochain démarrage. */
        String effective() {
            return enAttente != null ? enAttente : version;
        }

        /** Jar en service après le prochain démarrage. */
        Path jarEffectif() {
            return attente != null ? attente : jar;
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
    private volatile boolean enPanne;

    MajVia(Path plugins, Path travail, Reglages reglages, Memoire memoire) {
        this.plugins = plugins;
        this.travail = travail;
        this.reglages = reglages;
        this.memoire = memoire;
        this.http = new Http(reglages.hotes(), reglages.tailleMax());
    }

    /** La paire en place n'a pas démarré : la prochaine recherche l'écarte et repose une version publiée. */
    void signalerPanne() {
        enPanne = true;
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
        List<Hangar.Sortie> sortiesVia = sorties(VIA_VERSION, reglages.canaux());
        List<Hangar.Sortie> sortiesBackwards = backwards == null ? List.of() : sorties(VIA_BACKWARDS, reglages.canaux());
        via = exact(via, sortiesVia);
        backwards = backwards == null ? null : exact(backwards, sortiesBackwards);
        String enService = via.effective();
        String backwardsEnService = backwards == null ? null : backwards.effective();
        boolean attente = via.enAttente() != null || (backwards != null && backwards.enAttente() != null);

        List<ChoixVia.Choix> candidats;
        if (enPanne && !attente) {
            refuser(via.version() + " + " + (backwards == null ? "-" : backwards.version()));
            sortiesVia = sorties(VIA_VERSION, List.of(CANAL_SUR));
            sortiesBackwards = backwards == null ? List.of() : sorties(VIA_BACKWARDS, List.of(CANAL_SUR));
            ChoixVia.Choix secours = ChoixVia.secours(sortiesVia, sortiesBackwards, enService, backwardsEnService,
                refusees());
            if (secours == null) {
                return bilan(Etat.ERREUR, null, List.of(), "ViaVersion " + enService + " et ViaBackwards "
                    + backwardsEnService + " n'ont pas démarré, et aucune autre version publiée n'est disponible", null, true);
            }
            candidats = List.of(secours);
        } else {
            candidats = enPanne ? List.of() : ChoixVia.candidats(sortiesVia, sortiesBackwards, enService,
                backwardsEnService, refusees());
        }
        if (candidats.isEmpty()) {
            return bilan(Etat.A_JOUR, enService, List.of(), "ViaVersion " + enService + (backwards == null ? ""
                : " et ViaBackwards " + backwardsEnService) + (attente ? " (posé, actif au prochain démarrage)" : ""),
                null, false);
        }
        for (EnPlace p : backwards == null ? List.of(via) : List.of(via, backwards)) {
            boolean vise = candidats.stream().anyMatch(c -> p.plugin().equals(VIA_VERSION) ? c.viaVersion() : c.viaBackwards());
            String refus = vise && reglages.verifierEnPlace() ? refusOfficiel(p,
                p.plugin().equals(VIA_VERSION) ? sortiesVia : sortiesBackwards) : null;
            if (refus != null) {
                String cle = "via." + p.plugin() + ".non-officiel";
                String sha = Jars.sha256(p.jar());
                boolean nouveau = !memoire.dejaAnnonce(cle, sha);
                if (nouveau) {
                    memoire.retenir(cle, sha);
                }
                return bilan(Etat.NON_OFFICIEL, candidats.getFirst().cible(), List.of(), p.plugin() + " " + p.version()
                    + " : " + refus, p.plugin(), nouveau);
            }
        }

        Files.createDirectories(travail);
        Map<String, Path> telecharges = new HashMap<>();
        for (ChoixVia.Choix c : candidats.subList(0, Math.min(ESSAIS, candidats.size()))) {
            Path jarVia = c.viaVersion() ? telecharger(VIA_VERSION, c.cible(), sortiesVia, telecharges) : via.jarEffectif();
            Path jarBackwards = backwards == null ? null : c.viaBackwards()
                ? telecharger(VIA_BACKWARDS, c.cibleBackwards(), sortiesBackwards, telecharges) : backwards.jarEffectif();
            if (jarBackwards != null && !Liens.manquants(jarBackwards, jarVia, PAQUET).isEmpty()) {
                refuser(c.paire());
                continue;
            }
            return poser(c, via, backwards, jarVia, jarBackwards);
        }
        return bilan(Etat.A_JOUR, enService, List.of(), "ViaVersion " + enService + " gardé : la "
            + candidats.getFirst().cible() + " attend un ViaBackwards qui va avec", null, false);
    }

    private Bilan poser(ChoixVia.Choix c, EnPlace via, EnPlace backwards, Path jarVia, Path jarBackwards)
        throws IOException {
        List<Path> posees = new ArrayList<>();
        List<String> noms = new ArrayList<>();
        try {
            if (c.viaVersion()) {
                poserUn(via, jarVia, c.cible(), posees, noms);
            }
            if (c.viaBackwards()) {
                poserUn(backwards, jarBackwards, c.cibleBackwards(), posees, noms);
            }
        } catch (IOException e) {
            for (Path p : posees) {
                Files.deleteIfExists(p);
            }
            throw new IOException("pose impossible, rien n'est posé : " + e.getMessage());
        }
        return bilan(Etat.POSE, c.cible(), List.copyOf(noms), "posé dans update : " + String.join(", ", noms), null, true);
    }

    private void poserUn(EnPlace p, Path jar, String version, List<Path> posees, List<String> noms) throws IOException {
        Path destination = plugins.resolve("update").resolve(p.jar().getFileName().toString());
        String sha = Jars.sha256(jar);
        Pose.poser(jar, destination, p.jar());
        posees.add(destination);
        noms.add(p.plugin() + " " + version);
        memoire.retenir("via." + p.plugin() + ".pose", version + " " + sha);
    }

    private List<Hangar.Sortie> sorties(String plugin, List<String> canaux) throws IOException, InterruptedException {
        return Hangar.sorties(http, reglages.hangar(), plugin, canaux, PLATEFORME);
    }

    // ------------------------------------------------------------------ paires refusées

    private java.util.Set<String> refusees() {
        String v = memoire.lire(REFUSEES);
        return v == null ? java.util.Set.of() : java.util.Set.of(v.split(" \\| "));
    }

    /** Garde les dernières paires refusées : elles ne sont plus jamais essayées. */
    private void refuser(String paire) {
        List<String> toutes = new ArrayList<>(refusees());
        if (toutes.contains(paire)) {
            return;
        }
        toutes.add(paire);
        toutes.sort(null);
        memoire.retenir(REFUSEES, String.join(" | ", toutes.subList(Math.max(0, toutes.size() - 60), toutes.size())));
    }

    // ------------------------------------------------------------------ jar officiel

    /**
     * @return {@code null} si le jar en place est le jar officiel de sa version, sinon ce qui l'en distingue
     */
    private String refusOfficiel(EnPlace p, List<Hangar.Sortie> sorties) throws IOException, InterruptedException {
        if (connu(p.plugin(), p.jar(), sorties) != null) {
            return null;
        }
        if (!Versions.estRelease(p.version())) {
            return "version " + p.version() + " : ce jar ne vient pas de Hangar (développement ou jar maison)";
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

    /**
     * Version exacte des jars : un jar de développement n'écrit que « 5.13.3-SNAPSHOT », son numéro de build (+1171) se
     * retrouve par son empreinte.
     */
    private EnPlace exact(EnPlace p, List<Hangar.Sortie> sorties) throws IOException {
        String version = connu(p.plugin(), p.jar(), sorties);
        String attente = p.attente() == null ? null : connu(p.plugin(), p.attente(), sorties);
        return new EnPlace(p.plugin(), p.jar(), version == null ? p.version() : version, p.attente(),
            attente == null ? p.enAttente() : attente);
    }

    /** Version de Hangar de ce jar d'après son empreinte (liste des sorties, puis dernier jar posé), sinon {@code null}. */
    private String connu(String plugin, Path jar, List<Hangar.Sortie> sorties) throws IOException {
        String sha = Jars.sha256(jar);
        for (Hangar.Sortie s : sorties) {
            if (s.sha256().equalsIgnoreCase(sha)) {
                return s.version();
            }
        }
        String pose = memoire.lire("via." + plugin + ".pose");
        return pose != null && pose.endsWith(" " + sha) ? pose.substring(0, pose.indexOf(' ')) : null;
    }

    private Path telecharger(String plugin, String version, List<Hangar.Sortie> sorties, Map<String, Path> deja)
        throws IOException, InterruptedException {
        Path fait = deja.get(plugin + version);
        if (fait != null) {
            return fait;
        }
        Hangar.Sortie sortie = sorties.stream().filter(s -> s.version().equals(version)).findFirst().orElseThrow();
        Path fichier = travail.resolve(plugin + "-" + deja.size() + ".jar");
        String sha = http.telecharger(sortie.url(), fichier, "SHA-256");
        if (!sha.equalsIgnoreCase(sortie.sha256())) {
            throw new EmpreinteException(plugin + " " + version + " : empreinte différente de celle de Hangar");
        }
        Jars.Identite identite = Jars.identite(fichier);
        if (identite == null || !identite.nom().equalsIgnoreCase(plugin)
            || !identite.version().equals(Versions.sansBuild(version))) {
            throw new IOException("le fichier téléchargé n'est pas " + plugin + " " + version);
        }
        deja.put(plugin + version, fichier);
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
        boolean attend = enAttente != null && enAttente.nom().equalsIgnoreCase(plugin);
        return new EnPlace(plugin, trouve, identite.version(), attend ? attente : null,
            attend ? enAttente.version() : null);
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
