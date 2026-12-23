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
 */
final class GardeProxy {

    /** Le proxy et les plugins qu'il met à jour (noms de {@link Precedents}). */
    private static final String[] SUIVIS = {"Velocity", "floodgate"};
    private static final String CONFIG = "velocity.toml";
    private static final Pattern ADRESSE = Pattern.compile("(?m)^\\s*bind\\s*=\\s*\"([^\"]*):(\\d+)\"");

    /** Accès à la machine, remplacé dans les tests. */
    interface Machine {
        boolean repond(InetSocketAddress adresse);

        /** Arrête un proxy encore en vie qui n'a jamais ouvert son port. */
        void arreterBloque(Path dossier, Instant lanceAvant) throws InterruptedException;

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
        if (adresse == null || machine.repond(adresse)) {
            fermeDepuis = null;
            return null;
        }
        // Relire un jar de 40 Mo n'a d'intérêt que si le proxy ne répond plus
        attentes = attentes.stream().filter(Precedents::enPlace).toList();
        if (attentes.isEmpty()) {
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
        machine.arreterBloque(proxy, maintenant);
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
        public void arreterBloque(Path dossier, Instant lanceAvant) throws InterruptedException {
            List<ProcessHandle> bloques = ProcessHandle.allProcesses().filter(p -> estJavaDans(p, dossier)
                && p.info().startInstant().map(lanceAvant::isAfter).orElse(false)).toList();
            // Un proxy qui plante en boucle finit tout seul : seul celui qui reste là est arrêté
            for (int i = 0; i < 15 && bloques.stream().anyMatch(ProcessHandle::isAlive); i++) {
                TimeUnit.SECONDS.sleep(1);
            }
            for (ProcessHandle p : bloques) {
                p.destroy();
                for (int i = 0; i < 10 && p.isAlive(); i++) {
                    TimeUnit.SECONDS.sleep(1);
                }
                p.destroyForcibly();
            }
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
