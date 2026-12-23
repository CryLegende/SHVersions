package org.Cry_Legende.sHVersions;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** La recherche de Floodgate, contre un faux site de GeyserMC sur cette machine. */
class MajFloodgateTest {

    @TempDir
    Path dossier;

    private HttpServer site;
    private String source;
    private final Map<Integer, byte[]> builds = new HashMap<>();
    private final Map<Integer, String> empreintes = new HashMap<>();
    private final List<String> versions = new ArrayList<>(List.of("2.2.3", "2.2.5"));
    private Path jarEnPlace;
    private Memoire memoire;

    static byte[] jar(int build, String contenu) throws IOException {
        ByteArrayOutputStream sortie = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(sortie)) {
            zip.putNextEntry(new ZipEntry("velocity-plugin.json"));
            zip.write(("{\"id\": \"floodgate\", \"version\": \"2.2.5-SNAPSHOT (b" + build + "-abcdef0)\"}")
                .getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry("code.class"));
            zip.write(contenu.getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        return sortie.toByteArray();
    }

    private static String sha(byte[] contenu) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(contenu));
    }

    @BeforeEach
    void demarrer() throws Exception {
        site = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        source = "http://127.0.0.1:" + site.getAddress().getPort() + "/v2/projects/floodgate";
        site.createContext("/", ex -> {
            String chemin = ex.getRequestURI().getPath().replace("/v2/projects/floodgate", "");
            byte[] reponse;
            int code = 200;
            try {
                if (chemin.isEmpty()) {
                    reponse = ("{\"versions\":[" + String.join(",", versions.stream().map(v -> "\"" + v + "\"").toList())
                        + "]}").getBytes(StandardCharsets.UTF_8);
                } else if (chemin.matches("/versions/[^/]+/builds")) {
                    StringBuilder json = new StringBuilder("{\"builds\":[");
                    boolean premier = true;
                    String version = chemin.split("/")[2];
                    for (Map.Entry<Integer, byte[]> e : new java.util.TreeMap<>(builds).entrySet()) {
                        if (!version.equals("2.2.5")) {
                            break;
                        }
                        json.append(premier ? "" : ",").append("{\"build\":").append(e.getKey())
                            .append(",\"downloads\":{\"velocity\":{\"name\":\"floodgate-velocity.jar\",\"sha256\":\"")
                            .append(empreintes.getOrDefault(e.getKey(), sha(e.getValue()))).append("\"}}}");
                        premier = false;
                    }
                    reponse = json.append("]}").toString().getBytes(StandardCharsets.UTF_8);
                } else if (chemin.matches("/versions/2.2.5/builds/\\d+/downloads/velocity")) {
                    reponse = builds.get(Integer.parseInt(chemin.split("/")[4]));
                } else {
                    reponse = new byte[0];
                    code = 404;
                }
            } catch (Exception e) {
                reponse = new byte[0];
                code = 500;
            }
            ex.sendResponseHeaders(code, code == 200 ? reponse.length : -1);
            if (code == 200) {
                try (OutputStream out = ex.getResponseBody()) {
                    out.write(reponse);
                }
            }
            ex.close();
        });
        site.start();
        builds.put(142, jar(142, "code 142"));
        builds.put(143, jar(143, "code 143"));
        builds.put(150, jar(150, "code 150"));
        Path plugins = Files.createDirectories(dossier.resolve("plugins"));
        jarEnPlace = plugins.resolve("floodgate-velocity.jar");
        Files.write(jarEnPlace, builds.get(143));
        memoire = new Memoire(plugins.resolve("shversions").resolve("etat.yml"));
    }

    @AfterEach
    void arreter() {
        site.stop(0);
    }

    private MajFloodgate maj() {
        return new MajFloodgate(dossier.resolve("travail"), new SHVersions.ReglagesFloodgate(true, 0, 360, true, true,
            source, Set.of("127.0.0.1"), 10_000_000), memoire, precedents());
    }

    private Precedents precedents() {
        return new Precedents(jarEnPlace.resolveSibling("shversions"), memoire);
    }

    @Test
    void leBuildPlusRécentEstTestéPuisPoséSousLeNomDuJarEnPlace() throws Exception {
        List<Path> testes = new ArrayList<>();
        MajFloodgate.Bilan b = maj().verifier(jarEnPlace, candidat -> {
            testes.add(candidat);
            return null;
        });
        assertEquals(MajFloodgate.Etat.POSE, b.etat(), b.detail());
        assertEquals("2.2.5 b150", b.cible());
        assertTrue(b.annoncer());
        assertEquals(1, testes.size());
        assertEquals(150, Jars.identite(jarEnPlace).build());
        assertArrayEquals(builds.get(150), Files.readAllBytes(jarEnPlace));
        try (var liste = Files.list(jarEnPlace.getParent())) {
            assertEquals(Set.of("floodgate-velocity.jar", "shversions"),
                liste.map(p -> p.getFileName().toString()).collect(java.util.stream.Collectors.toSet()));
        }
        // Le dossier de travail est vide
        assertFalse(Files.exists(dossier.resolve("travail")));
        // Au passage suivant, rien de plus à poser
        assertEquals(MajFloodgate.Etat.A_JOUR, maj().verifier(jarEnPlace, null).etat());
    }

    private static void assertArrayEquals(byte[] a, byte[] b) {
        org.junit.jupiter.api.Assertions.assertArrayEquals(a, b);
    }

    @Test
    void unBuildQuiRateSonTestDeDémarrageNEstJamaisPoséNiRetentéEtLeStaffEnEstPrévenuUneFois() throws Exception {
        MajFloodgate maj = maj();
        MajFloodgate.Bilan b = maj.verifier(jarEnPlace, candidat -> "arrêté (code 1)");
        assertEquals(MajFloodgate.Etat.ERREUR, b.etat());
        assertTrue(b.annoncer());
        assertTrue(b.detail().contains("a raté son essai"), b.detail());
        assertFalse(Files.exists(precedents().jar("floodgate")), "rien à garder : rien n'est posé");
        assertEquals(143, Jars.identite(jarEnPlace).build());
        MajFloodgate.Bilan encore = maj.verifier(jarEnPlace, candidat -> {
            throw new AssertionError("le build raté ne doit pas être retenté");
        });
        assertEquals(MajFloodgate.Etat.ERREUR, encore.etat());
        assertFalse(encore.annoncer());
        // Un proxy qui redémarre retente, sans refaire l'annonce
        MajFloodgate.Bilan apres = maj().verifier(jarEnPlace, candidat -> "arrêté (code 1)");
        assertFalse(apres.annoncer());
    }

    @Test
    void leBuildDAvantRevientEtLeFautifNEstPlusRepris() throws Exception {
        assertEquals(MajFloodgate.Etat.POSE, maj().verifier(jarEnPlace, candidat -> null).etat());
        Precedents.Attente a = precedents().attente("floodgate");
        assertEquals("2.2.5 b150", a.version());
        assertEquals("2.2.5 b143", a.avant());
        assertTrue(Precedents.enPlace(a));
        // Un build encore plus récent avant le redémarrage : le jar gardé reste celui qui marche
        builds.put(151, jar(151, "code 151"));
        assertEquals(MajFloodgate.Etat.POSE, maj().verifier(jarEnPlace, candidat -> null).etat());
        assertEquals(143, Jars.identite(precedents().jar("floodgate")).build());

        precedents().remettre(precedents().attente("floodgate"), jarEnPlace);
        assertEquals(143, Jars.identite(jarEnPlace).build());
        assertFalse(Files.exists(jarEnPlace.resolveSibling("shversions").resolve("precedent")));
        memoire = new Memoire(jarEnPlace.resolveSibling("shversions").resolve("etat.yml"));
        MajFloodgate.Bilan b = maj().verifier(jarEnPlace, candidat -> {
            throw new AssertionError("un build qui a fait échouer un redémarrage n'est plus jamais essayé");
        });
        assertEquals(MajFloodgate.Etat.A_JOUR, b.etat());
        assertTrue(b.detail().contains("2.2.5 b151 a fait échouer un redémarrage"), b.detail());
    }

    @Test
    void unJarMaisonResteEnPlaceEtLeStaffEnEstPrévenuUneSeuleFois() throws Exception {
        Files.write(jarEnPlace, jar(143, "code SkyHand modifié"));
        MajFloodgate.Bilan b = maj().verifier(jarEnPlace, null);
        assertEquals(MajFloodgate.Etat.NON_OFFICIEL, b.etat());
        assertTrue(b.annoncer());
        assertEquals(143, Jars.identite(jarEnPlace).build());
        assertFalse(maj().verifier(jarEnPlace, null).annoncer());
        // Un numéro de build que le site ne connaît pas : jar maison aussi
        Files.write(jarEnPlace, jar(99, "x"));
        assertEquals(MajFloodgate.Etat.NON_OFFICIEL, maj().verifier(jarEnPlace, null).etat());
    }

    @Test
    void uneEmpreinteQuiNeCorrespondPasNePoseRien() throws Exception {
        empreintes.put(150, "00".repeat(32));
        MajFloodgate.Bilan b = maj().verifier(jarEnPlace, candidat -> null);
        assertEquals(MajFloodgate.Etat.ERREUR, b.etat());
        assertTrue(b.annoncer());
        assertEquals(143, Jars.identite(jarEnPlace).build());
        assertFalse(maj().verifier(jarEnPlace, null).annoncer());
    }

    @Test
    void jamaisDeRetourEnArrièreNiDeSauteDeVersionMajeure() throws Exception {
        // Le jar en place est déjà plus récent que le dernier build du site
        Files.write(jarEnPlace, jar(160, "plus récent"));
        empreintes.put(160, "x");
        assertEquals(MajFloodgate.Etat.A_JOUR, maj().verifier(jarEnPlace, null).etat());
        // Une version majeure supérieure sur le site est ignorée
        versions.add("3.0.0");
        Files.write(jarEnPlace, builds.get(150));
        assertEquals(MajFloodgate.Etat.A_JOUR, maj().verifier(jarEnPlace, null).etat());
    }

    @Test
    void sansFloodgateOuSansSiteRienNeCasse() throws Exception {
        assertEquals(MajFloodgate.Etat.ABSENT, maj().verifier(null, null).etat());
        site.stop(0);
        assertEquals(MajFloodgate.Etat.ERREUR, maj().verifier(jarEnPlace, null).etat());
        assertEquals(143, Jars.identite(jarEnPlace).build());
    }

    @Test
    void leDernierBuildEstLeNuméroLePlusGrandDeLaVersionLaPlusRécenteDeLaMêmeMajeure() throws Exception {
        com.google.gson.JsonElement projet = com.google.gson.JsonParser.parseString(
            "{\"versions\":[\"2.2.3\",\"2.2.5\",\"2.10.0\",\"3.0.0\"]}");
        MajFloodgate.Build b = MajFloodgate.dernierBuild(projet, v -> com.google.gson.JsonParser.parseString(
            v.equals("2.10.0") ? "{\"builds\":[]}" : "{\"builds\":[{\"build\":7,\"downloads\":{\"velocity\":{\"sha256\":\"AA\"}}},"
                + "{\"build\":9,\"downloads\":{\"spigot\":{\"sha256\":\"BB\"}}},"
                + "{\"build\":8,\"downloads\":{\"velocity\":{\"sha256\":\"CC\"}}}]}"), 2);
        // 2.10.0 n'a aucun build : on retombe sur 2.2.5, dont le build 9 n'a pas de jar Velocity
        assertEquals("2.2.5", b.version());
        assertEquals(8, b.id());
        assertEquals("cc", b.sha256());
        assertTrue(b.plusRecentQue("2.2.5", 7));
        assertFalse(b.plusRecentQue("2.2.5", 8));
        assertTrue(b.plusRecentQue("2.2.4", 99));
    }
}
