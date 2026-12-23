package org.Cry_Legende.sHVersions;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.tools.ToolProvider;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalTime;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** L'essai complet, avec un faux jar de serveur qui range et réécrit ses fichiers comme le vrai, à côté d'un faux serveur en marche. */
class EssaiViaServeurTest {

    /** Le contenu du faux ViaVersion.jar choisit ce que fait le serveur. */
    private static final String FAUX_SERVEUR = """
        import java.io.*;
        import java.net.*;
        import java.nio.file.*;
        import java.util.*;

        public class FauxServeur {
            public static void main(String[] args) throws Exception {
                Path depot = Path.of(System.getProperty("bundlerRepoDir", ""));
                if (!Files.exists(depot.resolve("cache/mojang_26.4.jar"))) {
                    throw new IOException("jar de Mojang absent, et pas de reseau");
                }
                // Un autre build de la meme version de Minecraft : reecrit sur place
                try (OutputStream out = Files.newOutputStream(depot.resolve("versions/26.4/serveur-26.4.jar"))) {
                    out.write("build du lendemain".getBytes());
                }
                String via = Files.readString(Path.of("plugins/ViaVersion.jar"));
                if (via.equals("casse")) {
                    throw new NoSuchMethodError("void a.B.c()");
                }
                if (via.equals("lent")) {
                    Thread.sleep(60_000);
                }
                Properties p = new Properties();
                try (Reader r = Files.newBufferedReader(Path.of("server.properties"))) {
                    p.load(r);
                }
                ServerSocket ecoute = new ServerSocket(Integer.parseInt(p.getProperty("server-port")), 5, InetAddress.getLoopbackAddress());
                System.out.println("Done (1.0s)!");
                try (Socket s = ecoute.accept()) {
                    if (via.equals("muet")) {
                        Thread.sleep(60_000);
                    }
                    byte[] json = ("{\\"version\\":{\\"protocol\\":778,\\"supportedVersions\\":" + (via.equals("perd") ? "[778]" : "[762,778]") + "}}").getBytes();
                    s.getOutputStream().write(new byte[] {(byte) (json.length + 2), 0, (byte) json.length});
                    s.getOutputStream().write(json);
                    s.getInputStream().read(new byte[64]);
                }
                System.in.read();
            }
        }
        """;

    @TempDir
    static Path compile;
    private static byte[] classe;

    @TempDir
    Path racine;
    private Path jar;
    private Path travail;

