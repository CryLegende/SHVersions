package org.Cry_Legende.sHVersions;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Un serveur jetable, lancé à côté du vrai pour voir si une nouvelle version démarre : dernière priorité pour le processeur et le disque,
 * aucun accès au réseau, tué au bout du délai même si le vrai serveur s'arrête entre-temps.
 */
final class Essai {

    /** Connexions sortantes envoyées vers un port fermé, noms de machines introuvables (fichier « hotes » du dossier de l'essai). */
    private static final List<String> SANS_RESEAU = List.of("-DsocksProxyHost=127.0.0.1", "-DsocksProxyPort=9", "-DsocksNonProxyHosts=",
        "-Dhttp.proxyHost=127.0.0.1", "-Dhttp.proxyPort=9", "-Dhttps.proxyHost=127.0.0.1", "-Dhttps.proxyPort=9", "-Dhttp.nonProxyHosts=",
        "-Djdk.net.hosts.file=hotes");
    private static final Pattern COULEURS = Pattern.compile("\\u001B\\[[0-9;]*m");
    private static final Pattern ERREUR = Pattern.compile("(?:[a-z][\\w$]*\\.)+[A-Z][\\w$]*(?:Exception|Error)\\b.*");
    /** Temps laissé au serveur pour s'arrêter proprement, en secondes. */
    private static final int ARRET = 10;

    /** Début du message quand l'essai n'a pas pu se faire. */
    static final String IMPOSSIBLE = "essai impossible : ";

    private Essai() {
    }

    /** L'essai lui-même n'a pas pu se faire (même la version en place échoue) : il ne dit rien de la nouvelle version. */
    static final class ImpossibleException extends IOException {
        ImpossibleException(String raison) {
            super(IMPOSSIBLE + raison);
        }
    }

    /**
     * @param pret   le serveur a fini de démarrer dans le délai
     * @param lignes sa console, sans les couleurs
     * @param code   code de sortie s'il s'est arrêté tout seul avant, sinon {@code null}
     * @param duree  secondes jusqu'au démarrage complet, ou jusqu'à l'abandon
     */
    record Resultat(boolean pret, List<String> lignes, Integer code, double duree) {

        /** Pourquoi il n'a pas démarré, en une phrase. */
        String raison() {
            String cause = lignes.stream().map(ERREUR::matcher).filter(Matcher::find).map(Matcher::group).findFirst()
                .orElseGet(() -> lignes.isEmpty() ? "" : lignes.getLast());
            String fin = code == null ? String.format(Locale.FRANCE, "pas prêt en %.0f s", duree) : "arrêté tout seul (code " + code + ")";
            return cause.isBlank() ? fin : fin + " : " + (cause.length() > 200 ? cause.substring(0, 200) + "…" : cause);
        }
    }

    /**
     * Pourquoi un essai a échoué.
     *
     * @param lent le délai est dépassé, sans autre erreur : la machine était peut-être chargée, un autre essai peut réussir
     */
    record Echec(String raison, boolean lent) {
    }

    /** Ce qui se fait pendant que le serveur jetable tourne. */
    interface Pendant {
        void faire() throws IOException, InterruptedException;
    }

