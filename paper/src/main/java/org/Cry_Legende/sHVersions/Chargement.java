package org.Cry_Legende.sHVersions;

import org.Cry_Legende.socle.FusionYaml;
import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** Lecture de config.yml et de messages.yml du dossier du plugin, créés depuis le jar et tenus à jour avec lui. */
final class Chargement {

    private final Path dossier;
    private final Class<?> origine;
    private final Consumer<String> info;
    private final Consumer<String> avertissement;

    Chargement(Path dossier, Class<?> origine, Consumer<String> info, Consumer<String> avertissement) {
        this.dossier = dossier;
        this.origine = origine;
        this.info = info;
        this.avertissement = avertissement;
    }

    /** Réglages : les deux fichiers sont lus et validés avant de rendre quoi que ce soit. */
    Reglages charger() throws Reglages.ConfigException {
        Map<String, Object> config = lire("config.yml");
        Map<String, String> messages = messagesDuJar();
        lire("messages.yml").forEach((cle, valeur) -> {
            if (valeur != null) {
                messages.put(cle, String.valueOf(valeur));
            }
        });
        return Reglages.lire(config, messages);
    }

    /** Textes de messages.yml du jar : valeurs par défaut des clés absentes du fichier du serveur. */
    Map<String, String> messagesDuJar() {
        Map<String, String> resultat = new HashMap<>();
        try (InputStream in = origine.getResourceAsStream("/messages.yml")) {
            if (in != null) {
                Object lu = new Yaml().load(FusionYaml.lecteur(new String(in.readAllBytes(), StandardCharsets.UTF_8)));
                if (lu instanceof Map<?, ?> m) {
                    m.forEach((cle, valeur) -> {
                        if (cle != null && valeur != null) {
                            resultat.put(String.valueOf(cle), String.valueOf(valeur));
                        }
                    });
                }
            }
        } catch (IOException | RuntimeException e) {
            avertissement.accept("messages.yml du jar illisible : " + e.getMessage());
        }
        return resultat;
    }

    /**
     * Lit un fichier du dossier du plugin, créé depuis le jar s'il manque. Les options présentes dans le fichier du
     * jar mais absentes de celui du serveur y sont ajoutées, avec leurs commentaires ; le reste du fichier ne change pas.
     */
    private Map<String, Object> lire(String nom) throws Reglages.ConfigException {
        try {
            if (Files.notExists(dossier)) {
                Files.createDirectories(dossier);
                Fichiers.commeLeDossier(dossier);
            }
            Path fichier = dossier.resolve(nom);
            byte[] jar;
            try (InputStream defaut = origine.getResourceAsStream("/" + nom)) {
                if (defaut == null) {
                    throw new IOException(nom + " absent du jar");
                }
                jar = defaut.readAllBytes();
            }
            if (Files.notExists(fichier)) {
                Files.write(fichier, jar);
                Fichiers.commeLeDossier(fichier);
            }
            String texte = Files.readString(fichier, StandardCharsets.UTF_8);
            if (!texte.isEmpty() && texte.charAt(0) == '﻿') {
                texte = texte.substring(1);
            }
            Map<String, Object> contenu = new Yaml().load(FusionYaml.lecteur(texte));
            if (contenu == null) {
                throw new Reglages.ConfigException(nom, "fichier vide");
            }
            FusionYaml.Resultat fusion = FusionYaml.completer(texte, new String(jar, StandardCharsets.UTF_8), List.of());
            if (fusion.erreur != null) {
                avertissement.accept(nom + " : options nouvelles non ajoutées (" + fusion.erreur + ")");
            } else if (!fusion.ajouts.isEmpty()) {
                try {
                    Files.writeString(fichier, fusion.texte, StandardCharsets.UTF_8);
                    contenu = new Yaml().load(FusionYaml.lecteur(fusion.texte));
                    info.accept(nom + " : " + fusion.ajouts.size() + " option(s) ajoutée(s) : "
                        + String.join(", ", fusion.ajouts));
                } catch (IOException e) {
                    avertissement.accept(nom + " : écriture impossible, options nouvelles non ajoutées ("
                        + e.getMessage() + ")");
                }
            }
            return contenu;
        } catch (IOException e) {
            throw new Reglages.ConfigException(nom, e.getMessage());
        } catch (RuntimeException e) {
            String message = String.valueOf(e.getMessage());
            throw new Reglages.ConfigException(nom, message.lines().findFirst().orElse(message));
        }
    }
}
