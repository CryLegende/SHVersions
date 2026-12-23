package org.Cry_Legende.sHVersions;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Surveille le proxy depuis un serveur de jeu : quand un Velocity tout neuf ne démarre pas, aucun plugin du proxy ne tourne pour le réparer.
 * Tant qu'une mise à jour du proxy attend son premier vrai démarrage, ce serveur regarde si le port du proxy répond. Fermé trop longtemps,
 * il remet le jar d'avant : la boucle qui relance le proxy le prend aussitôt. Le reste du temps, il ne fait que lire un petit fichier.
 * Un port fermé n'accuse la mise à jour que si elle tourne : un proxy lancé avant elle, ou qui a déjà répondu, n'est jamais touché.
 */
final class GardeProxy {

    /** Le proxy et les plugins qu'il met à jour (noms de {@link Precedents}). */
    private static final String[] SUIVIS = {"Velocity", "floodgate"};
    private static final String CONFIG = "velocity.toml";
    private static final Pattern ADRESSE = Pattern.compile("(?m)^\\s*bind\\s*=\\s*\"([^\"]*):(\\d+)\"");

    /**
     * Un proxy en vie, lancé depuis le dossier surveillé.
     *
     * @param depart heure de son lancement ; {@link Instant#MIN} si elle est illisible : dans le doute, il passe pour un ancien
     */
    record EnVie(long pid, Instant depart) {
    }

    /** Accès à la machine, remplacé dans les tests. */
    interface Machine {
        boolean repond(InetSocketAddress adresse);

        List<EnVie> proxys(Path dossier);

        /** Arrête ce proxy s'il ne finit pas tout seul. */
        void arreter(EnVie bloque) throws InterruptedException;

        void attendre(Duration duree) throws InterruptedException;
    }

    /**
     * Une version d'avant vient d'être remise.
     *
     * @param remises   mises à jour annulées
     * @param fermeture temps pendant lequel le proxy ne répondait plus
     * @param repond    il répond de nouveau
     */
    record Constat(List<Precedents.Attente> remises, Duration fermeture, boolean repond) {
    }

    private final Path proxy;
    private final Duration delai;
    private final Machine machine;
    private final Clock horloge;
    private Instant fermeDepuis;
    /** Dernière fois où le proxy a répondu pendant qu'une mise à jour attendait. */
    private Instant ouvertA = Instant.MIN;

    GardeProxy(Path proxy, Duration delai, Machine machine, Clock horloge) {
        this.proxy = proxy;
        this.delai = delai;
        this.machine = machine;
        this.horloge = horloge;
    }

    /** Le dossier surveillé est bien celui d'un proxy Velocity. */
    boolean trouve() {
        return Files.isRegularFile(proxy.resolve(CONFIG));
    }

