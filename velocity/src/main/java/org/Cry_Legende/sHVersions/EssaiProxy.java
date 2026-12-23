package org.Cry_Legende.sHVersions;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Essaie un nouveau Velocity ou un nouveau Floodgate avant de le poser : un proxy jetable démarre avec les jars de tous nos plugins, sans
 * leurs réglages (donc sans aucune de nos bases), une fois comme le vrai est aujourd'hui, une fois avec la nouveauté. Tout ce qui se
 * chargeait la première fois doit se charger la seconde.
 */
final class EssaiProxy {

    /** Un nouveau jar essayé sur un proxy jetable ; rend {@code null} s'il marche, sinon ce qui casse. */
    interface Testeur {
        String tester(Path candidat) throws IOException, InterruptedException;
    }

    /**
     * Un plugin du proxy.
     *
     * @param donnees son dossier, où ses bibliothèques déjà téléchargées sont copiées avec lui (rien d'autre)
     */
    record Greffon(String id, Path jar, Path donnees) {
    }

    /**
     * @param raison  pourquoi il n'a pas démarré, {@code null} s'il a démarré
     * @param charges plugins que le proxy dit avoir chargés
     * @param pannes  erreurs d'un plugin qui ne va plus avec le proxy (méthode disparue, évènement refusé)
     */
    record Demarrage(String raison, Set<String> charges, Set<String> pannes) {
    }

    /** Sans base, plusieurs de nos plugins attendent la leur une demi-minute avant de laisser le proxy continuer. */
    private static final int SECONDES = 150;
    /** Beaucoup de plugins finissent de démarrer juste après le proxy. */
    private static final int APRES = 5;
    private static final Pattern CHARGE = Pattern.compile("Loaded plugin (\\S+) ");
    private static final Pattern REFUS = Pattern.compile("Couldn't pass \\w+ to \\S+");
    private static final Pattern LIAISON = Pattern.compile("\\w*(?:NoSuchMethodError|NoSuchFieldError|NoClassDefFoundError|ClassNotFoundException"
        + "|AbstractMethodError|IncompatibleClassChangeError|IllegalAccessError|VerifyError|UnsupportedClassVersionError)\\b.*");

    private final Path travail;

    EssaiProxy(Path travail) {
        this.travail = travail;
    }

    /**
     * @return {@code null} si tout ce qui marchait marche encore, sinon ce qui casse
     * @throws Essai.ImpossibleException le proxy d'aujourd'hui ne démarre pas non plus dans ces conditions : l'essai ne dit rien
     */
    String comparer(Path velocityActuel, List<Greffon> actuels, Path velocityNouveau, List<Greffon> nouveaux)
            throws IOException, InterruptedException {
        Demarrage temoin = demarrer(velocityActuel, actuels);
        if (temoin.raison() != null) {
            throw new Essai.ImpossibleException("le proxy en place n'y démarre pas non plus, " + temoin.raison());
        }
        return differences(temoin, demarrer(velocityNouveau, nouveaux));
    }

    static String differences(Demarrage temoin, Demarrage nouveau) {
        if (nouveau.raison() != null) {
            return nouveau.raison();
        }
        Set<String> pannes = new TreeSet<>(nouveau.pannes());
        pannes.removeAll(temoin.pannes());
        String cause = pannes.isEmpty() ? "" : " (" + pannes.iterator().next() + ")";
        Set<String> manquants = new TreeSet<>(temoin.charges());
        manquants.removeAll(nouveau.charges());
        if (!manquants.isEmpty()) {
            return "ne se charge plus avec lui : " + String.join(", ", manquants) + cause;
        }
        return pannes.isEmpty() ? null : "erreur nouvelle au démarrage" + cause;
    }

    private Demarrage demarrer(Path velocity, List<Greffon> greffons) throws IOException, InterruptedException {
        Path dossier = travail.resolve("essai");
        Essai.effacer(dossier);
        Path plugins = Files.createDirectories(dossier.resolve("plugins"));
        for (Greffon g : greffons) {
            Files.copy(g.jar(), plugins.resolve(g.id() + ".jar"));
            bibliotheques(g.donnees(), plugins.resolve(g.id()));
        }
        Files.createDirectories(plugins.resolve("bStats"));
        Files.writeString(plugins.resolve("bStats").resolve("config.txt"),
            "enabled=false\nlog-errors=false\nlog-sent-data=false\nlog-response-status-text=false\n");
        Files.writeString(dossier.resolve("velocity.toml"), """
            bind = "127.0.0.1:%d"
            online-mode = false

            [servers]
            test = "127.0.0.1:1"
            try = ["test"]

            [forced-hosts]

            [query]
            enabled = false
            """.formatted(Essai.portLibre()), StandardCharsets.UTF_8);
        try {
            Essai.Resultat r = Essai.lancer(dossier, List.of("-Xms64M", "-Xmx512M"), List.of("-jar", velocity.toAbsolutePath().toString()),
                SECONDES, "", "end", () -> TimeUnit.SECONDS.sleep(APRES));
            return lire(r);
        } finally {
            Essai.effacer(dossier);
        }
    }

    static Demarrage lire(Essai.Resultat r) {
        Set<String> charges = r.lignes().stream().map(CHARGE::matcher).filter(Matcher::find).map(m -> m.group(1).toLowerCase(Locale.ROOT))
            .collect(Collectors.toCollection(TreeSet::new));
        Set<String> pannes = r.lignes().stream().flatMap(l -> Stream.of(REFUS.matcher(l), LIAISON.matcher(l))).filter(Matcher::find)
            .map(m -> m.group().length() > 160 ? m.group().substring(0, 160) + "…" : m.group()).collect(Collectors.toCollection(TreeSet::new));
        return new Demarrage(r.pret() ? null : r.raison(), charges, pannes);
    }

    /** Les bibliothèques qu'un plugin a téléchargées dans son dossier (LuckPerms, LiteBans) : sans réseau, il ne pourrait pas les reprendre. */
    private static void bibliotheques(Path source, Path cible) throws IOException {
        if (source == null || !Files.isDirectory(source)) {
            return;
        }
        List<Path> jars;
        try (Stream<Path> tout = Files.walk(source, 4)) {
            jars = tout.filter(p -> p.getFileName().toString().endsWith(".jar") && Files.isRegularFile(p)).toList();
        }
        for (Path jar : jars) {
            Path vers = cible.resolve(source.relativize(jar).toString());
            Files.createDirectories(vers.getParent());
            Files.copy(jar, vers);
        }
    }
}
