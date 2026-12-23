package org.Cry_Legende.sHVersions;

import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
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
 * @param essai              serveur jetable qui essaie les jars avant de les poser ; {@code null} : pas d'essai
 * @param validation         minutes pendant lesquelles une nouvelle version doit tenir avant que l'ancienne soit effacée
 * @param redemarrer         ce serveur peut redémarrer une fois, tout seul, pour reprendre l'ancienne version
 * @param proxy              dossier du proxy à surveiller, à partir de celui du serveur ; vide : aucun
 * @param proxyDelai         minutes sans réponse du proxy avant de remettre sa version d'avant
 */
record Reglages(boolean actif, int delaiDemarrage, int intervalle, List<String> canaux, boolean verifierEnPlace,
                List<String> fichiersDeBuild, String hangar, Set<String> hotes, long tailleMax, String nomDuServeur,
                ZoneId fuseau, String webhook, String nomWebhook, Map<String, String> messages, Essai essai, int validation,
                boolean redemarrer, String proxy, int proxyDelai) {

    /**
     * @param debut         première heure où un essai peut se faire
     * @param fin           heure à partir de laquelle il ne peut plus
     * @param dureeSecondes secondes laissées au serveur jetable pour démarrer
     * @param memoireMo     sa mémoire, en Mo
     * @param coeurs        cœurs où il tourne (liste de taskset) ; vide : ceux du serveur
     * @param port          son port, sur l'adresse locale ; 0 : un port libre
     */
    record Essai(LocalTime debut, LocalTime fin, int dureeSecondes, int memoireMo, String coeurs, int port) {
    }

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
        Map<?, ?> essai = optionnelle(config, "essai");
        Map<?, ?> proxy = optionnelle(config, "proxy");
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
            String.valueOf(discord.get("nom") == null ? "SkyHand" : discord.get("nom")).trim(), Map.copyOf(messages),
            Boolean.FALSE.equals(essai.get("actif")) ? null : essai(essai), auMoins(via, "validation-minutes", 5, 1, "via"),
            Boolean.TRUE.equals(via.get("redemarrer-apres-echec")),
            String.valueOf(proxy.get("dossier") == null ? "" : proxy.get("dossier")).trim(), auMoins(proxy, "delai-minutes", 3, 1, "proxy"));
    }

    private static Essai essai(Map<?, ?> section) throws ConfigException {
        String coeurs = String.valueOf(section.get("coeurs") == null ? "" : section.get("coeurs")).trim();
        if (!coeurs.matches("[0-9, -]*")) {
            throw new ConfigException("config.yml", "essai.coeurs : une liste comme 8-15,24-31, ou vide");
        }
        return new Essai(heure(section, "debut", LocalTime.of(3, 30)), heure(section, "fin", LocalTime.of(5, 15)),
            auMoins(section, "duree-max-secondes", 60, 10, "essai"), auMoins(section, "memoire-mo", 1024, 512, "essai"), coeurs,
            auMoins(section, "port", 0, 0, "essai"));
    }

    private static LocalTime heure(Map<?, ?> section, String cle, LocalTime defaut) throws ConfigException {
        Object v = section.get(cle);
        if (v == null) {
            return defaut;
        }
        if (v instanceof Number n && n.longValue() >= 0 && n.longValue() < 24 * 60) {
            // Sans guillemets, YAML lit 3:30 comme un nombre en base 60 (210) : c'est le nombre de minutes
            return LocalTime.of(n.intValue() / 60, n.intValue() % 60);
        }
        try {
            return LocalTime.parse(String.valueOf(v).trim(), DateTimeFormatter.ofPattern("H:mm"));
        } catch (DateTimeParseException e) {
            throw new ConfigException("config.yml", "essai." + cle + " doit être une heure HH:MM");
        }
    }

    private static int auMoins(Map<?, ?> section, String cle, int defaut, int minimum, String nomSection) throws ConfigException {
        int valeur = entier(section, cle, defaut, nomSection);
        if (valeur < minimum) {
            throw new ConfigException("config.yml", nomSection + "." + cle + " doit valoir au moins " + minimum);
        }
        return valeur;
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
