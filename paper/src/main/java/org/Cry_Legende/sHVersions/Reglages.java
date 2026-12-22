package org.Cry_Legende.sHVersions;

import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Réglages du dernier chargement valide de config.yml, remplacés d'un bloc.
 *
 * @param actif              cherche et pose les nouvelles versions de Via
 * @param delaiDemarrage     minutes entre le démarrage du serveur et la première recherche
 * @param intervalle         minutes entre deux recherches
 * @param canaux             canaux de Hangar acceptés
 * @param verifierEnPlace    ne remplace qu'un jar identique au jar officiel de sa version
 * @param fichiersDeBuild    fins de noms de fichiers qui peuvent différer d'un jar officiel (informations de build)
 * @param hangar             adresse de l'API de Hangar
 * @param hotes              hôtes autorisés pour les requêtes
 * @param tailleMax          taille maximale d'un jar téléchargé, en octets
 * @param nomDuServeur       nom du serveur dans les messages ; vide : le nom de son dossier
 * @param fuseau             fuseau des heures affichées
 * @param webhook            webhook Discord du staff ; vide : rien n'est envoyé
 * @param nomWebhook         nom affiché par le webhook
 * @param messages           textes de messages.yml
 */
record Reglages(boolean actif, int delaiDemarrage, int intervalle, List<String> canaux, boolean verifierEnPlace,
                List<String> fichiersDeBuild, String hangar, Set<String> hotes, long tailleMax, String nomDuServeur,
                ZoneId fuseau, String webhook, String nomWebhook, Map<String, String> messages) {

    static final class ConfigException extends Exception {
        final String fichier;

        ConfigException(String fichier, String message) {
            super(message);
            this.fichier = fichier;
        }
    }

    /** Réglages tirés du config.yml déjà lu ; séparé de la lecture des fichiers pour les tests. */
    static Reglages lire(Map<String, Object> config, Map<String, String> messages) throws ConfigException {
        Map<?, ?> via = section(config, "via");
        Map<?, ?> sources = section(config, "sources");
        Map<?, ?> serveur = optionnelle(config, "serveur");
        Map<?, ?> discord = optionnelle(config, "discord");
        int delai = entier(via, "delai-demarrage-minutes", 10, "via");
        if (delai < 0) {
            throw new ConfigException("config.yml", "via.delai-demarrage-minutes ne peut pas être négatif");
        }
        int intervalle = entier(via, "intervalle-minutes", 60, "via");
        if (intervalle < 5) {
            throw new ConfigException("config.yml", "via.intervalle-minutes doit valoir au moins 5");
        }
        List<String> canaux = liste(via.get("canaux"));
        if (canaux.isEmpty()) {
            throw new ConfigException("config.yml", "via.canaux doit nommer au moins un canal (Release)");
        }
        for (String canal : canaux) {
            if (!canal.equalsIgnoreCase("Release") && !canal.equalsIgnoreCase("Snapshot")) {
                throw new ConfigException("config.yml", "via.canaux : « " + canal + " » inconnu (Release, Snapshot)");
            }
        }
        String hangar = String.valueOf(sources.get("hangar") == null ? "" : sources.get("hangar")).trim();
        if (hangar.isEmpty() || hangar.endsWith("/")) {
            throw new ConfigException("config.yml", "sources.hangar doit être une adresse sans / à la fin");
        }
        Set<String> hotes = new TreeSet<>();
        liste(sources.get("hotes-autorises")).forEach(h -> hotes.add(h.toLowerCase(Locale.ROOT)));
        if (hotes.isEmpty()) {
            throw new ConfigException("config.yml", "sources.hotes-autorises doit nommer au moins un hôte");
        }
        int tailleMo = entier(sources, "taille-max-mo", 64, "sources");
        if (tailleMo < 1) {
            throw new ConfigException("config.yml", "sources.taille-max-mo doit valoir au moins 1");
        }
        for (String cle : List.of("pose-via", "non-officiel", "erreur-empreinte")) {
            if (messages.get(cle) == null) {
                throw new ConfigException("messages.yml", cle + " absent");
            }
        }
        ZoneId fuseau;
        try {
            fuseau = serveur.get("fuseau") == null ? ZoneId.systemDefault() : ZoneId.of(String.valueOf(serveur.get("fuseau")));
        } catch (RuntimeException e) {
            throw new ConfigException("config.yml", "serveur.fuseau inconnu (exemple : Europe/Paris)");
        }
        return new Reglages(!Boolean.FALSE.equals(via.get("actif")), delai, intervalle, List.copyOf(canaux),
            !Boolean.FALSE.equals(via.get("verifier-jar-en-place")), List.copyOf(liste(via.get("fichiers-de-build"))),
            hangar, Set.copyOf(hotes), tailleMo * 1024L * 1024L,
            String.valueOf(serveur.get("nom") == null ? "" : serveur.get("nom")).trim(), fuseau,
            String.valueOf(discord.get("webhook") == null ? "" : discord.get("webhook")).trim(),
            String.valueOf(discord.get("nom") == null ? "SkyHand" : discord.get("nom")).trim(), Map.copyOf(messages));
    }

    private static List<String> liste(Object valeur) {
        List<String> resultat = new ArrayList<>();
        if (valeur instanceof List<?> l) {
            l.forEach(o -> {
                if (o != null && !String.valueOf(o).isBlank()) {
                    resultat.add(String.valueOf(o).trim());
                }
            });
        }
        return resultat;
    }

    private static int entier(Map<?, ?> section, String cle, int defaut, String nomSection) throws ConfigException {
        Object v = section.get(cle);
        if (v == null) {
            return defaut;
        }
        if (!(v instanceof Number n)) {
            throw new ConfigException("config.yml", nomSection + "." + cle + " doit être un nombre");
        }
        return n.intValue();
    }

    private static Map<?, ?> section(Map<String, Object> config, String cle) throws ConfigException {
        if (config.get(cle) instanceof Map<?, ?> section) {
            return section;
        }
        throw new ConfigException("config.yml", "section " + cle + " absente ou invalide");
    }

    private static Map<?, ?> optionnelle(Map<String, Object> config, String cle) {
        return config.get(cle) instanceof Map<?, ?> section ? section : Map.of();
    }
}
