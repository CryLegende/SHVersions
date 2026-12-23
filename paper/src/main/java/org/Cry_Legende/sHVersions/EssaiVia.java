package org.Cry_Legende.sHVersions;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalTime;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.IntFunction;

/**
 * Essaie une paire de ViaVersion et de ViaBackwards avant de la poser : un petit serveur jetable, fait du même jar que celui-ci, démarre
 * avec ces deux plugins et leurs vrais réglages, puis on lui demande quelles versions de Minecraft il accepte, comme le ferait la liste des
 * serveurs d'un joueur. Il doit accepter au moins celles d'aujourd'hui.
 */
final class EssaiVia implements MajVia.Essayeur {

    /** Versions de Minecraft acceptées en ce moment par ce serveur. */
    interface Acceptees {
        Set<Integer> lire() throws IOException;
    }

    private static final int SONDE_MS = 5000;

    private final Path plugins;
    private final Path travail;
    private final Path jarDuServeur;
    private final Path depot;
    private final Reglages.Essai reglages;
    private final Acceptees acceptees;
    private final IntFunction<String> nomDeVersion;
    /** ViaVersion en place, déjà passé avec succès par le même essai. */
    private Path temoin;

    /**
     * @param jarDuServeur jar que lance ce serveur
     * @param depot        dossier où ce jar a déjà rangé ses bibliothèques : l'essai s'en sert sans rien télécharger
     * @param nomDeVersion nom d'une version de Minecraft d'après son numéro de protocole
     */
    EssaiVia(Path plugins, Path travail, Path jarDuServeur, Path depot, Reglages.Essai reglages, Acceptees acceptees,
             IntFunction<String> nomDeVersion) {
        this.plugins = plugins;
        this.travail = travail;
        this.jarDuServeur = jarDuServeur;
        this.depot = depot;
        this.reglages = reglages;
        this.acceptees = acceptees;
        this.nomDeVersion = nomDeVersion;
    }

    @Override
    public boolean permis(LocalTime heure) {
        return dans(heure, reglages.debut(), reglages.fin());
    }

    /** La plage peut passer minuit ; deux heures égales : toute la journée. */
    static boolean dans(LocalTime heure, LocalTime debut, LocalTime fin) {
        if (debut.equals(fin)) {
            return true;
        }
        return debut.isBefore(fin) ? !heure.isBefore(debut) && heure.isBefore(fin) : !heure.isBefore(debut) || heure.isBefore(fin);
    }

    @Override
    public String essayer(Path via, Path backwards, Path viaEnPlace, Path backwardsEnPlace) throws IOException, InterruptedException {
        Set<Integer> attendues = acceptees.lire();
        String erreur = demarrer(via, backwards, attendues);
        if (erreur == null) {
            return null;
        }
        // La paire en place passe-t-elle le même essai ? Demandé une seule fois : elle ne change pas d'un essai à l'autre.
        if (!viaEnPlace.equals(temoin)) {
            String reference = demarrer(viaEnPlace, backwardsEnPlace, attendues);
            if (reference != null) {
                throw new Essai.ImpossibleException(reference);
            }
            temoin = viaEnPlace;
        }
        return erreur;
    }

    private String demarrer(Path via, Path backwards, Set<Integer> attendues) throws IOException, InterruptedException {
        Path dossier = travail.resolve("essai");
        Essai.effacer(dossier);
        int port = reglages.port() > 0 ? reglages.port() : Essai.portLibre();
        preparer(dossier, port, via, backwards);
        Sonde.Reponse[] reponse = {null};
        try {
            Essai.Resultat r = Essai.lancer(dossier,
                List.of("-Xms256M", "-Xmx" + reglages.memoireMo() + "M", "-XX:+UseSerialGC", "-XX:TieredStopAtLevel=1", "-DbundlerRepoDir=" + depot),
                List.of("-jar", jarDuServeur.toString(), "--nogui"), reglages.dureeSecondes(), reglages.coeurs(), "stop",
                () -> reponse[0] = Sonde.interroger(new InetSocketAddress(InetAddress.getLoopbackAddress(), port),
                    attendues.stream().max(Integer::compare).orElse(0), SONDE_MS));
            return r.pret() ? juger(reponse[0], attendues) : r.raison();
        } catch (Essai.ImpossibleException e) {
            throw e;
        } catch (IOException e) {
            return "démarré, mais il ne répond pas à la liste des serveurs (" + e.getMessage() + ")";
        } finally {
            Essai.effacer(dossier);
        }
    }

    /** Ce serveur accepte-t-il encore toutes les versions d'aujourd'hui ? */
    private String juger(Sonde.Reponse reponse, Set<Integer> attendues) {
        if (!reponse.liste() && attendues.size() > 1) {
            return "ViaVersion n'a pas démarré";
        }
        Set<Integer> perdues = perdues(attendues, reponse.acceptes());
        return perdues.isEmpty() ? null : "le serveur n'accepterait plus Minecraft " + noms(perdues, nomDeVersion);
    }

    static Set<Integer> perdues(Set<Integer> avant, Set<Integer> maintenant) {
        Set<Integer> perdues = new TreeSet<>(avant);
        perdues.removeAll(maintenant);
        return perdues;
    }

    /** « 1.19.4, 1.20.1 » */
    static String noms(Collection<Integer> protocoles, IntFunction<String> nom) {
        return String.join(", ", new TreeSet<>(protocoles).stream().map(nom::apply).toList());
    }

    /** Un serveur vide et privé : adresse locale, monde plat, seulement Via et ses réglages. */
    private void preparer(Path dossier, int port, Path via, Path backwards) throws IOException {
        Path essais = Files.createDirectories(dossier.resolve("plugins"));
        Files.copy(via, essais.resolve("ViaVersion.jar"));
        Essai.copier(plugins.resolve(MajVia.VIA_VERSION), essais.resolve(MajVia.VIA_VERSION));
        if (backwards != null) {
            Files.copy(backwards, essais.resolve("ViaBackwards.jar"));
            Essai.copier(plugins.resolve(MajVia.VIA_BACKWARDS), essais.resolve(MajVia.VIA_BACKWARDS));
        }
        ecrire(dossier, "eula.txt", "eula=true\n");
        ecrire(dossier, "plugins/bStats/config.yml", "enabled: false\n");
        ecrire(dossier, "bukkit.yml", "settings:\n  allow-end: false\n");
        ecrire(dossier, "server.properties", """
            server-ip=127.0.0.1
            server-port=%d
            online-mode=false
            white-list=true
            max-players=1
            level-name=essai
            level-type=minecraft\\:flat
            generate-structures=false
            view-distance=2
            simulation-distance=2
            """.formatted(port));
    }

    private static void ecrire(Path dossier, String nom, String texte) throws IOException {
        Path fichier = dossier.resolve(nom);
        Files.createDirectories(fichier.getParent());
        Files.writeString(fichier, texte, StandardCharsets.UTF_8);
    }
}
