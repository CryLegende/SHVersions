package org.Cry_Legende.sHVersions;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.IntPredicate;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Remplace le jar du proxy par le premier build de Velocity qui connaît la dernière version de Minecraft, quand celui
 * en place ne la connaît pas. Tout passe par des fichiers du dossier du plugin, effacés à la fin de chaque recherche.
 */
final class MiseAJour {

    static final String MANIFESTE = "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json";
    static final String PROJET = "https://fill.papermc.io/v3/projects/velocity";
    /** Identifiant générique : aucune information sur le serveur dans les requêtes. */
    private static final String AGENT = "velocity-version-check/1.0";
    private static final String CLASSE_VERSIONS = "com/velocitypowered/api/network/ProtocolVersion.class";
    private static final Pattern BUILD = Pattern.compile("-b(\\d+)\\)");
    private static final int DEMARRAGE_SECONDES = 90;

    enum Etat { A_JOUR, EN_ATTENTE, POSE, ERREUR }

    /** Version du proxy en place, lue dans « 4.3.2-SNAPSHOT (git-e9292c9f-b56) ». */
    record VersionVelocity(String version, int build) {

        static VersionVelocity lire(String texte) {
            String t = texte == null ? "" : texte.trim();
            int parenthese = t.indexOf(" (");
            String version = parenthese < 0 ? t : t.substring(0, parenthese).trim();
            Matcher m = BUILD.matcher(t);
            return new VersionVelocity(version, m.find() ? Integer.parseInt(m.group(1)) : -1);
        }

        /** Premier nombre de la version (4 pour 4.3.2-SNAPSHOT), -1 s'il n'y en a pas. */
        int majeure() {
            Matcher m = Pattern.compile("^(\\d+)").matcher(version);
            return m.find() ? Integer.parseInt(m.group(1)) : -1;
        }
    }

    record Build(String version, int id, String canal, String url, String sha256) {

        String nom() {
            return version + " b" + id;
        }

        boolean plusRecentQue(VersionVelocity enPlace) {
            int c = COMPARER_VERSIONS.compare(version, enPlace.version());
            return c > 0 || (c == 0 && enPlace.build() >= 0 && id > enPlace.build());
        }
    }

    /**
     * Résultat d'une recherche.
     *
     * @param sortie dernière version de Minecraft ({@code null} si la recherche n'a pas pu la lire)
     * @param build  build posé (POSE) ou dernier build examiné (EN_ATTENTE), sinon {@code null}
     * @param detail explication pour la console et /shversions status
     */
    record Bilan(Instant quand, Etat etat, String sortie, Build build, String detail) {
    }

