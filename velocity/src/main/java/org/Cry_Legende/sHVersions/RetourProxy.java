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
 * Premier démarrage du proxy après une mise à jour : tous les plugins du démarrage d'avant doivent s'être chargés. Un plugin retiré ou
 * remplacé depuis ce démarrage ne compte pas, la mise à jour n'y est pour rien.
 */
final class RetourProxy {

    /** Démarrages qu'une nouvelle version peut commencer sans jamais tenir : au-delà, elle fait planter le proxy en boucle. */
    static final int DEMARRAGES = 3;
    private static final String PLUGINS = "attente.plugins";

    private final Precedents precedents;
    private final Memoire memoire;
    /** Plugins chargés par ce démarrage et empreinte de leur jar à ce moment-là. */
    private final Map<String, String> charges = new TreeMap<>();

    RetourProxy(Precedents precedents, Memoire memoire) {
        this.precedents = precedents;
        this.memoire = memoire;
    }

    /** Dès que le proxy a démarré : les jars des plugins qu'il a chargés. Un jar peut être remplacé sur le disque avant la prochaine pose. */
    void demarrer(Map<String, Path> plugins) {
        plugins.forEach((id, jar) -> charges.put(id.toLowerCase(Locale.ROOT), empreinte(jar)));
    }

    /** Juste après une pose : ce que le proxy en marche a chargé, que le prochain démarrage devra charger aussi. */
    void noter() {
        memoire.retenir(PLUGINS, String.join(" ", charges.entrySet().stream().map(e -> e.getKey() + "=" + e.getValue()).toList()));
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
     * Plugins notés à la pose qui ne se sont pas chargés, alors que leur jar est toujours celui du démarrage d'avant.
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
        Map<String, String> presents = null;
        for (String note : notes.split(" ")) {
            int egal = note.lastIndexOf('=');
            String id = note.substring(0, Math.max(0, egal));
            if (egal < 0 || charge.test(id)) {
                continue;
            }
            if (presents == null) {
                presents = presents(plugins);
            }
            if (note.substring(egal + 1).equals(presents.get(id))) {
                manquants.add(id);
            }
        }
        return manquants;
    }

    private static Map<String, String> presents(Path plugins) throws IOException {
        Map<String, String> presents = new HashMap<>();
        try (Stream<Path> liste = Files.list(plugins)) {
            for (Path jar : liste.filter(f -> f.getFileName().toString().endsWith(".jar")).toList()) {
                Jars.Identite i = Jars.identite(jar);
                if (i != null) {
                    presents.put(i.nom().toLowerCase(Locale.ROOT), empreinte(jar));
                }
            }
        }
        return presents;
    }

    /** Début de l'empreinte du jar ; « ? » s'il est illisible. */
    private static String empreinte(Path jar) {
        try {
            return Jars.sha256(jar).substring(0, 16);
        } catch (IOException e) {
            return "?";
        }
    }
}
