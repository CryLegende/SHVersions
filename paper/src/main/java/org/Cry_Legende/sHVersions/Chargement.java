package org.Cry_Legende.sHVersions;

import org.Cry_Legende.socle.FichierYaml;

import java.io.IOException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;

/** Lecture de config.yml et de messages.yml du dossier du plugin, créés depuis le jar et tenus à jour avec lui. */
final class Chargement {

    private static final String MESSAGES = "messages.yml";

    private final Path dossier;
    private final Consumer<String> info;
    private final Consumer<String> avertissement;

    Chargement(Path dossier, Consumer<String> info, Consumer<String> avertissement) {
        this.dossier = dossier;
        this.info = info;
        this.avertissement = avertissement;
    }

    /** Réglages : les deux fichiers sont lus et validés avant de rendre quoi que ce soit. */
    Reglages charger() throws Reglages.ConfigException {
        Map<String, Object> config = lire("config.yml");
        Map<String, String> messages = messagesDuJar();
        messages.putAll(textes(lire(MESSAGES)));
        return Reglages.lire(config, messages);
    }

    /** Textes de messages.yml du jar : valeurs par défaut des clés absentes du fichier du serveur. */
    Map<String, String> messagesDuJar() {
        try {
            return textes(FichierYaml.lire(MESSAGES, FichierYaml.duJar(MESSAGES)));
        } catch (IOException e) {
            avertissement.accept("messages.yml du jar illisible : " + e.getMessage());
            return new HashMap<>();
        }
    }

    private Map<String, Object> lire(String nom) throws Reglages.ConfigException {
        try {
            return FichierYaml.charger(dossier, nom, info, avertissement);
        } catch (FichierYaml.Illisible e) {
            throw new Reglages.ConfigException(nom, (e.ligne() > 0 ? "ligne " + e.ligne() + " : " : "") + e.probleme());
        } catch (IOException e) {
            throw new Reglages.ConfigException(nom, e.getMessage());
        }
    }

    private static Map<String, String> textes(Map<String, Object> contenu) {
        Map<String, String> textes = new HashMap<>();
        contenu.forEach((cle, valeur) -> {
            if (valeur != null) {
                textes.put(cle, String.valueOf(valeur));
            }
        });
        return textes;
    }
}
