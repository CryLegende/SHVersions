package org.Cry_Legende.sHVersions;

import org.Cry_Legende.socle.FichierYaml;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFileAttributes;
import java.nio.file.attribute.PosixFilePermission;
import java.util.EnumSet;
import java.util.Set;

/** Pose d'un jar : copié à côté de sa destination sous un nom caché, puis renommé d'un coup. */
public final class Pose {

    private Pose() {
    }

    /**
     * Pose {@code nouveau} sous le chemin {@code cible}. Un lecteur ne voit jamais un fichier à moitié écrit ; un
     * processus qui a déjà ouvert l'ancien fichier garde l'ancien contenu. Droits et propriétaire viennent du fichier
     * {@code modele} s'il existe, sinon du dossier de la cible.
     */
    public static void poser(Path nouveau, Path cible, Path modele) throws IOException {
        Path dossier = cible.toAbsolutePath().getParent();
        Files.createDirectories(dossier);
        Path temporaire = dossier.resolve("." + cible.getFileName() + ".maj");
        try {
            Files.copy(nouveau, temporaire, StandardCopyOption.REPLACE_EXISTING);
            PosixFileAttributeView vue = Files.getFileAttributeView(temporaire, PosixFileAttributeView.class);
            if (vue != null) {
                if (modele != null && Files.exists(modele)) {
                    PosixFileAttributes ancien = Files.readAttributes(modele, PosixFileAttributes.class);
                    vue.setPermissions(ancien.permissions());
                    try {
                        vue.setOwner(ancien.owner());
                        vue.setGroup(ancien.group());
                    } catch (IOException | SecurityException e) {
                        // Sans droit de changer de propriétaire, le fichier est à l'utilisateur du serveur
                    }
                } else {
                    // Lisible par le serveur quel que soit l'utilisateur qui pose le fichier
                    Set<PosixFilePermission> droits = EnumSet.of(PosixFilePermission.OWNER_READ,
                        PosixFilePermission.OWNER_WRITE, PosixFilePermission.GROUP_READ,
                        PosixFilePermission.GROUP_WRITE, PosixFilePermission.OTHERS_READ);
                    vue.setPermissions(droits);
                    FichierYaml.commeLeDossier(temporaire);
                }
            }
            Files.move(temporaire, cible, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporaire);
        }
    }
}
