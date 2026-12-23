package org.Cry_Legende.sHVersions;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.stream.Stream;

/**
 * Premier démarrage du proxy après une mise à jour : tous les plugins d'avant doivent s'être chargés. Un plugin retiré ou remplacé
 * entre-temps ne compte pas, la mise à jour n'y est pour rien.
 */
final class RetourProxy {

    /** Démarrages qu'une nouvelle version peut commencer sans jamais tenir : au-delà, elle fait planter le proxy en boucle. */
    static final int DEMARRAGES = 3;
    private static final String PLUGINS = "attente.plugins";

    private final Precedents precedents;
    private final Memoire memoire;

    RetourProxy(Precedents precedents, Memoire memoire) {
        this.precedents = precedents;
        this.memoire = memoire;
    }

    /** Juste après une pose : les plugins chargés et la taille de leur jar. */
    void noter(Map<String, Path> charges) {
        Map<String, Long> tailles = new TreeMap<>();
        charges.forEach((id, jar) -> {
            long taille = taille(jar);
            if (taille >= 0) {
                tailles.put(id.toLowerCase(Locale.ROOT), taille);
            }
        });
        memoire.retenir(PLUGINS, String.join(" ", tailles.entrySet().stream().map(e -> e.getKey() + "=" + e.getValue()).toList()));
    }

    /** Au chargement du plugin, avant que le proxy ouvre : les mises à jour en service depuis ce démarrage, comptées. */
    List<Precedents.Attente> commencer() {
        List<Precedents.Attente> attentes = new ArrayList<>();
        for (Precedents.Attente a : precedents.attentes(MiseAJour.VELOCITY, MajFloodgate.FLOODGATE)) {
            if (Precedents.enPlace(a)) {
                attentes.add(precedents.compter(a));
            } else {
                // Le jar a été changé à la main : il n'y a plus rien à valider
                precedents.oublier(a.nom());
            }
        }
        return attentes;
    }

    /**
     * Plugins notés à la pose qui ne se sont pas chargés, alors que leur jar est toujours là et n'a pas changé.
     *
     * @param charge le plugin de cet identifiant est chargé
     * @param plugins dossier plugins du proxy
     */
    Set<String> manquants(Predicate<String> charge, Path plugins) throws IOException {
        Set<String> manquants = new TreeSet<>();
        String notes = memoire.lire(PLUGINS);
        if (notes == null || notes.isBlank()) {
            return manquants;
        }
        Map<String, Long> presents = null;
        for (String note : notes.split(" ")) {
            int egal = note.lastIndexOf('=');
            String id = note.substring(0, Math.max(0, egal));
            if (egal < 0 || charge.test(id)) {
                continue;
            }
            if (presents == null) {
                presents = presents(plugins);
            }
            if (note.substring(egal + 1).equals(String.valueOf(presents.get(id)))) {
                manquants.add(id);
            }
        }
        return manquants;
    }

    private static Map<String, Long> presents(Path plugins) throws IOException {
        Map<String, Long> presents = new HashMap<>();
        try (Stream<Path> liste = Files.list(plugins)) {
            for (Path jar : liste.filter(f -> f.getFileName().toString().endsWith(".jar")).toList()) {
                Jars.Identite i = Jars.identite(jar);
                if (i != null) {
                    presents.put(i.nom().toLowerCase(Locale.ROOT), taille(jar));
                }
            }
        }
        return presents;
    }

    private static long taille(Path jar) {
        try {
            return Files.size(jar);
        } catch (IOException e) {
            return -1;
        }
    }
}