    /** Un passage. Rend ce qui a été remis, ou {@code null} : rien n'attend, ou le proxy répond. */
    Constat passer() throws IOException, InterruptedException {
        Path dossier = proxy.resolve("plugins").resolve("shversions");
        Precedents precedents = new Precedents(dossier, new Memoire(dossier.resolve("etat.yml")));
        List<Precedents.Attente> attentes = precedents.attentes(SUIVIS);
        InetSocketAddress adresse = attentes.isEmpty() ? null : adresse(Files.readString(proxy.resolve(CONFIG), StandardCharsets.UTF_8));
        if (adresse == null) {
            fermeDepuis = null;
            return null;
        }
        if (machine.repond(adresse)) {
            fermeDepuis = null;
            ouvertA = horloge.instant();
            return null;
        }
        // Relire un jar de 40 Mo n'a d'intérêt que si le proxy ne répond plus
        attentes = attentes.stream().filter(Precedents::enPlace).toList();
        if (attentes.isEmpty()) {
            return null;
        }
        // Un proxy lancé avant la pose tourne avec l'ancien jar, un proxy qui a déjà répondu a bien démarré : son port fermé (attaque, file
        // pleine, arrêt en cours) n'a rien à voir avec la mise à jour. Le compte commence quand il n'y en a plus.
        Instant limite = attentes.stream().map(Precedents.Attente::pose).reduce(ouvertA, (a, b) -> a.isAfter(b) ? a : b);
        if (machine.proxys(proxy).stream().anyMatch(p -> !p.depart().isAfter(limite))) {
            fermeDepuis = null;
            return null;
        }
        Instant maintenant = horloge.instant();
        if (fermeDepuis == null) {
            fermeDepuis = maintenant;
        }
        if (Duration.between(fermeDepuis, maintenant).compareTo(delai) < 0) {
            return null;
        }
        List<Precedents.Attente> remises = new ArrayList<>();
        for (Precedents.Attente a : attentes) {
            precedents.remettre(a, a.cible());
            remises.add(a);
        }
        // Seulement ceux lancés avec le nouveau jar : un proxy lancé depuis qu'il est retiré tourne déjà avec l'ancien
        Instant remis = horloge.instant();
        for (EnVie p : machine.proxys(proxy)) {
            if (p.depart().isAfter(limite) && p.depart().isBefore(remis)) {
                machine.arreter(p);
            }
        }
        boolean repond = machine.repond(adresse);
        for (int i = 0; !repond && i < 45; i++) {
            machine.attendre(Duration.ofSeconds(2));
            repond = machine.repond(adresse);
        }
        Constat constat = new Constat(List.copyOf(remises), Duration.between(fermeDepuis, horloge.instant()), repond);
        fermeDepuis = null;
        return constat;
    }

    /** Adresse où joindre le proxy depuis cette machine, d'après son velocity.toml ; {@code null} si elle n'y est pas. */
    static InetSocketAddress adresse(String velocityToml) {
        Matcher m = ADRESSE.matcher(velocityToml);
        if (!m.find()) {
            return null;
        }
        String hote = m.group(1);
        boolean partout = hote.isEmpty() || hote.equals("0.0.0.0") || hote.equals("[::]") || hote.equals("*");
        return new InetSocketAddress(partout ? "127.0.0.1" : hote, Integer.parseInt(m.group(2)));
    }

    /** La vraie machine. */
    static final class Reelle implements Machine {

        @Override
        public boolean repond(InetSocketAddress adresse) {
            try (Socket socket = new Socket()) {
                socket.connect(adresse, 3000);
                return true;
            } catch (IOException e) {
                return false;
            }
        }

        @Override
        public List<EnVie> proxys(Path dossier) {
            return ProcessHandle.allProcesses().filter(p -> estJavaDans(p, dossier)).map(p -> new EnVie(p.pid(), depart(p))).toList();
        }

        @Override
        public void arreter(EnVie bloque) throws InterruptedException {
            // Le numéro d'un processus fini peut resservir : l'heure de lancement dit si c'est toujours lui
            ProcessHandle p = ProcessHandle.of(bloque.pid()).filter(h -> depart(h).equals(bloque.depart())).orElse(null);
            // Un proxy qui plante en boucle finit tout seul : seul celui qui reste là est arrêté
            for (int i = 0; p != null && i < 15 && p.isAlive(); i++) {
                TimeUnit.SECONDS.sleep(1);
            }
            if (p == null || !p.isAlive()) {
                return;
            }
            p.destroy();
            for (int i = 0; i < 10 && p.isAlive(); i++) {
                TimeUnit.SECONDS.sleep(1);
            }
            p.destroyForcibly();
        }

        private static Instant depart(ProcessHandle p) {
            return p.info().startInstant().orElse(Instant.MIN);
        }

        private static boolean estJavaDans(ProcessHandle p, Path dossier) {
            try {
                return p.pid() != ProcessHandle.current().pid() && p.info().command().map(c -> c.endsWith("/java")).orElse(false)
                    && Files.readSymbolicLink(Path.of("/proc", String.valueOf(p.pid()), "cwd")).equals(dossier.toRealPath());
            } catch (IOException | UnsupportedOperationException e) {
                return false;
            }
        }

        @Override
        public void attendre(Duration duree) throws InterruptedException {
            Thread.sleep(duree);
        }
    }
}
