package org.Cry_Legende.sHVersions;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Pose les nouvelles versions de ViaVersion et de ViaBackwards dans le dossier update de Paper, sous le nom du jar en
 * place : Paper les met en service au prochain démarrage, rien ne change avant. Les jars sont vérifiés (empreinte de
 * Hangar, nom et version lus dans le jar, ViaBackwards retrouve dans ViaVersion tout ce qu'il y appelle), puis essayés
 * sur un serveur jetable ({@link EssaiVia}), avant d'en poser un seul. Les jars en place sont gardés jusqu'à ce que les
 * nouveaux aient tenu un vrai démarrage ({@link Precedents}). Une paire qui n'a pas démarré est écartée ; une paire seulement trop lente
 * a droit à trois nuits.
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
    /** Suivi de la paire : nuits de suite où elle a été trop lente et date de la dernière (« 2 2026-12-24T02:41:05Z »). */
    private static final String LENTE = "via.paire-lente.";
    private static final Pattern LENTEUR = Pattern.compile("(\\d{1,3}) (\\d{4}-\\S+Z)");
    /** Nuits de suite où une paire peut dépasser le délai : à la troisième, elle est écartée. */
    private static final int NUITS = 3;
    /** Une paire trop lente attend la nuit suivante, pas la recherche suivante : une heure après, la machine est encore chargée. */
    private static final Duration REPRISE = Duration.ofHours(12);

    /**
     * TROUVE : une nouvelle version attend l'heure de son essai. ESSAI_RATE : elle l'a raté, elle est écartée. ESSAI_LENT : elle n'a pas
     * démarré à temps, elle est réessayée la nuit suivante.
     */
    enum Etat { A_JOUR, TROUVE, POSE, NON_OFFICIEL, ESSAI_RATE, ESSAI_LENT, ERREUR, ABSENT }

    /**
     * Résultat d'une recherche.
     *
     * @param cible    sortie visée, {@code null} si la recherche n'a pas pu la déterminer
     * @param poses    jars posés par cette recherche (« ViaVersion 5.13.3 »)
     * @param detail   explication pour la console et /shversions status
     * @param plugin   plugin concerné par un jar non officiel, « empreinte » ou « essai » pour une erreur à annoncer, sinon {@code null}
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

    /** Essaie une paire de jars avant sa pose ({@link EssaiVia}). */
    interface Essayeur {
        /** L'heure permet un essai. */
        boolean permis(LocalTime heure);

        /**
         * @param backwards jar de ViaBackwards, {@code null} s'il n'est pas installé
         * @return {@code null} si la paire marche, sinon ce qui ne va pas
         * @throws Essai.ImpossibleException même la paire en place échoue : l'essai ne dit rien de la nouvelle
         */
        Essai.Echec essayer(Path via, Path backwards, Path viaEnPlace, Path backwardsEnPlace) throws IOException, InterruptedException;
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
    private final Precedents precedents;
    private final Essayeur essai;
    private final Clock horloge;
    private final Map<Path, CacheJar> cache = new HashMap<>();
    private volatile boolean enPanne;

    /** @param essai serveur jetable qui essaie chaque paire avant sa pose ; {@code null} : pas d'essai */
    MajVia(Path plugins, Path travail, Reglages reglages, Memoire memoire, Precedents precedents, Essayeur essai, Clock horloge) {
        this.plugins = plugins;
        this.travail = travail;
        this.reglages = reglages;
        this.memoire = memoire;
        this.precedents = precedents;
        this.essai = essai;
        this.horloge = horloge;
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
            return erreurAnnoncee("empreinte", e);
        } catch (Essai.ImpossibleException e) {
            return erreurAnnoncee("essai", e);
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
                backwardsEnService, refusees()).stream().filter(c -> !(c.viaVersion() && precedents.refusee(VIA_VERSION, c.cible()))
                && !(c.viaBackwards() && precedents.refusee(VIA_BACKWARDS, c.cibleBackwards()))).toList();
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

        // Une panne se répare tout de suite, sans attendre l'heure creuse : la version publiée remise a déjà servi
        boolean essayer = essai != null && !enPanne;
        if (essayer && !essai.permis(LocalTime.now(horloge.withZone(reglages.fuseau())))) {
            ChoixVia.Choix c = candidats.getFirst();
            return bilan(Etat.TROUVE, c.cible(), List.of(), noms(c), null, false);
        }
        Files.createDirectories(travail);
        Map<String, Path> telecharges = new HashMap<>();
        List<String> rates = new ArrayList<>();
        List<String> lentes = new ArrayList<>();
        for (ChoixVia.Choix c : candidats.subList(0, Math.min(ESSAIS, candidats.size()))) {
            Lenteur avant = lenteur(c.paire());
            if (essayer && avant != null && avant.derniere().plus(REPRISE).isAfter(horloge.instant())) {
                lentes.add(noms(c));
                continue;
            }
            Path jarVia = c.viaVersion() ? telecharger(VIA_VERSION, c.cible(), sortiesVia, telecharges) : via.jarEffectif();
            Path jarBackwards = backwards == null ? null : c.viaBackwards()
                ? telecharger(VIA_BACKWARDS, c.cibleBackwards(), sortiesBackwards, telecharges) : backwards.jarEffectif();
            if (jarBackwards != null && !Liens.manquants(jarBackwards, jarVia, PAQUET).isEmpty()) {
                refuser(c.paire());
                continue;
            }
            Essai.Echec echec = essayer ? essai.essayer(jarVia, jarBackwards, via.jarEffectif(), backwards == null ? null
                : backwards.jarEffectif()) : null;
            memoire.oublier("via.essai");
            if (echec == null) {
                memoire.oublierTout(LENTE);
                return poser(c, via, backwards, jarVia, jarBackwards);
            }
            int nuits = echec.lent() ? (avant == null ? 1 : avant.nuits() + 1) : 0;
            if (nuits > 0 && nuits < NUITS) {
                memoire.retenir(LENTE + c.paire(), nuits + " " + horloge.instant());
                lentes.add(noms(c) + " : " + echec.raison());
                continue;
            }
            memoire.oublier(LENTE + c.paire());
            refuser(c.paire());
            rates.add(noms(c) + " : " + echec.raison() + (echec.lent() ? ", " + NUITS + " nuits de suite" : ""));
        }
        if (!rates.isEmpty()) {
            return bilan(Etat.ESSAI_RATE, enService, List.of(), String.join(" ; ", rates), null, true);
        }
        if (!lentes.isEmpty()) {
            return bilan(Etat.ESSAI_LENT, enService, List.of(), String.join(" ; ", lentes), null, false);
        }
        return bilan(Etat.A_JOUR, enService, List.of(), "ViaVersion " + enService + " gardé : la "
            + candidats.getFirst().cible() + " attend un ViaBackwards qui va avec", null, false);
    }

    /** « ViaVersion 5.13.3 et ViaBackwards 5.13.3 » : ce que cette paire change. */
    private static String noms(ChoixVia.Choix c) {
        String v = c.viaVersion() ? VIA_VERSION + " " + c.cible() : "";
        String b = c.viaBackwards() ? VIA_BACKWARDS + " " + c.cibleBackwards() : "";
        return v + (v.isEmpty() || b.isEmpty() ? "" : " et ") + b;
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
            precedents.oublier(VIA_VERSION);
            precedents.oublier(VIA_BACKWARDS);
            throw new IOException("pose impossible, rien n'est posé : " + e.getMessage());
        }
        return bilan(Etat.POSE, c.cible(), List.copyOf(noms), "posé dans update : " + String.join(", ", noms), null, true);
    }

    private void poserUn(EnPlace p, Path jar, String version, List<Path> posees, List<String> noms) throws IOException {
        Path destination = miseEnAttente(p.jar());
        String sha = Jars.sha256(jar);
        if (!enPanne) {
            // Une version qui ne démarre pas n'est pas une version à garder
            precedents.garder(p.plugin(), p.jar());
            precedents.attendre(p.plugin(), p.jar(), version, jar, p.version());
        }
        Pose.poser(jar, destination, p.jar());
        posees.add(destination);
        noms.add(p.plugin() + " " + version);
        memoire.retenir("via." + p.plugin() + ".pose", version + " " + sha);
    }

    private List<Hangar.Sortie> sorties(String plugin, List<String> canaux) throws IOException, InterruptedException {
        return Hangar.sorties(http, reglages.hangar(), plugin, canaux, PLATEFORME);
    }

    // ------------------------------------------------------------------ retour à la version d'avant

    /** Là où Paper prend les jars à mettre en service au prochain démarrage. */
    static Path miseEnAttente(Path enPlace) {
        return enPlace.resolveSibling("update").resolve(enPlace.getFileName().toString());
    }

    /**
     * Les jars posés n'ont pas tenu leur premier démarrage : ceux d'avant reprennent leur place au prochain, et ces versions ne sont plus
     * jamais reprises.
     */
    static void revenir(Precedents precedents, List<Precedents.Attente> attentes) throws IOException {
        for (Precedents.Attente a : attentes) {
            precedents.remettre(a, miseEnAttente(a.cible()));
        }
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

    /**
     * Une paire qui n'a pas démarré à temps.
     *
     * @param nuits    nuits de suite où c'est arrivé
     * @param derniere la dernière fois
     */
    private record Lenteur(int nuits, Instant derniere) {
    }

    private Lenteur lenteur(String paire) {
        String v = memoire.lire(LENTE + paire);
        Matcher m = LENTEUR.matcher(v == null ? "" : v);
        return m.matches() ? new Lenteur(Integer.parseInt(m.group(1)), Instant.parse(m.group(2))) : null;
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

    /** Erreur dite au staff une seule fois. {@code sujet} : empreinte ou essai. */
    private Bilan erreurAnnoncee(String sujet, IOException e) {
        String cle = "via." + sujet;
        boolean nouveau = !memoire.dejaAnnonce(cle, e.getMessage());
        if (nouveau) {
            memoire.retenir(cle, e.getMessage());
        }
        return bilan(Etat.ERREUR, null, List.of(), e.getMessage(), sujet, nouveau);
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
