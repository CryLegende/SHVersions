package org.Cry_Legende.sHVersions;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

/**
 * Paires de ViaVersion et de ViaBackwards qui peuvent être posées, de la meilleure à la moins bonne. ViaVersion passe
 * d'abord : c'est lui qui ouvre le serveur à une nouvelle version de Minecraft. ViaBackwards sort après lui, et ses
 * versions de développement ont leur propre numérotation : la paire prend le plus récent dont le numéro ne dépasse pas
 * celui du ViaVersion. Qu'ils marchent ensemble se vérifie ensuite dans les jars ({@link Liens}).
 */
final class ChoixVia {

    private ChoixVia() {
    }

    /**
     * @param cible          version de ViaVersion après la pose
     * @param cibleBackwards version de ViaBackwards après la pose, {@code null} s'il n'est pas installé
     * @param viaVersion     ViaVersion à remplacer
     * @param viaBackwards   ViaBackwards à remplacer
     */
    record Choix(String cible, String cibleBackwards, boolean viaVersion, boolean viaBackwards) {

        /** Nom de la paire dans etat.yml. */
        String paire() {
            return cible + " + " + (cibleBackwards == null ? "-" : cibleBackwards);
        }
    }

    /**
     * Paires plus récentes que ce qui est en place (jamais de retour en arrière).
     *
     * @param sortiesViaVersion    sorties de ViaVersion des canaux suivis
     * @param sortiesViaBackwards  sorties de ViaBackwards des canaux suivis (ignorées quand il n'est pas installé)
     * @param enPlaceViaVersion    version de ViaVersion qui sera en service au prochain démarrage
     * @param enPlaceViaBackwards  idem pour ViaBackwards, {@code null} s'il n'est pas installé
     * @param refusees             paires qui ont déjà échoué
     */
    static List<Choix> candidats(List<Hangar.Sortie> sortiesViaVersion, List<Hangar.Sortie> sortiesViaBackwards,
                                 String enPlaceViaVersion, String enPlaceViaBackwards, Set<String> refusees) {
        List<Choix> choix = new ArrayList<>();
        List<String> versions = new ArrayList<>(Hangar.numeros(sortiesViaVersion));
        if (!versions.contains(enPlaceViaVersion)) {
            versions.add(enPlaceViaVersion);
        }
        versions.removeIf(v -> Versions.ORDRE.compare(v, enPlaceViaVersion) < 0);
        versions.sort(Versions.ORDRE.reversed());
        for (String v : versions) {
            boolean change = Versions.ORDRE.compare(v, enPlaceViaVersion) > 0;
            if (enPlaceViaBackwards == null) {
                ajouter(choix, new Choix(v, null, change, false), refusees);
                continue;
            }
            List<String> backwards = new ArrayList<>(Hangar.numeros(sortiesViaBackwards));
            backwards.removeIf(b -> Versions.ORDRE.compare(b, enPlaceViaBackwards) <= 0
                || Versions.ORDRE.compare(Versions.nombres(b), Versions.nombres(v)) > 0);
            if (!backwards.isEmpty()) {
                ajouter(choix, new Choix(v, backwards.stream().max(Versions.ORDRE).orElseThrow(), change, true), refusees);
            }
            // Le ViaBackwards en place peut suffire quand le nouveau ne va pas avec ce ViaVersion
            ajouter(choix, new Choix(v, enPlaceViaBackwards, change, false), refusees);
        }
        return choix;
    }

    private static void ajouter(List<Choix> liste, Choix c, Set<String> refusees) {
        if ((c.viaVersion() || c.viaBackwards()) && !refusees.contains(c.paire())) {
            liste.add(c);
        }
    }

    /**
     * Paire de secours quand celle en place ne démarre pas : la dernière sortie publiée que les deux ont sous le même
     * numéro, même plus ancienne que celle en place. {@code null} s'il n'y en a pas d'autre.
     */
    static Choix secours(List<Hangar.Sortie> sortiesViaVersion, List<Hangar.Sortie> sortiesViaBackwards,
                         String enPlaceViaVersion, String enPlaceViaBackwards, Set<String> refusees) {
        Set<String> communes = Hangar.numeros(Hangar.publiees(sortiesViaVersion));
        if (enPlaceViaBackwards != null) {
            communes.retainAll(Hangar.numeros(Hangar.publiees(sortiesViaBackwards)));
        }
        return communes.stream().sorted(Comparator.comparing(v -> v, Versions.ORDRE.reversed()))
            .map(v -> new Choix(v, enPlaceViaBackwards == null ? null : v, !v.equals(enPlaceViaVersion),
                enPlaceViaBackwards != null && !v.equals(enPlaceViaBackwards)))
            .filter(c -> (c.viaVersion() || c.viaBackwards()) && !refusees.contains(c.paire()))
            .findFirst().orElse(null);
    }
}