    /** Ordre des versions de Velocity : 4.10.0 > 4.3.2-SNAPSHOT > 4.3.1 ; une version finale passe avant sa préversion. */
    static final Comparator<String> COMPARER_VERSIONS = Versions.ORDRE;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15))
        .followRedirects(HttpClient.Redirect.NORMAL).build();
    private final Path dossier;
    /** Protocole de chaque version de Minecraft déjà lue (un jar du client par version et par démarrage du proxy). */
    private final Map<String, Integer> protocoles = new ConcurrentHashMap<>();
    /** Builds qui ont raté leur test de démarrage : pas retentés avant le prochain démarrage du proxy. */
    private final Set<String> rates = ConcurrentHashMap.newKeySet();
    private volatile Build pose;

    /** @param dossier dossier de travail du plugin, vidé à chaque recherche */
    MiseAJour(Path dossier) {
        this.dossier = dossier;
    }

    /**
     * @param jarEnPlace    jar du proxy à remplacer
     * @param enPlace       version du proxy en place
     * @param connaitNom    le proxy en place connaît ce nom de version de Minecraft
     * @param connaitProto  le proxy en place connaît ce numéro de protocole
     * @param canaux        canaux de PaperMC acceptés (STABLE, BETA...)
     * @param testDemarrage démarre le nouveau jar à vide avant de le poser
     */
    Bilan verifier(Path jarEnPlace, VersionVelocity enPlace, Predicate<String> connaitNom, IntPredicate connaitProto,
                   Set<String> canaux, boolean testDemarrage) throws IOException, InterruptedException {
        JsonObject manifeste = json(MANIFESTE).getAsJsonObject();
        String sortie = manifeste.getAsJsonObject("latest").get("release").getAsString();
        if (connaitNom.test(sortie)) {
            return bilan(Etat.A_JOUR, sortie, null, "le proxy connaît Minecraft " + sortie);
        }
        Integer protocole = protocoles.get(sortie);
        if (protocole == null) {
            protocole = protocoleDe(manifeste, sortie);
            protocoles.put(sortie, protocole);
        }
        if (connaitProto.test(protocole)) {
            return bilan(Etat.A_JOUR, sortie, null, "le proxy connaît le protocole " + protocole + " de " + sortie);
        }
        if (enPlace.majeure() < 0) {
            return bilan(Etat.ERREUR, sortie, null, "version du proxy illisible : " + enPlace.version());
        }
        Build build = dernierBuild(enPlace.majeure(), canaux);
        Build dejaPose = pose;
        if (dejaPose != null && build != null && dejaPose.equals(build) && build.sha256().equalsIgnoreCase(sha256(jarEnPlace))) {
            return bilan(Etat.POSE, sortie, build, "déjà posé, en service au prochain redémarrage");
        }
        if (build == null || !build.plusRecentQue(enPlace)) {
            return bilan(Etat.EN_ATTENTE, sortie, build, "aucun build de Velocity " + enPlace.majeure()
                + ".x plus récent que " + enPlace.version() + (enPlace.build() >= 0 ? " b" + enPlace.build() : ""));
        }
        if (rates.contains(build.nom())) {
            return bilan(Etat.EN_ATTENTE, sortie, build, build.nom() + " a raté son test de démarrage");
        }
        nettoyer();
        try {
            Path jar = telecharger(build);
            if (!connait(jar, sortie)) {
                return bilan(Etat.EN_ATTENTE, sortie, build, build.nom() + " ne connaît pas encore " + sortie);
            }
            String test = "";
            if (testDemarrage) {
                long debut = System.nanoTime();
                String erreur = testerDemarrage(jar);
                if (erreur != null) {
                    rates.add(build.nom());
                    return bilan(Etat.ERREUR, sortie, build, "test de démarrage raté : " + erreur);
                }
                test = String.format(Locale.FRANCE, ", démarré à vide en %.1f s", (System.nanoTime() - debut) / 1e9);
            }
            poser(jar, jarEnPlace);
            pose = build;
            return bilan(Etat.POSE, sortie, build, "posé à la place de " + jarEnPlace.getFileName() + test);
        } finally {
            nettoyer();
        }
    }

    private static Bilan bilan(Etat etat, String sortie, Build build, String detail) {
        return new Bilan(Instant.now(), etat, sortie, build, detail);
    }

    // ------------------------------------------------------------------ Minecraft

    /** Numéro de protocole d'une version, lu dans le version.json du jar du client (vérifié par son SHA-1). */
    private int protocoleDe(JsonObject manifeste, String sortie) throws IOException, InterruptedException {
        String url = null;
        for (JsonElement v : manifeste.getAsJsonArray("versions")) {
            if (sortie.equals(v.getAsJsonObject().get("id").getAsString())) {
                url = v.getAsJsonObject().get("url").getAsString();
                break;
            }
        }
        if (url == null) {
            throw new IOException(sortie + " absente du manifeste de Mojang");
        }
        JsonObject client = json(url).getAsJsonObject().getAsJsonObject("downloads").getAsJsonObject("client");
        Path jar = dossier.resolve("client-" + sortie + ".jar");
        try {
            Files.createDirectories(dossier);
            String sha1 = telecharger(client.get("url").getAsString(), jar, "SHA-1");
            if (!sha1.equalsIgnoreCase(client.get("sha1").getAsString())) {
                throw new IOException("empreinte du client " + sortie + " différente");
            }
            try (ZipFile zip = new ZipFile(jar.toFile())) {
                ZipEntry entree = zip.getEntry("version.json");
                if (entree == null) {
                    throw new IOException("version.json absent du client " + sortie);
                }
                try (InputStream in = zip.getInputStream(entree)) {
                    return JsonParser.parseString(new String(in.readAllBytes(), StandardCharsets.UTF_8))
                        .getAsJsonObject().get("protocol_version").getAsInt();
                }
            }
        } finally {
            Files.deleteIfExists(jar);
        }
    }

    // ------------------------------------------------------------------ PaperMC

    /** Dernier build d'un canal accepté, dans la version la plus récente de la même version majeure. */
    Build dernierBuild(int majeure, Set<String> canaux) throws IOException, InterruptedException {
        JsonObject familles = json(PROJET).getAsJsonObject().getAsJsonObject("versions");
        List<String> versions = new ArrayList<>();
        for (Map.Entry<String, JsonElement> famille : familles.entrySet()) {
            for (JsonElement v : famille.getValue().getAsJsonArray()) {
                String version = v.getAsString();
                if (version.startsWith(majeure + ".")) {
                    versions.add(version);
                }
            }
        }
        versions.sort(COMPARER_VERSIONS.reversed());
        for (String version : versions) {
            JsonArray builds = json(PROJET + "/versions/" + version + "/builds").getAsJsonArray();
            Build meilleur = null;
            for (JsonElement e : builds) {
                JsonObject b = e.getAsJsonObject();
                String canal = b.get("channel").getAsString().toUpperCase(Locale.ROOT);
                JsonObject serveur = b.getAsJsonObject("downloads").getAsJsonObject("server:default");
                if (!canaux.contains(canal) || serveur == null) {
                    continue;
                }
                Build candidat = new Build(version, b.get("id").getAsInt(), canal, serveur.get("url").getAsString(),
                    serveur.getAsJsonObject("checksums").get("sha256").getAsString());
                if (meilleur == null || candidat.id() > meilleur.id()) {
                    meilleur = candidat;
                }
            }
            if (meilleur != null) {
                return meilleur;
            }
        }
        return null;
    }

    private Path telecharger(Build build) throws IOException, InterruptedException {
        Files.createDirectories(dossier);
        Path jar = dossier.resolve("velocity-" + build.version() + "-" + build.id() + ".jar");
        String sha256 = telecharger(build.url(), jar, "SHA-256");
        if (!sha256.equalsIgnoreCase(build.sha256())) {
            throw new IOException("empreinte de " + build.nom() + " différente de celle de PaperMC");
        }
        return jar;
    }

    // ------------------------------------------------------------------ jar

    /** Le jar de Velocity connaît ce nom de version de Minecraft (chaîne de sa classe ProtocolVersion). */
    static boolean connait(Path jar, String nom) throws IOException {
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            ZipEntry entree = zip.getEntry(CLASSE_VERSIONS);
            if (entree == null) {
                throw new IOException("pas un jar de Velocity");
            }
            try (InputStream in = zip.getInputStream(entree)) {
                return chainesDeClasse(in.readAllBytes()).contains(nom);
            }
        }
    }

    /** Chaînes de la table des constantes d'une classe Java, lues sans charger la classe. */
    static Set<String> chainesDeClasse(byte[] classe) throws IOException {
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(classe));
        if (in.readInt() != 0xCAFEBABE) {
            throw new IOException("pas une classe Java");
        }
        in.readUnsignedShort();
        in.readUnsignedShort();
        int nombre = in.readUnsignedShort();
        Set<String> chaines = new HashSet<>();
        for (int i = 1; i < nombre; i++) {
            int tag = in.readUnsignedByte();
            switch (tag) {
                case 1 -> chaines.add(in.readUTF());
                case 3, 4 -> in.skipNBytes(4);
                case 5, 6 -> {
                    in.skipNBytes(8);
                    i++;
                }
                case 7, 8, 16, 19, 20 -> in.skipNBytes(2);
                case 9, 10, 11, 12, 17, 18 -> in.skipNBytes(4);
                case 15 -> in.skipNBytes(3);
                default -> throw new IOException("constante de type " + tag + " inconnue");
            }
        }
        return chaines;
    }

    /**
     * Démarre le jar sans plugin sur un port local libre, attend « Done », puis l'arrête.
     *
     * @return {@code null} si le proxy a démarré, sinon ce qui s'est passé
     */
    String testerDemarrage(Path jar) throws IOException, InterruptedException {
        return testerDemarrage(jar, List.of(), null);
    }

    /**
     * Démarre le jar du proxy sur un port local libre avec seulement ces plugins, attend « Done », puis l'arrête.
     *
     * @param plugins      jars de plugins mis dans plugins/ du proxy jetable, sous leur nom de fichier
     * @param chargeAttendu identifiant d'un plugin que le proxy doit dire avoir chargé ({@code null} : aucun)
     * @return {@code null} si le proxy a démarré (et chargé le plugin attendu), sinon ce qui s'est passé
     */
    String testerDemarrage(Path jar, List<Path> plugins, String chargeAttendu) throws IOException, InterruptedException {
        Path test = dossier.resolve("test-demarrage");
        supprimer(test);
        Files.createDirectories(test.resolve("plugins").resolve("bStats"));
        for (Path plugin : plugins) {
            Files.copy(plugin, test.resolve("plugins").resolve(plugin.getFileName().toString()));
        }
        int port;
        try (ServerSocket libre = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            port = libre.getLocalPort();
        }
        Files.writeString(test.resolve("velocity.toml"), """
            bind = "127.0.0.1:%d"
            online-mode = false

            [servers]
            test = "127.0.0.1:1"
            try = ["test"]

            [forced-hosts]

            [query]
            enabled = false
            """.formatted(port), StandardCharsets.UTF_8);
        Files.writeString(test.resolve("plugins").resolve("bStats").resolve("config.txt"),
            "enabled=false\nlog-errors=false\nlog-sent-data=false\nlog-response-status-text=false\n");
        List<String> commande = new ArrayList<>();
        Path nice = Path.of("/usr/bin/nice");
        if (Files.isExecutable(nice)) {
            commande.addAll(List.of(nice.toString(), "-n", "10"));
        }
        commande.addAll(List.of(ProcessHandle.current().info().command().orElse("java"), "-Xms64M", "-Xmx256M",
            "-jar", jar.toAbsolutePath().toString()));
        Process process = new ProcessBuilder(commande).directory(test.toFile()).redirectErrorStream(true).start();
        CountDownLatch pret = new CountDownLatch(1);
        java.util.concurrent.atomic.AtomicBoolean charge = new java.util.concurrent.atomic.AtomicBoolean(chargeAttendu == null);
        String motif = chargeAttendu == null ? "" : "loaded plugin " + chargeAttendu.toLowerCase(Locale.ROOT);
        Deque<String> dernieres = new ArrayDeque<>();
        Thread lecteur = Thread.ofVirtual().start(() -> {
            try (var lignes = process.inputReader(StandardCharsets.UTF_8)) {
                String ligne;
                while ((ligne = lignes.readLine()) != null) {
                    synchronized (dernieres) {
                        dernieres.addLast(ligne);
                        if (dernieres.size() > 8) {
                            dernieres.removeFirst();
                        }
                    }
                    if (!motif.isEmpty() && ligne.toLowerCase(Locale.ROOT).contains(motif)) {
                        charge.set(true);
                    }
                    if (ligne.contains("Done (")) {
                        pret.countDown();
                    }
                }
            } catch (IOException e) {
                // Le processus est terminé
            }
        });
        try {
            boolean demarre = pret.await(DEMARRAGE_SECONDES, TimeUnit.SECONDS) && process.isAlive();
            if (process.isAlive()) {
                try (OutputStream entree = process.getOutputStream()) {
                    entree.write("end\n".getBytes(StandardCharsets.UTF_8));
                } catch (IOException e) {
                    // Arrêté de force plus bas
                }
                if (!process.waitFor(20, TimeUnit.SECONDS)) {
                    process.destroyForcibly().waitFor(10, TimeUnit.SECONDS);
                }
            }
            lecteur.join(2000);
            if (demarre && charge.get()) {
                return null;
            }
            if (demarre) {
                synchronized (dernieres) {
                    return "démarré mais le plugin " + chargeAttendu + " n'est pas chargé : "
                        + String.join(" | ", dernieres);
                }
            }
            synchronized (dernieres) {
                return (process.isAlive() ? "pas prêt en " + DEMARRAGE_SECONDES + " s" : "arrêté (code "
                    + process.exitValue() + ")") + " : " + String.join(" | ", dernieres);
            }
        } finally {
            if (process.isAlive()) {
                process.destroyForcibly();
            }
            supprimer(test);
        }
    }

    /**
     * Remplace le jar en place d'un coup (renommage dans le même dossier) : le proxy qui tourne garde l'ancien fichier
     * ouvert, le prochain démarrage prend le nouveau. Droits et propriétaire de l'ancien jar gardés.
     */
    static void poser(Path nouveau, Path enPlace) throws IOException {
        Path temporaire = enPlace.resolveSibling("." + enPlace.getFileName() + ".maj");
        try {
            Files.copy(nouveau, temporaire, StandardCopyOption.REPLACE_EXISTING);
            PosixFileAttributeView vue = Files.getFileAttributeView(temporaire, PosixFileAttributeView.class);
            if (vue != null) {
                PosixFileAttributes ancien = Files.readAttributes(enPlace, PosixFileAttributes.class);
                vue.setPermissions(ancien.permissions());
                try {
                    vue.setOwner(ancien.owner());
                    vue.setGroup(ancien.group());
                } catch (IOException | SecurityException e) {
                    // Sans droit de changer de propriétaire, le fichier est au processus du proxy
                }
            }
            Files.move(temporaire, enPlace, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporaire);
        }
    }

    static String sha256(Path fichier) throws IOException {
        try (InputStream in = Files.newInputStream(fichier)) {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] tampon = new byte[1 << 16];
            int lus;
            while ((lus = in.read(tampon)) > 0) {
                md.update(tampon, 0, lus);
            }
            return HexFormat.of().formatHex(md.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
    }

    // ------------------------------------------------------------------ HTTP et fichiers

    private JsonElement json(String url) throws IOException, InterruptedException {
        HttpResponse<String> reponse = http.send(requete(url), HttpResponse.BodyHandlers.ofString());
        if (reponse.statusCode() != 200) {
            throw new IOException(url + " : HTTP " + reponse.statusCode());
        }
        try {
            return JsonParser.parseString(reponse.body());
        } catch (RuntimeException e) {
            throw new IOException(url + " : réponse illisible");
        }
    }

    /** Écrit le fichier en calculant son empreinte au passage. */
    private String telecharger(String url, Path cible, String algorithme) throws IOException, InterruptedException {
        HttpResponse<InputStream> reponse = http.send(requete(url), HttpResponse.BodyHandlers.ofInputStream());
        try (InputStream in = reponse.body(); OutputStream out = Files.newOutputStream(cible)) {
            if (reponse.statusCode() != 200) {
                throw new IOException(url + " : HTTP " + reponse.statusCode());
            }
            MessageDigest md = MessageDigest.getInstance(algorithme);
            byte[] tampon = new byte[1 << 16];
            int lus;
            while ((lus = in.read(tampon)) > 0) {
                md.update(tampon, 0, lus);
                out.write(tampon, 0, lus);
            }
            return HexFormat.of().formatHex(md.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
    }

    private static HttpRequest requete(String url) {
        return HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofMinutes(3)).header("User-Agent", AGENT)
            .GET().build();
    }

    /** Vide le dossier de travail : aucun jar téléchargé ne reste après une recherche. */
    void nettoyer() throws IOException {
        supprimer(dossier);
    }

    private static void supprimer(Path chemin) throws IOException {
        if (Files.notExists(chemin)) {
            return;
        }
        try (Stream<Path> tout = Files.walk(chemin)) {
            for (Path p : tout.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(p);
            }
        }
    }

    private static int nombre(String texte) {
        try {
            return Integer.parseInt(texte);
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
