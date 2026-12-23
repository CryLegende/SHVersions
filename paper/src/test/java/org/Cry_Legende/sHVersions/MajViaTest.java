package org.Cry_Legende.sHVersions;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.OutputStream;
import java.lang.classfile.ClassFile;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** La recherche complète, contre un faux Hangar sur cette machine. */
class MajViaTest {

    @TempDir
    Path dossier;

    private HttpServer hangar;
    private String base;
    /** Jar servi pour chaque projet et version : projet/version -> contenu. */
    private final Map<String, byte[]> jars = new HashMap<>();
    /** Empreintes annoncées par le faux Hangar quand elles diffèrent du contenu servi. */
    private final Map<String, String> fausseEmpreinte = new HashMap<>();
    private final Map<String, List<String>> versionsParProjet = new HashMap<>();
    private Path plugins;
    private Path travail;
    private Memoire memoire;
    private MajVia.Essayeur essayeur;
    private Instant maintenant = Instant.parse("2026-12-24T02:40:00Z");
    private final Clock horloge = new Clock() {
        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return Clock.fixed(maintenant, zone);
        }

        @Override
        public Instant instant() {
            return maintenant;
        }
    };

    /** Jar de Via : un plugin.yml et quelques classes. */
    static byte[] jar(String nom, String version, String code, String build) throws IOException {
        var sortie = new java.io.ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(sortie)) {
            Map<String, String> entrees = new TreeMap<>(Map.of("plugin.yml", "name: " + nom + "\nversion: \"" + version + "\"\n",
                "com/via/Code.class", code, "com/via/util/VersionInfo.class", build));
            for (Map.Entry<String, String> e : entrees.entrySet()) {
                zip.putNextEntry(new ZipEntry(e.getKey()));
                zip.write(e.getKey().endsWith(".class") ? classe(e.getKey().replace(".class", ""), e.getValue(), nom)
                    : e.getValue().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        return sortie.toByteArray();
    }

    /**
     * Vraie classe qui porte ce texte. Celle de ViaBackwards appelle com.viaversion.Api.appel, que ViaVersion a, sauf
     * quand son texte contient « incompatible ».
     */
    private static byte[] classe(String nom, String texte, String plugin) {
        ClassDesc vide = ClassDesc.of("com.viaversion.Api");
        MethodTypeDesc rien = MethodTypeDesc.of(ConstantDescs.CD_void);
        boolean api = nom.endsWith("Code") && plugin.equals("ViaVersion");
        return ClassFile.of().build(api ? vide : ClassDesc.ofInternalName(nom), c -> {
            c.withField("texte", ConstantDescs.CD_String, f -> f.withFlags(ClassFile.ACC_STATIC | ClassFile.ACC_FINAL)
                .with(java.lang.classfile.attribute.ConstantValueAttribute.of(texte)));
            if (api && !texte.contains("incompatible")) {
                c.withMethodBody("appel", rien, ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC, code -> code.return_());
            }
            if (nom.endsWith("Code") && plugin.equals("ViaBackwards")) {
                c.withMethodBody("lancer", rien, ClassFile.ACC_STATIC, code -> code.invokestatic(vide, "appel", rien).return_());
            }
        });
    }

    private static String sha(byte[] contenu) {
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(contenu));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
    }

    private String version(String projet, String nom, String canal) {
        byte[] contenu = jars.get(projet + "/" + nom);
        String empreinte = fausseEmpreinte.getOrDefault(projet + "/" + nom, sha(contenu));
        return "{\"name\":\"" + nom + "\",\"channel\":{\"name\":\"" + canal + "\"},\"downloads\":{\"PAPER\":{"
            + "\"fileInfo\":{\"name\":\"" + projet + "-" + nom + ".jar\",\"sizeBytes\":" + contenu.length
            + ",\"sha256Hash\":\"" + empreinte + "\"},\"downloadUrl\":\"" + base + "/dl/" + projet + "/" + nom + ".jar\"}}}";
    }

    @BeforeEach
    void demarrer() throws IOException {
        hangar = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        base = "http://127.0.0.1:" + hangar.getAddress().getPort();
        hangar.createContext("/", ex -> {
            String chemin = ex.getRequestURI().getPath();
            byte[] reponse;
            int code = 200;
            String[] morceaux = chemin.split("/");
            if (chemin.startsWith("/dl/")) {
                reponse = jars.get(morceaux[2] + "/" + morceaux[3].replace(".jar", ""));
            } else if (chemin.matches("/api/v1/projects/[^/]+/versions")) {
                String projet = morceaux[4];
                String canal = ex.getRequestURI().getQuery().replaceAll(".*channel=([A-Za-z]+).*", "$1");
                StringBuilder json = new StringBuilder("{\"result\":[");
                boolean premier = true;
                for (String v : versionsParProjet.getOrDefault(projet, List.of())) {
                    boolean snapshot = v.contains("SNAPSHOT");
                    if (snapshot != canal.equals("Snapshot")) {
                        continue;
                    }
                    json.append(premier ? "" : ",").append(version(projet, v, canal));
                    premier = false;
                }
                reponse = json.append("]}").toString().getBytes(StandardCharsets.UTF_8);
            } else if (chemin.matches("/api/v1/projects/[^/]+/versions/[^/]+")) {
                String projet = morceaux[4];
                if (jars.containsKey(projet + "/" + morceaux[6])) {
                    reponse = version(projet, morceaux[6], "Release").getBytes(StandardCharsets.UTF_8);
                } else {
                    reponse = new byte[0];
                    code = 404;
                }
            } else {
                reponse = new byte[0];
                code = 404;
            }
            ex.sendResponseHeaders(code, code == 200 ? reponse.length : -1);
            if (code == 200) {
                try (OutputStream out = ex.getResponseBody()) {
                    out.write(reponse);
                }
            }
            ex.close();
        });
        hangar.start();
        plugins = Files.createDirectories(dossier.resolve("plugins"));
        travail = plugins.resolve("SHVersions").resolve("travail");
        memoire = new Memoire(plugins.resolve("SHVersions").resolve("etat.yml"));
    }

    @AfterEach
    void arreter() {
        hangar.stop(0);
    }

    /** Le faux Hangar publie ces versions des deux plugins (canal Release, sauf les -SNAPSHOT). */
    private void publier(String... versions) throws IOException {
        for (String projet : List.of("ViaVersion", "ViaBackwards")) {
            for (String v : versions) {
                jars.put(projet + "/" + v, jar(projet, v, "code " + v, "build officiel " + v));
            }
            versionsParProjet.put(projet, List.of(versions));
        }
    }

    private void installer(String fichier, byte[] contenu) throws IOException {
        Files.write(plugins.resolve(fichier), contenu);
    }

    private MajVia maj(String... canaux) {
        Reglages r = new Reglages(true, 0, 360, canaux.length == 0 ? List.of("Release") : List.of(canaux), true, List.of("VersionInfo.class"), base + "/api/v1",
            Set.of("127.0.0.1"), 10_000_000, "essai", java.time.ZoneId.of("Europe/Paris"), "", "SkyHand", Map.of(), null, 5, false, "", 3);
        return new MajVia(plugins, travail, r, memoire, precedents(), essayeur, horloge);
    }

    private Precedents precedents() {
        return new Precedents(plugins.resolve("SHVersions"), memoire);
    }

    /** Un essai qui refuse ces versions de ViaVersion et note tout ce qu'on lui donne. */
    private MajVia.Essayeur essai(boolean heure, List<String> essayees, String... refusees) {
        return new MajVia.Essayeur() {
            @Override
            public boolean permis(java.time.LocalTime maintenant) {
                return heure;
            }

            @Override
            public Essai.Echec essayer(Path via, Path backwards, Path viaEnPlace, Path backwardsEnPlace) {
                essayees.add(versionDe(via) + " + " + versionDe(backwards) + " contre " + versionDe(viaEnPlace));
                return List.of(refusees).contains(versionDe(via)) ? new Essai.Echec("arrêté tout seul", false) : null;
            }
        };
    }

    /** Une nuit où tout nouveau ViaVersion dépasse le délai. */
    private MajVia.Essayeur nuitChargee(List<String> essayees) {
        MajVia.Essayeur normale = essai(true, essayees);
        return new MajVia.Essayeur() {
            @Override
            public boolean permis(java.time.LocalTime heure) {
                return normale.permis(heure);
            }

            @Override
            public Essai.Echec essayer(Path via, Path backwards, Path viaEnPlace, Path backwardsEnPlace) throws IOException, InterruptedException {
                normale.essayer(via, backwards, viaEnPlace, backwardsEnPlace);
                return new Essai.Echec("pas prêt en 60 s", true);
            }
        };
    }

    private String versionDe(Path jar) {
        return Jars.identite(jar).version();
    }

    @Test
    void leJarOfficielEstRemplacéPourLesDeuxSousLeNomDuJarEnPlaceDansUpdate() throws Exception {
        publier("5.13.2", "5.13.0");
        installer("ViaVersion.jar", jars.get("ViaVersion/5.13.0"));
        installer("ViaBackwards.jar", jars.get("ViaBackwards/5.13.0"));
        MajVia.Bilan b = maj().verifier();
        assertEquals(MajVia.Etat.POSE, b.etat(), b.detail());
        assertEquals("5.13.2", b.cible());
        assertEquals(List.of("ViaVersion 5.13.2", "ViaBackwards 5.13.2"), b.poses());
        assertEquals("5.13.2", versionDe(plugins.resolve("update/ViaVersion.jar")));
        assertEquals("5.13.2", versionDe(plugins.resolve("update/ViaBackwards.jar")));
        // Les jars en place ne bougent pas avant le démarrage, et le dossier de travail est vide
        assertEquals("5.13.0", versionDe(plugins.resolve("ViaVersion.jar")));
        assertFalse(Files.exists(travail) && Files.list(travail).findAny().isPresent());
        // Une deuxième recherche voit ce qui attend le démarrage et ne repose rien
        MajVia.Bilan encore = maj().verifier();
        assertEquals(MajVia.Etat.A_JOUR, encore.etat());
        assertTrue(encore.detail().contains("posé, actif au prochain démarrage"), encore.detail());
    }

    @Test
    void unJarBuildDifférentMaisMêmeCodeResteOfficiel() throws Exception {
        publier("5.13.2", "5.13.0");
        // Même code que l'officiel 5.13.0, seul le fichier d'informations de build change (Jenkins contre Hangar)
        installer("ViaVersion.jar", jar("ViaVersion", "5.13.0", "code 5.13.0", "build jenkins 1518"));
        installer("ViaBackwards.jar", jars.get("ViaBackwards/5.13.0"));
        assertEquals(MajVia.Etat.POSE, maj().verifier().etat());
    }

    @Test
    void unJarMaisonResteEnPlaceEtLeStaffEnEstPrévenuUneSeuleFois() throws Exception {
        publier("5.13.2", "5.13.0");
        installer("ViaVersion.jar", jar("ViaVersion", "5.13.0", "code SkyHand modifié", "build officiel 5.13.0"));
        installer("ViaBackwards.jar", jars.get("ViaBackwards/5.13.0"));
        MajVia.Bilan b = maj().verifier();
        assertEquals(MajVia.Etat.NON_OFFICIEL, b.etat());
        assertEquals("ViaVersion", b.plugin());
        assertTrue(b.annoncer());
        assertTrue(b.detail().contains("Code.class"), b.detail());
        assertFalse(Files.exists(plugins.resolve("update")), "rien n'est posé, pas même ViaBackwards");
        // Même jar au passage suivant et après un redémarrage : plus d'annonce
        assertFalse(maj().verifier().annoncer());
        memoire = new Memoire(plugins.resolve("SHVersions").resolve("etat.yml"));
        assertFalse(maj().verifier().annoncer());
    }

    @Test
    void uneVersionDeDéveloppementOuInconnueDeHangarNEstPasRemplacée() throws Exception {
        publier("5.13.2");
        installer("ViaVersion.jar", jar("ViaVersion", "5.13.3-SNAPSHOT", "x", "y"));
        installer("ViaBackwards.jar", jars.get("ViaBackwards/5.13.2"));
        // Plus récent que la dernière version publiée : rien à faire, et surtout pas de retour en arrière
        assertEquals(MajVia.Etat.A_JOUR, maj().verifier().etat());
        installer("ViaVersion.jar", jar("ViaVersion", "5.12.0", "x", "y"));
        installer("ViaBackwards.jar", jar("ViaBackwards", "5.12.0", "x", "y"));
        MajVia.Bilan b = maj().verifier();
        assertEquals(MajVia.Etat.NON_OFFICIEL, b.etat());
        assertTrue(b.detail().contains("inconnue de Hangar"), b.detail());
    }

    @Test
    void uneEmpreinteQuiNeCorrespondPasNePoseRien() throws Exception {
        publier("5.13.2", "5.13.0");
        fausseEmpreinte.put("ViaBackwards/5.13.2", "00".repeat(32));
        installer("ViaVersion.jar", jars.get("ViaVersion/5.13.0"));
        installer("ViaBackwards.jar", jars.get("ViaBackwards/5.13.0"));
        MajVia.Bilan b = maj().verifier();
        assertEquals(MajVia.Etat.ERREUR, b.etat());
        assertEquals("empreinte", b.plugin());
        assertTrue(b.annoncer());
        assertFalse(Files.exists(plugins.resolve("update")) && Files.list(plugins.resolve("update")).findAny().isPresent(),
            "aucun des deux jars n'est posé");
        assertFalse(maj().verifier().annoncer());
    }

    @Test
    void unViaVersionPlusRécentPasseSansAttendreViaBackwards() throws Exception {
        publier("5.13.0");
        jars.put("ViaVersion/5.13.2", jar("ViaVersion", "5.13.2", "code 5.13.2", "b"));
        versionsParProjet.put("ViaVersion", List.of("5.13.2", "5.13.0"));
        installer("ViaVersion.jar", jars.get("ViaVersion/5.13.0"));
        installer("ViaBackwards.jar", jars.get("ViaBackwards/5.13.0"));
        MajVia.Bilan b = maj().verifier();
        assertEquals(MajVia.Etat.POSE, b.etat(), b.detail());
        assertEquals(List.of("ViaVersion 5.13.2"), b.poses());
    }

    /** Les vraies sorties de décembre 2026 : ViaVersion en développement, ViaBackwards publié. */
    private void publierDeveloppement() throws IOException {
        publier("5.13.2");
        for (String build : List.of("+1171", "+1170")) {
            jars.put("ViaVersion/5.13.3-SNAPSHOT" + build, jar("ViaVersion", "5.13.3-SNAPSHOT", "code " + build, "b"));
        }
        versionsParProjet.put("ViaVersion", List.of("5.13.3-SNAPSHOT+1170", "5.13.2"));
        installer("ViaVersion.jar", jars.get("ViaVersion/5.13.2"));
        installer("ViaBackwards.jar", jars.get("ViaBackwards/5.13.2"));
    }

    private void redemarrer() throws IOException {
        for (String f : List.of("ViaVersion.jar", "ViaBackwards.jar")) {
            Path attente = plugins.resolve("update").resolve(f);
            if (Files.exists(attente)) {
                Files.move(attente, plugins.resolve(f), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
        }
        memoire = new Memoire(plugins.resolve("SHVersions").resolve("etat.yml"));
    }

    @Test
    void leCanalSnapshotSuitChaqueBuildEtNeReposeJamaisLeMême() throws Exception {
        publierDeveloppement();
        assertEquals(MajVia.Etat.A_JOUR, maj().verifier().etat(), "Release seul : rien de nouveau");
        assertEquals(List.of("ViaVersion 5.13.3-SNAPSHOT+1170"), maj("Release", "Snapshot").verifier().poses());
        assertEquals(MajVia.Etat.A_JOUR, maj("Release", "Snapshot").verifier().etat());
        redemarrer();
        assertEquals(MajVia.Etat.A_JOUR, maj("Release", "Snapshot").verifier().etat());
        // Le build suivant porte la même version dans le jar : seul le numéro de Hangar le distingue
        versionsParProjet.put("ViaVersion", List.of("5.13.3-SNAPSHOT+1171", "5.13.2"));
        assertEquals(List.of("ViaVersion 5.13.3-SNAPSHOT+1171"), maj("Release", "Snapshot").verifier().poses());
    }

    @Test
    void unViaVersionAuquelIlManqueCeQueViaBackwardsAppelleNEstPasPosé() throws Exception {
        publierDeveloppement();
        jars.put("ViaVersion/5.13.3-SNAPSHOT+1171", jar("ViaVersion", "5.13.3-SNAPSHOT", "incompatible", "b"));
        versionsParProjet.put("ViaVersion", List.of("5.13.3-SNAPSHOT+1171", "5.13.3-SNAPSHOT+1170", "5.13.2"));
        // Le build précédent, lui, va avec : c'est lui qui est posé
        assertEquals(List.of("ViaVersion 5.13.3-SNAPSHOT+1170"), maj("Release", "Snapshot").verifier().poses());
        versionsParProjet.put("ViaVersion", List.of("5.13.3-SNAPSHOT+1171", "5.13.2"));
        redemarrer();
        assertEquals(MajVia.Etat.A_JOUR, maj("Release", "Snapshot").verifier().etat());
    }

    @Test
    void unePaireQuiNaPasDémarréEstÉcartéeEtLaVersionPubliéeRevient() throws Exception {
        publierDeveloppement();
        maj("Release", "Snapshot").verifier();
        redemarrer();
        MajVia m = maj("Release", "Snapshot");
        m.signalerPanne();
        MajVia.Bilan b = m.verifier();
        assertEquals(MajVia.Etat.POSE, b.etat(), b.detail());
        assertEquals(List.of("ViaVersion 5.13.2"), b.poses());
        assertEquals(MajVia.Etat.A_JOUR, m.verifier().etat(), "une seule pose tant que le serveur n'a pas redémarré");
        redemarrer();
        assertEquals(MajVia.Etat.A_JOUR, maj("Release", "Snapshot").verifier().etat(), "la paire en panne n'est pas reprise");
    }

    @Test
    void sansViaVersionOuSansReseauRienNeCasse() throws Exception {
        publier("5.13.2");
        assertEquals(MajVia.Etat.ABSENT, maj().verifier().etat());
        installer("ViaVersion.jar", jar("ViaVersion", "5.13.0", "x", "y"));
        hangar.stop(0);
        assertEquals(MajVia.Etat.ERREUR, maj().verifier().etat());
    }

    @Test
    void deuxJarsDuMêmePluginSontUneErreurEtNeSontPasTouchés() throws Exception {
        publier("5.13.2", "5.13.0");
        installer("ViaVersion.jar", jars.get("ViaVersion/5.13.0"));
        installer("ViaVersion-copie.jar", jars.get("ViaVersion/5.13.0"));
        MajVia.Bilan b = maj().verifier();
        assertEquals(MajVia.Etat.ERREUR, b.etat());
        assertTrue(b.detail().contains("deux jars"), b.detail());
    }

    @Test
    void sansLaVérificationLeJarMaisonPlusAncienEstRemplacé() throws Exception {
        publier("5.13.2", "5.13.0");
        installer("ViaVersion.jar", jar("ViaVersion", "5.13.0", "code SkyHand modifié", "b"));
        installer("ViaBackwards.jar", jars.get("ViaBackwards/5.13.0"));
        Reglages r = new Reglages(true, 0, 360, List.of("Release"), false, List.of(), base + "/api/v1",
            Set.of("127.0.0.1"), 10_000_000, "essai", java.time.ZoneId.of("Europe/Paris"), "", "SkyHand", Map.of(), null, 5, false, "", 3);
        assertEquals(MajVia.Etat.POSE, new MajVia(plugins, travail, r, memoire, precedents(), null, horloge).verifier().etat());
    }

    @Test
    void uneVersionTrouvéeEnJournéeAttendLHeureDeSonEssai() throws Exception {
        publier("5.13.2", "5.13.0");
        installer("ViaVersion.jar", jars.get("ViaVersion/5.13.0"));
        installer("ViaBackwards.jar", jars.get("ViaBackwards/5.13.0"));
        List<String> essayees = new java.util.ArrayList<>();
        essayeur = essai(false, essayees);
        MajVia.Bilan b = maj().verifier();
        assertEquals(MajVia.Etat.TROUVE, b.etat());
        assertEquals("ViaVersion 5.13.2 et ViaBackwards 5.13.2", b.detail());
        assertEquals(List.of(), essayees);
        assertFalse(Files.exists(plugins.resolve("update")));
        essayeur = essai(true, essayees);
        assertEquals(MajVia.Etat.POSE, maj().verifier().etat());
        assertEquals(List.of("5.13.2 + 5.13.2 contre 5.13.0"), essayees);
    }

    @Test
    void unePaireQuiRateSonEssaiNEstJamaisPoséeNiReprise() throws Exception {
        publier("5.13.2", "5.13.0");
        installer("ViaVersion.jar", jars.get("ViaVersion/5.13.0"));
        installer("ViaBackwards.jar", jars.get("ViaBackwards/5.13.0"));
        List<String> essayees = new java.util.ArrayList<>();
        essayeur = essai(true, essayees, "5.13.2");
        MajVia.Bilan b = maj().verifier();
        assertEquals(MajVia.Etat.ESSAI_RATE, b.etat());
        assertTrue(b.annoncer() && b.detail().contains("ViaVersion 5.13.2 et ViaBackwards 5.13.2 : arrêté tout seul"), b.detail());
        assertEquals(2, essayees.size(), "le nouveau ViaVersion avec les deux ViaBackwards");
        assertFalse(Files.exists(plugins.resolve("update")));
        assertFalse(Files.exists(plugins.resolve("SHVersions/precedent")));
        memoire = new Memoire(plugins.resolve("SHVersions").resolve("etat.yml"));
        assertEquals(MajVia.Etat.A_JOUR, maj().verifier().etat());
        assertEquals(2, essayees.size(), "plus jamais essayée, même après un redémarrage");
    }

    /** Une seule paire possible : un nouveau ViaVersion avec le ViaBackwards en place. */
    private void publierUnNouveauViaVersion() throws IOException {
        publier("5.13.0");
        jars.put("ViaVersion/5.13.2", jar("ViaVersion", "5.13.2", "code 5.13.2", "b"));
        versionsParProjet.put("ViaVersion", List.of("5.13.2", "5.13.0"));
        installer("ViaVersion.jar", jars.get("ViaVersion/5.13.0"));
        installer("ViaBackwards.jar", jars.get("ViaBackwards/5.13.0"));
    }

    @Test
    void unePaireTropLenteUneNuitChargéeEstRéessayéeLaNuitSuivante() throws Exception {
        publierUnNouveauViaVersion();
        List<String> essayees = new java.util.ArrayList<>();
        essayeur = nuitChargee(essayees);
        MajVia.Bilan b = maj().verifier();
        assertEquals(MajVia.Etat.ESSAI_LENT, b.etat());
        assertEquals("ViaVersion 5.13.2 : pas prêt en 60 s", b.detail());
        assertFalse(b.annoncer(), "rien à faire pour le staff");
        assertFalse(Files.exists(plugins.resolve("update")));
        // La recherche suivante tombe la même nuit : la machine est encore chargée
        maintenant = maintenant.plus(Duration.ofHours(1));
        assertEquals(MajVia.Etat.ESSAI_LENT, maj().verifier().etat());
        assertEquals(1, essayees.size(), "un seul essai par nuit");
        // La nuit suivante, après le redémarrage du matin, elle démarre à temps
        maintenant = maintenant.plus(Duration.ofHours(23));
        memoire = new Memoire(plugins.resolve("SHVersions").resolve("etat.yml"));
        essayeur = essai(true, essayees);
        assertEquals(List.of("ViaVersion 5.13.2"), maj().verifier().poses());
        assertFalse(Files.readString(plugins.resolve("SHVersions/etat.yml")).contains("lente"), "plus rien à suivre");
    }

    @Test
    void troisNuitsTropLentesDeSuiteÉcartentLaPaire() throws Exception {
        publierUnNouveauViaVersion();
        List<String> essayees = new java.util.ArrayList<>();
        essayeur = nuitChargee(essayees);
        for (int nuit = 1; nuit <= 2; nuit++) {
            assertEquals(MajVia.Etat.ESSAI_LENT, maj().verifier().etat(), "nuit " + nuit);
            maintenant = maintenant.plus(Duration.ofDays(1));
            memoire = new Memoire(plugins.resolve("SHVersions").resolve("etat.yml"));
        }
        MajVia.Bilan b = maj().verifier();
        assertEquals(MajVia.Etat.ESSAI_RATE, b.etat());
        assertEquals("ViaVersion 5.13.2 : pas prêt en 60 s, 3 nuits de suite", b.detail());
        assertTrue(b.annoncer());
        maintenant = maintenant.plus(Duration.ofDays(1));
        assertEquals(MajVia.Etat.A_JOUR, maj().verifier().etat());
        assertEquals(3, essayees.size(), "plus jamais essayée");
    }

    @Test
    void uneNuitOùMêmeLaPaireEnPlaceEstTropLenteNeCompteePas() throws Exception {
        publierUnNouveauViaVersion();
        List<String> essayees = new java.util.ArrayList<>();
        MajVia.Essayeur chargee = nuitChargee(essayees);
        essayeur = new MajVia.Essayeur() {
            @Override
            public boolean permis(java.time.LocalTime heure) {
                return true;
            }

            @Override
            public Essai.Echec essayer(Path via, Path backwards, Path viaEnPlace, Path backwardsEnPlace) throws IOException {
                throw new Essai.ImpossibleException("le serveur jetable est trop lent à démarrer");
            }
        };
        for (int nuit = 1; nuit <= 5; nuit++) {
            assertEquals(MajVia.Etat.ERREUR, maj().verifier().etat(), "nuit " + nuit);
            maintenant = maintenant.plus(Duration.ofDays(1));
        }
        essayeur = chargee;
        assertEquals(MajVia.Etat.ESSAI_LENT, maj().verifier().etat(), "première vraie lenteur");
    }

    @Test
    void laVersionDAvantEstGardéePuisRevientEtLaFautiveNEstPlusReprise() throws Exception {
        publier("5.13.2", "5.13.0");
        installer("ViaVersion.jar", jars.get("ViaVersion/5.13.0"));
        installer("ViaBackwards.jar", jars.get("ViaBackwards/5.13.0"));
        assertEquals(MajVia.Etat.POSE, maj().verifier().etat());
        assertEquals("5.13.0", versionDe(precedents().jar("ViaVersion")));
        assertFalse(Precedents.enPlace(precedents().attente("ViaVersion")), "pas encore en service");
        redemarrer();
        List<Precedents.Attente> attentes = precedents().attentes("ViaVersion", "ViaBackwards");
        assertEquals(2, attentes.size());
        assertTrue(attentes.stream().allMatch(Precedents::enPlace));
        assertEquals("5.13.0", attentes.getFirst().avant());

        MajVia.revenir(precedents(), attentes);
        assertEquals("5.13.0", versionDe(plugins.resolve("update/ViaVersion.jar")));
        assertEquals("5.13.0", versionDe(plugins.resolve("update/ViaBackwards.jar")));
        assertEquals(List.of(), precedents().attentes("ViaVersion", "ViaBackwards"));
        assertFalse(Files.exists(plugins.resolve("SHVersions/precedent")), "plus rien n'est gardé");
        redemarrer();
        assertEquals("5.13.0", versionDe(plugins.resolve("ViaVersion.jar")));
        assertEquals(MajVia.Etat.A_JOUR, maj().verifier().etat(), "la 5.13.2 n'est plus jamais reprise");
    }

    @Test
    void uneDeuxièmePoseAvantLeDémarrageGardeToujoursLaVersionQuiMarche() throws Exception {
        publierDeveloppement();
        maj("Release", "Snapshot").verifier();
        versionsParProjet.put("ViaVersion", List.of("5.13.3-SNAPSHOT+1171", "5.13.2"));
        assertEquals(List.of("ViaVersion 5.13.3-SNAPSHOT+1171"), maj("Release", "Snapshot").verifier().poses());
        assertEquals("5.13.2", versionDe(precedents().jar("ViaVersion")));
        Precedents.Attente a = precedents().attente("ViaVersion");
        assertEquals("5.13.3-SNAPSHOT+1171", a.version());
        assertEquals("5.13.2", a.avant());
        redemarrer();
        assertTrue(Precedents.enPlace(precedents().attente("ViaVersion")));
    }
}
