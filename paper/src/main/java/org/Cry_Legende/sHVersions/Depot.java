package org.Cry_Legende.sHVersions;

import java.io.IOException;
import java.io.InputStream;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Ce qu'un jar de serveur range à côté de lui quand il démarre : le jar de Mojang (cache), le serveur assemblé (versions) et ses bibliothèques
 * (libraries). Un autre jar de la même version de Minecraft réécrit ces fichiers sur place : lancé dans le dossier d'un serveur en marche, il
 * lui rendrait ses propres classes illisibles. L'essai travaille donc sur une copie, environ 200 Mo, effacée avec lui.
 */
final class Depot {

    /** Listes écrites dans le jar (une ligne par fichier : empreinte, nom, chemin) et dossier où se rangent ces fichiers. */
    private static final Map<String, String> LISTES = Map.of("META-INF/download-context", "cache", "META-INF/versions.list", "versions",
        "META-INF/libraries.list", "libraries");
    /** Copie par morceaux avec une pause après chacun, moins de 100 Mo par seconde : le disque reste au serveur et à ses joueurs. */
    private static final int MORCEAU = 2 << 20;
    private static final long PAUSE_MS = 20;

    private Depot() {
    }

    /** Fichiers que ce jar cherche à côté de lui (« libraries/com/google/… »). */
    static Set<String> fichiers(Path jar) throws IOException {
        Set<String> fichiers = new LinkedHashSet<>();
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            for (Map.Entry<String, String> liste : LISTES.entrySet()) {
                ZipEntry entree = zip.getEntry(liste.getKey());
                if (entree == null) {
                    continue;
                }
                try (InputStream in = zip.getInputStream(entree)) {
                    for (String ligne : new String(in.readAllBytes(), StandardCharsets.UTF_8).lines().toList()) {
                        String[] colonnes = ligne.split("\t");
                        if (colonnes.length == 3) {
                            fichiers.add(liste.getValue() + "/" + colonnes[2]);
                        }
                    }
                }
            }
        }
        return fichiers;
    }

    /**
     * Copie dans {@code cible} ce que ce jar cherche à côté de lui. Il refait lui-même, dans la copie, un fichier absent ou d'une autre version.
     *
     * @param serveur dossier où le vrai serveur a rangé ces fichiers, seulement lu
     */
    static void copier(Path jar, Path serveur, Path cible) throws IOException, InterruptedException {
        for (String fichier : fichiers(jar)) {
            if (Files.isRegularFile(serveur.resolve(fichier))) {
                copierDoucement(serveur.resolve(fichier), cible.resolve(fichier));
            }
        }
    }

    /** Toujours une vraie copie, jamais un lien : écrire dans un lien écrirait dans l'original. */
    private static void copierDoucement(Path source, Path cible) throws IOException, InterruptedException {
        Files.createDirectories(cible.getParent());
        try (FileChannel lecture = FileChannel.open(source, StandardOpenOption.READ);
             FileChannel ecriture = FileChannel.open(cible, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            long copies = 0;
            long lus;
            while ((lus = lecture.transferTo(copies, MORCEAU, ecriture)) > 0) {
                copies += lus;
                Thread.sleep(PAUSE_MS);
            }
        }
    }
}
