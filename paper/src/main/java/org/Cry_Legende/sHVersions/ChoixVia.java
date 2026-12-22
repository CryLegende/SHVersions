package org.Cry_Legende.sHVersions;

import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * Choix de la sortie de ViaVersion et de ViaBackwards à poser. Les deux plugins sortent ensemble sous le même
 * numéro : on prend la plus récente sortie que les deux ont, jamais un ViaBackwards plus récent que le ViaVersion
 * en place, jamais un numéro plus ancien que celui déjà là.
 */
final class ChoixVia {

    private ChoixVia() {
    }

    /**
     * @param cible       numéro à poser, {@code null} quand rien n'est à poser
     * @param viaVersion  ViaVersion à remplacer
     * @param viaBackwards ViaBackwards à remplacer
     * @param raison      pourquoi rien n'est posé (vide quand quelque chose l'est)
     */
    record Choix(String cible, boolean viaVersion, boolean viaBackwards, String raison) {

        boolean aPoser() {
            return viaVersion || viaBackwards;
        }

        static Choix rien(String raison) {
            return new Choix(null, false, false, raison);
        }
    }

    /**
     * @param sortiesViaVersion    versions publiées de ViaVersion
     * @param sortiesViaBackwards  versions publiées de ViaBackwards (ignorées quand il n'est pas installé)
     * @param enPlaceViaVersion    version de ViaVersion en place (la plus récente du dossier plugins et de update),
     *                             {@code null} s'il n'est pas installé
     * @param enPlaceViaBackwards  idem pour ViaBackwards
     */
    static Choix choisir(List<Hangar.Sortie> sortiesViaVersion, List<Hangar.Sortie> sortiesViaBackwards,
                         String enPlaceViaVersion, String enPlaceViaBackwards) {
        if (enPlaceViaVersion == null) {
            return Choix.rien("ViaVersion n'est pas installé");
        }
        Set<String> versions = new TreeSet<>(Versions.ORDRE.reversed());
        versions.addAll(Hangar.numeros(Hangar.publiees(sortiesViaVersion)));
        boolean avecBackwards = enPlaceViaBackwards != null;
        if (avecBackwards) {
            versions.retainAll(Hangar.numeros(Hangar.publiees(sortiesViaBackwards)));
        }
        if (versions.isEmpty()) {
            return Choix.rien(avecBackwards ? "aucune version publiée commune à ViaVersion et ViaBackwards"
                : "aucune version publiée de ViaVersion");
        }
        String cible = versions.iterator().next();
        boolean viaVersion = Versions.ORDRE.compare(cible, enPlaceViaVersion) > 0;
        boolean viaBackwards = avecBackwards && Versions.ORDRE.compare(cible, enPlaceViaBackwards) > 0;
        if (!viaVersion && !viaBackwards) {
            return Choix.rien("déjà à jour (dernière sortie commune : " + cible + ")");
        }
        String apresVersion = viaVersion ? cible : enPlaceViaVersion;
        String apresBackwards = viaBackwards ? cible : enPlaceViaBackwards;
        if (avecBackwards && Versions.ORDRE.compare(apresBackwards, apresVersion) > 0) {
            return Choix.rien("ViaBackwards " + apresBackwards + " serait plus récent que ViaVersion " + apresVersion);
        }
        return new Choix(cible, viaVersion, viaBackwards, "");
    }
}
