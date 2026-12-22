package org.Cry_Legende.sHVersions;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JarsTest {

    @TempDir
    Path dossier;

    /** Jar de test : un fichier par entrée de la table. */
    static Path jar(Path fichier, Map<String, String> entrees) throws IOException {
        try (OutputStream out = Files.newOutputStream(fichier); ZipOutputStream zip = new ZipOutputStream(out)) {
            for (Map.Entry<String, String> e : new java.util.TreeMap<>(entrees).entrySet()) {
                zip.putNextEntry(new ZipEntry(e.getKey()));
                zip.write(e.getValue().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        return fichier;
    }

    @Test
    void lIdentitéEstLueDansLePluginYmlDePaper() throws IOException {
        Path j = jar(dossier.resolve("a.jar"), Map.of("plugin.yml", "name: ViaVersion\nversion: \"5.13.2\"\nmain: x\n"));
        Jars.Identite i = Jars.identite(j);
        assertEquals("ViaVersion", i.nom());
        assertEquals("5.13.2", i.version());
    }

    @Test
    void lIdentitéEstLueDansLeFichierDeVelocity() throws IOException {
        Path j = jar(dossier.resolve("f.jar"), Map.of("velocity-plugin.json",
            "{\"id\": \"floodgate\", \"version\": \"2.2.5-SNAPSHOT (b143-822957f)\"}"));
        Jars.Identite i = Jars.identite(j);
        assertEquals("floodgate", i.nom());
        assertEquals(143, i.build());
    }

    @Test
    void unFichierQuiNEstPasUnJarDePluginN_aPasD_identité() throws IOException {
        assertNull(Jars.identite(jar(dossier.resolve("b.jar"), Map.of("x.txt", "rien"))));
        Path pasUnZip = Files.writeString(dossier.resolve("c.jar"), "pas un zip");
        assertNull(Jars.identite(pasUnZip));
        assertEquals(-1, new Jars.Identite("x", "1.0").build());
    }

    @Test
    void seulLesInformationsDeBuildPeuventDifférerD_unJarOfficiel() throws IOException {
        Path officiel = jar(dossier.resolve("o.jar"), Map.of("A.class", "code", "B.class", "code2",
            "com/x/util/VersionInfo.class", "build 1", "META-INF/MANIFEST.MF", "m1"));
        Path memeBuildAutre = jar(dossier.resolve("p.jar"), Map.of("A.class", "code", "B.class", "code2",
            "com/x/util/VersionInfo.class", "build 2", "META-INF/MANIFEST.MF", "m2"));
        Path modifie = jar(dossier.resolve("m.jar"), Map.of("A.class", "code modifié", "B.class", "code2",
            "com/x/util/VersionInfo.class", "build 1", "META-INF/MANIFEST.MF", "m1"));
        Path ajout = jar(dossier.resolve("n.jar"), Map.of("A.class", "code", "B.class", "code2", "C.class", "intrus",
            "com/x/util/VersionInfo.class", "build 1"));
        Set<String> ignores = Set.of("VersionInfo.class");
        assertTrue(Jars.differences(memeBuildAutre, officiel, ignores).isEmpty());
        assertEquals(Set.of("A.class"), Jars.differences(modifie, officiel, ignores));
        assertEquals(Set.of("C.class"), Jars.differences(ajout, officiel, ignores));
        // Sans suffixe ignoré, le build compte
        assertEquals(Set.of("com/x/util/VersionInfo.class"), Jars.differences(memeBuildAutre, officiel, Set.of()));
        assertNotNull(Jars.sha256(officiel));
    }
}