    /**
     * Lance le même Java que ce serveur dans ce dossier, attend « Done ( », fait {@code pendant}, puis l'arrête.
     *
     * @param dossier   dossier de l'essai, déjà préparé
     * @param options   options de Java (mémoire...)
     * @param arguments jar du serveur et ses arguments
     * @param delai     secondes au plus pour démarrer
     * @param coeurs    cœurs permis (liste de taskset) ; vide : ceux de ce serveur
     * @param arret     commande d'arrêt tapée dans sa console
     */
    static Resultat lancer(Path dossier, List<String> options, List<String> arguments, int delai, String coeurs, String arret, Pendant pendant)
            throws IOException, InterruptedException {
        Files.writeString(dossier.resolve("hotes"), "127.0.0.1 localhost" + nomDeLaMachine() + "\n", StandardCharsets.UTF_8);
        List<String> commande = new ArrayList<>();
        prefixe(commande, "/usr/bin/timeout", "-k", "5", String.valueOf(delai + ARRET + 20));
        if (!coeurs.isBlank()) {
            prefixe(commande, "/usr/bin/taskset", "-c", coeurs.replace(" ", ""));
        }
        prefixe(commande, "/usr/bin/ionice", "-c", "3");
        // Le serveur tourne en priorité haute (nice -20) et ses enfants en héritent : 39 de plus mène à 19, la plus basse, d'où qu'on parte.
        prefixe(commande, "/usr/bin/nice", "-n", "39");
        commande.add(ProcessHandle.current().info().command().orElse("java"));
        commande.addAll(options);
        commande.add("-XX:ActiveProcessorCount=2");
        commande.addAll(SANS_RESEAU);
        commande.addAll(arguments);

        long debut = System.nanoTime();
        Process process = new ProcessBuilder(commande).directory(dossier.toFile()).redirectErrorStream(true).start();
        List<String> lignes = new ArrayList<>();
        CountDownLatch pret = new CountDownLatch(1);
        Thread lecteur = Thread.ofVirtual().start(() -> {
            try (var console = process.inputReader(StandardCharsets.UTF_8)) {
                String ligne;
                while ((ligne = console.readLine()) != null) {
                    synchronized (lignes) {
                        if (lignes.size() < 5000) {
                            lignes.add(COULEURS.matcher(ligne).replaceAll("").strip());
                        }
                    }
                    if (ligne.contains("Done (")) {
                        pret.countDown();
                    }
                }
            } catch (IOException e) {
                // Le processus est terminé
            }
        });
        try {
            boolean demarre = false;
            while (!demarre && process.isAlive() && (System.nanoTime() - debut) / 1_000_000_000L < delai) {
                demarre = pret.await(200, TimeUnit.MILLISECONDS);
            }
            double duree = (System.nanoTime() - debut) / 1e9;
            if (!demarre && !process.isAlive()) {
                lecteur.join(2000);
                return new Resultat(false, copie(lignes), process.exitValue(), duree);
            }
            if (demarre) {
                pendant.faire();
            }
            try (OutputStream entree = process.getOutputStream()) {
                entree.write((arret + "\n").getBytes(StandardCharsets.UTF_8));
            } catch (IOException e) {
                // Arrêté de force plus bas
            }
            process.waitFor(demarre ? ARRET : 1, TimeUnit.SECONDS);
            return new Resultat(demarre, copie(lignes), null, duree);
        } finally {
            // Le serveur est un enfant de « timeout » : tuer celui-ci seul le laisserait tourner.
            process.descendants().forEach(ProcessHandle::destroyForcibly);
            process.destroyForcibly();
            process.waitFor(5, TimeUnit.SECONDS);
            lecteur.join(1000);
        }
    }

    private static List<String> copie(List<String> lignes) {
        synchronized (lignes) {
            return List.copyOf(lignes);
        }
    }

    private static void prefixe(List<String> commande, String outil, String... arguments) {
        if (Files.isExecutable(Path.of(outil))) {
            commande.add(outil);
            commande.addAll(List.of(arguments));
        }
    }

    private static String nomDeLaMachine() {
        try {
            return " " + InetAddress.getLocalHost().getHostName();
        } catch (IOException e) {
            return "";
        }
    }

    /** Un port libre de cette machine, pour l'adresse locale de l'essai. */
    static int portLibre() throws IOException {
        try (ServerSocket libre = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            return libre.getLocalPort();
        }
    }

    /** Efface un dossier et ce qu'il contient. */
    static void effacer(Path dossier) throws IOException {
        if (Files.notExists(dossier)) {
            return;
        }
        try (Stream<Path> tout = Files.walk(dossier)) {
            for (Path p : tout.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(p);
            }
        }
    }

    /** Copie un dossier de réglages dans l'essai ; rien s'il n'existe pas. */
    static void copier(Path source, Path cible) throws IOException {
        if (!Files.isDirectory(source)) {
            return;
        }
        try (Stream<Path> tout = Files.walk(source)) {
            for (Path p : tout.toList()) {
                Path vers = cible.resolve(source.relativize(p).toString());
                if (Files.isDirectory(p)) {
                    Files.createDirectories(vers);
                } else {
                    Files.createDirectories(vers.getParent());
                    Files.copy(p, vers);
                }
            }
        }
    }
}
