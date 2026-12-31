package org.Cry_Legende.sHVersions;

import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SortedSet;
import java.util.TreeSet;
import java.util.function.IntFunction;

/**
 * Versions de Minecraft acceptées par le réseau : celles du proxy, réduites à celles que chaque serveur interrogé
 * accepte aussi.
 *
 * @param protocoles numéros de protocole acceptés, triés
 * @param min        nom de la plus ancienne version acceptée (1.19.4)
 * @param max        nom de la plus récente version acceptée (26.4)
 * @param serveurs   serveurs dont la réponse a servi au calcul
 */
record Plage(SortedSet<Integer> protocoles, String min, String max, List<String> serveurs) {

    /**
     * @param proxy    protocoles que le proxy sait parler
     * @param reponses protocoles acceptés par chaque serveur qui a répondu
     * @param nomMin   nom à afficher pour le plus petit protocole
     * @param nomMax   nom à afficher pour le plus grand protocole
     * @return la plage, ou {@code null} quand aucun serveur n'a encore répondu ou qu'aucune version n'est commune
     */
    static Plage calculer(Collection<Integer> proxy, Map<String, Set<Integer>> reponses, IntFunction<String> nomMin,
                          IntFunction<String> nomMax) {
        if (reponses.isEmpty()) {
            return null;
        }
        TreeSet<Integer> communs = new TreeSet<>(proxy);
        reponses.values().forEach(communs::retainAll);
        if (communs.isEmpty()) {
            return null;
        }
        return new Plage(Collections.unmodifiableSortedSet(communs), nomMin.apply(communs.first()),
            nomMax.apply(communs.last()), List.copyOf(new TreeSet<>(reponses.keySet())));
    }

    /** La même plage sans les versions d'avant {@code protocole} ; inchangée s'il ne restait rien. */
    Plage depuis(int protocole, IntFunction<String> nomMin) {
        SortedSet<Integer> restent = protocoles.tailSet(protocole);
        return restent.isEmpty() ? this : new Plage(restent, nomMin.apply(restent.first()), max, serveurs);
    }

    boolean accepte(int protocole) {
        return protocoles.contains(protocole);
    }

    /** Même versions et mêmes serveurs : rien à annoncer dans la console. */
    boolean memeQue(Plage autre) {
        return autre != null && protocoles.equals(autre.protocoles) && serveurs.equals(autre.serveurs);
    }
}