    @BeforeAll
    static void compiler() throws IOException {
        Path source = Files.writeString(compile.resolve("FauxServeur.java"), FAUX_SERVEUR);
        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(null, null, null, "-d", compile.toString(), source.toString()));
        classe = Files.readAllBytes(compile.resolve("FauxServeur.class"));
    }

    @BeforeEach
    void installer() throws IOException {
        jar = racine.resolve("Serveur.jar");
        travail = racine.resolve("plugins/SHVersions/travail");
        Manifest m = new Manifest();
        m.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        m.getMainAttributes().put(Attributes.Name.MAIN_CLASS, "FauxServeur");
        Map<String, byte[]> entrees = Map.of("FauxServeur.class", classe,
            "META-INF/download-context", texte("aa\thttps://exemple/server.jar\tmojang_26.4.jar"),
            "META-INF/versions.list", texte("bb\t26.4\t26.4/serveur-26.4.jar\n"),
            "META-INF/libraries.list", texte("cc\tcom.a:b:1\tcom/a/b/1/b-1.jar\ndd\tcom.a:c:1\tcom/a/c/1/c-1.jar\n"));
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(jar), m)) {
            for (Map.Entry<String, byte[]> e : entrees.entrySet()) {
                out.putNextEntry(new JarEntry(e.getKey()));
                out.write(e.getValue());
                out.closeEntry();
            }
        }
        ecrire("cache/mojang_26.4.jar", "mojang");
        ecrire("cache/mojang_26.3.jar", "ancienne version, inutile a l'essai");
        ecrire("versions/26.4/serveur-26.4.jar", "build en marche");
        ecrire("libraries/com/a/b/1/b-1.jar", "bibliotheque");
        ecrire("libraries/com/a/vieille/0/vieille-0.jar", "plus demandee");
        ecrire("server.properties", "server-port=1\n");
        ecrire("plugins/ViaVersion/config.yml", "block-versions: []\n");
        ecrire("plugins/ViaVersion.jar", "en place");
    }

    private static byte[] texte(String t) {
        return t.getBytes(StandardCharsets.UTF_8);
    }

    private Path ecrire(String fichier, String contenu) throws IOException {
        Path p = racine.resolve(fichier);
        Files.createDirectories(p.getParent());
        return Files.writeString(p, contenu);
    }

    /** Tous les fichiers du serveur, leur contenu et leur date. */
    private Map<String, String> empreintes() throws IOException {
        Map<String, String> tout = new TreeMap<>();
        try (Stream<Path> liste = Files.walk(racine)) {
            for (Path p : liste.filter(Files::isRegularFile).toList()) {
                tout.put(racine.relativize(p).toString(), Jars.sha256(p) + " " + Files.getLastModifiedTime(p));
            }
        }
        return tout;
    }

    private EssaiVia essai(int secondes) {
        return new EssaiVia(racine.resolve("plugins"), travail, jar, racine, new Reglages.Essai(LocalTime.MIDNIGHT, LocalTime.MIDNIGHT, secondes, 512, "", 0),
            () -> Set.of(762, 778), String::valueOf);
    }

    private Essai.Echec essayer(int secondes, String nouveau, String enPlace) throws Exception {
        Path via = ecrire("plugins/SHVersions/nouveau.jar", nouveau);
        Path ancien = ecrire("plugins/ViaVersion.jar", enPlace);
        Map<String, String> avant = empreintes();
        try {
            return essai(secondes).essayer(via, null, ancien, null);
        } finally {
            assertEquals(avant, empreintes(), "aucun fichier du serveur n'a bougé");
            assertFalse(Files.exists(travail.resolve("essai")), "la copie est effacée, que l'essai réussisse ou non");
        }
    }

    @Test
    void lEssaiRéécritSesFichiersSansToucherCeuxDuServeur() throws Exception {
        assertNull(essayer(30, "bon", "bon"));
    }

    @Test
    void uneErreurOuUneVersionPerdueNEstPasUneLenteur() throws Exception {
        Essai.Echec casse = essayer(30, "casse", "bon");
        assertFalse(casse.lent());
        assertTrue(casse.raison().contains("NoSuchMethodError"), casse.raison());
        Essai.Echec perd = essayer(30, "perd", "bon");
        assertEquals(new Essai.Echec("le serveur n'accepterait plus Minecraft 762", false), perd);
    }

    @Test
    void leDélaiDépasséEstUneLenteurAuDémarrageCommeÀLaRéponse() throws Exception {
        Essai.Echec lent = essayer(3, "lent", "bon");
        assertTrue(lent.lent());
        assertTrue(lent.raison().startsWith("pas prêt en 3 s"), lent.raison());
        assertTrue(essayer(30, "muet", "bon").lent());
    }

    @Test
    void siMêmeLesJarsEnPlaceSontTropLentsLEssaiNeDitRien() {
        Essai.ImpossibleException e = assertThrows(Essai.ImpossibleException.class, () -> essayer(3, "lent", "lent"));
        assertEquals("essai impossible : le serveur jetable est trop lent à démarrer", e.getMessage());
    }

    @Test
    void sansLeJarDeMojangLEssaiNeCondamnePersonne() throws Exception {
        Files.delete(racine.resolve("cache/mojang_26.4.jar"));
        assertThrows(Essai.ImpossibleException.class, () -> essayer(30, "bon", "bon"));
    }

    @Test
    void seulsLesFichiersDuJarSontCopiésEtJamaisParUnLien() throws Exception {
        assertEquals(Set.of("cache/mojang_26.4.jar", "versions/26.4/serveur-26.4.jar", "libraries/com/a/b/1/b-1.jar", "libraries/com/a/c/1/c-1.jar"),
            Depot.fichiers(jar));
        Path copie = Files.createDirectories(racine.resolve("copie"));
        Depot.copier(jar, racine, copie);
        try (Stream<Path> tout = Files.walk(copie)) {
            assertEquals(Set.of("mojang_26.4.jar", "serveur-26.4.jar", "b-1.jar"),
                tout.filter(Files::isRegularFile).map(p -> p.getFileName().toString()).collect(java.util.stream.Collectors.toSet()));
        }
        Files.writeString(copie.resolve("versions/26.4/serveur-26.4.jar"), "réécrit");
        assertEquals("build en marche", Files.readString(racine.resolve("versions/26.4/serveur-26.4.jar")));
    }
}
