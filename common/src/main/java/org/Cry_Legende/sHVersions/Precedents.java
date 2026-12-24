package org.Cry_Legende.sHVersions;

import org.Cry_Legende.socle.FichierYaml;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * La version d'avant de chaque jar mis à jour, gardée jusqu'à ce que la nouvelle ait tenu un vrai démarrage. Les jars sont dans le dossier
 * precedent/ du plugin, ce qu'il faut savoir d'eux dans etat.yml : ce que lit aussi le serveur qui surveille le proxy.
 */
final class Precedents {

    private static final String ATTENTE = "attente.";
    private static final String REFUSEES = "refusees.";
    /** Versions refusées gardées par jar : les plus vieilles n'existent plus chez l'éditeur. */
    private static final int MEMOIRE = 40;

    /**
     * Un jar posé dont la nouvelle version n'a pas encore tenu un vrai démarrage.
     *
     * @param nom        ce qui a été mis à jour (Velocity, floodgate, ViaVersion...)
     * @param cible      jar en place
     * @param version    nouvelle version
     * @param sha        son empreinte
     * @param avant      version gardée
     * @param demarrages démarrages commencés avec la nouvelle version
     * @param pose       quand la nouvelle version a été posée ; {@link Instant#MAX} si c'est illisible : ce qui tourne passe pour plus ancien
     */
    record Attente(String nom, Path cible, String version, String sha, String avant, int demarrages, Instant pose) {
    }

    private final Path dossier;
    private final Memoire memoire;

    /** @param dossierDuPlugin dossier du plugin qui pose les mises à jour */
    Precedents(Path dossierDuPlugin, Memoire memoire) {
        this.dossier = dossierDuPlugin.resolve("precedent");
        this.memoire = memoire;
    }

    /** Jar gardé de la version d'avant. */
    Path jar(String nom) {
        return dossier.resolve(nom + ".jar");
    }

    /**
     * Garde le jar en place avant qu'il soit remplacé. Si une mise à jour attend déjà son premier démarrage, le jar gardé est le bon : celui
     * qui est en place ou dans update n'a encore rien prouvé.
     */
    void garder(String nom, Path enPlace) throws IOException {
        if (attente(nom) == null) {
            Pose.poser(enPlace, jar(nom), enPlace);
            FichierYaml.commeLeDossier(dossier);
        }
    }

    /**
     * Une nouvelle version vient d'être posée.
     *
     * @param cible   jar en place (ou qui le sera au prochain démarrage)
     * @param nouveau son contenu
     * @param avant   version gardée ; sans effet si une mise à jour attendait déjà
     */
    void attendre(String nom, Path cible, String version, Path nouveau, String avant) throws IOException {
        String gardee = attente(nom) == null ? avant : attente(nom).avant();
        memoire.retenir(ATTENTE + nom + ".cible", cible.toAbsolutePath().normalize().toString());
        memoire.retenir(ATTENTE + nom + ".sha", Jars.sha256(nouveau));
        memoire.retenir(ATTENTE + nom + ".avant", gardee);
        memoire.retenir(ATTENTE + nom + ".demarrages", "0");
        memoire.retenir(ATTENTE + nom + ".pose", Instant.now().toString());
        // En dernier : c'est cette clé qui dit qu'une version attend
        memoire.retenir(ATTENTE + nom, version);
    }

    Attente attente(String nom) {
        String version = memoire.lire(ATTENTE + nom);
        String cible = memoire.lire(ATTENTE + nom + ".cible");
        if (version == null || cible == null || !Files.isRegularFile(jar(nom))) {
            return null;
        }
        String n = memoire.lire(ATTENTE + nom + ".demarrages");
        return new Attente(nom, Path.of(cible), version, String.valueOf(memoire.lire(ATTENTE + nom + ".sha")),
            String.valueOf(memoire.lire(ATTENTE + nom + ".avant")), n != null && n.matches("\\d{1,6}") ? Integer.parseInt(n) : 0,
            date(memoire.lire(ATTENTE + nom + ".pose")));
    }

    private static Instant date(String texte) {
        try {
            return texte == null ? Instant.MAX : Instant.parse(texte);
        } catch (DateTimeParseException e) {
            return Instant.MAX;
        }
    }

    List<Attente> attentes(String... noms) {
        List<Attente> liste = new ArrayList<>();
        for (String nom : noms) {
            Attente a = attente(nom);
            if (a != null) {
                liste.add(a);
            }
        }
        return liste;
    }

    /** La nouvelle version est celle du jar en place. */
    static boolean enPlace(Attente a) {
        try {
            return Files.isRegularFile(a.cible()) && Jars.sha256(a.cible()).equals(a.sha());
        } catch (IOException e) {
            return false;
        }
    }

    /** Un démarrage commence avec la nouvelle version. */
    Attente compter(Attente a) {
        memoire.retenir(ATTENTE + a.nom() + ".demarrages", String.valueOf(a.demarrages() + 1));
        return attente(a.nom());
    }

    /** Remet la version d'avant à cet endroit et écarte la nouvelle pour de bon. */
    void remettre(Attente a, Path destination) throws IOException {
        Pose.poser(jar(a.nom()), destination, a.cible());
        refuser(a.nom(), a.version());
        oublier(a.nom());
    }

    /** La nouvelle version a tenu (ou l'ancienne est revenue) : plus rien à garder. */
    void oublier(String nom) {
        for (String cle : List.of("", ".cible", ".sha", ".avant", ".demarrages", ".pose")) {
            memoire.oublier(ATTENTE + nom + cle);
        }
        try {
            Files.deleteIfExists(jar(nom));
            Files.deleteIfExists(dossier);
        } catch (IOException e) {
            // Le dossier garde encore une autre version, ou le fichier sera remplacé à la prochaine pose
        }
    }

    // ------------------------------------------------------------------ versions refusées

    boolean refusee(String nom, String version) {
        return refusees(nom).contains(version);
    }

    private Set<String> refusees(String nom) {
        String v = memoire.lire(REFUSEES + nom);
        return v == null ? Set.of() : Set.of(v.split(" \\| "));
    }

    void refuser(String nom, String version) {
        String v = memoire.lire(REFUSEES + nom);
        List<String> toutes = new ArrayList<>(v == null ? List.of() : List.of(v.split(" \\| ")));
        if (!toutes.contains(version)) {
            toutes.add(version);
            memoire.retenir(REFUSEES + nom, String.join(" | ", toutes.subList(Math.max(0, toutes.size() - MEMOIRE), toutes.size())));
        }
    }
}
