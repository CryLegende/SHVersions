package org.Cry_Legende.sHVersions;

import org.Cry_Legende.socle.FichierYaml;
import org.Cry_Legende.socle.FusionYaml;
import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Map;
import java.util.TreeMap;

/**
 * Ce que le plugin a déjà posé, écarté ou dit au staff, gardé d'un démarrage à l'autre (etat.yml) : un jar maison ou une empreinte
 * refusée n'est annoncé qu'une fois, pas à chaque redémarrage du serveur.
 */
public final class Memoire {

    private static final String ENTETE = "# Ce que SHVersions a déjà posé, écarté ou annoncé au staff. Écrit par le plugin, rien à modifier ici.\n";

    private final Path fichier;
    private final Map<String, String> valeurs = new TreeMap<>();

    public Memoire(Path fichier) {
        this.fichier = fichier;
        if (Files.isRegularFile(fichier)) {
            try {
                Object lu = new Yaml().load(FusionYaml.lecteur(Files.readString(fichier, StandardCharsets.UTF_8)));
                if (lu instanceof Map<?, ?> m) {
                    m.forEach((k, v) -> {
                        if (k != null && v != null) {
                            valeurs.put(String.valueOf(k), String.valueOf(v));
                        }
                    });
                }
            } catch (IOException | RuntimeException e) {
                // Fichier illisible : on repart de zéro, au pire une annonce de plus
            }
        }
    }

    public synchronized boolean dejaAnnonce(String cle, String valeur) {
        return valeur.equals(valeurs.get(cle));
    }

    /** Valeur retenue pour cette clé, {@code null} s'il n'y en a pas. */
    public synchronized String lire(String cle) {
        return valeurs.get(cle);
    }

    /** Retient la valeur annoncée pour cette clé (la précédente est remplacée) et écrit le fichier. */
    public synchronized void retenir(String cle, String valeur) {
        valeurs.put(cle, valeur);
        ecrire();
    }

    /** Oublie la clé : un nouveau problème de même nature sera de nouveau annoncé. */
    public synchronized void oublier(String cle) {
        if (valeurs.remove(cle) != null) {
            ecrire();
        }
    }

    /** Oublie toutes les clés qui commencent ainsi. */
    synchronized void oublierTout(String debut) {
        if (valeurs.keySet().removeIf(cle -> cle.startsWith(debut))) {
            ecrire();
        }
    }

    private void ecrire() {
        DumperOptions options = new DumperOptions();
        options.setDefaultFlowStyle(DumperOptions.FlowStyle.BLOCK);
        Path temporaire = fichier.resolveSibling("." + fichier.getFileName() + ".tmp");
        try {
            Files.createDirectories(fichier.toAbsolutePath().getParent());
            Files.writeString(temporaire, ENTETE + new Yaml(options).dump(valeurs), StandardCharsets.UTF_8);
            FichierYaml.commeLeDossier(temporaire);
            Files.move(temporaire, fichier, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            // Le plugin continue : au pire une annonce de plus au prochain démarrage
        }
    }
}
