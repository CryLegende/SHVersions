package org.Cry_Legende.sHVersions;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.IntPredicate;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Remplace le jar du proxy par le premier build de Velocity qui connaît la dernière version de Minecraft, quand celui
 * en place ne la connaît pas. Il est essayé avec nos plugins ({@link EssaiProxy}) avant d'être posé, et le jar en place est
 * gardé jusqu'à ce que le nouveau ait tenu un vrai démarrage ({@link Precedents}).
 */
final class MiseAJour {

    /** Nom de Velocity dans {@link Precedents}. */
    static final String VELOCITY = "Velocity";
    /** Taille maximale d'un jar : le client de Minecraft et Velocity en font quelques dizaines. */
    private static final long TAILLE_MAX = 256L * 1024 * 1024;
    private static final String CLASSE_VERSIONS = "com/velocitypowered/api/network/ProtocolVersion.class";
    private static final Pattern BUILD = Pattern.compile("-b(\\d+)\\)");

    enum Etat { A_JOUR, EN_ATTENTE, POSE, ESSAI_RATE, ERREUR }

    /** Version du proxy en place, lue dans « 4.3.2-SNAPSHOT (git-e9292c9f-b56) ». */
    record VersionVelocity(String version, int build) {

        static VersionVelocity lire(String texte) {
            String t = texte == null ? "" : texte.trim();
            int parenthese = t.indexOf(" (");
            String version = parenthese < 0 ? t : t.substring(0, parenthese).trim();
            Matcher m = BUILD.matcher(t);
            return new VersionVelocity(version, m.find() ? Integer.parseInt(m.group(1)) : -1);
        }

        String nom() {
            return build < 0 ? version : version + " b" + build;
        }

        /** Premier nombre de la version (4 pour 4.3.2-SNAPSHOT), -1 s'il n'y en a pas. */
        int majeure() {
            Matcher m = Pattern.compile("^(\\d+)").matcher(version);
            return m.find() ? Integer.parseInt(m.group(1)) : -1;
        }
    }

    /**
     * Où chercher.
     *
     * @param manifeste liste des versions de Minecraft (Mojang)
     * @param projet    projet Velocity de l'API de PaperMC, sans / à la fin
     * @param canaux    canaux de PaperMC acceptés (STABLE, BETA...)
     */
    record Sources(String manifeste, String projet, Set<String> canaux) {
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

    /** Les adresses des jars sont données par Mojang et PaperMC, avec leur empreinte. */
    private final Http http = new Http(null, TAILLE_MAX);
    private final Path dossier;
    private final Precedents precedents;
    /** Protocole de chaque version de Minecraft déjà lue (un jar du client par version et par démarrage du proxy). */
    private final Map<String, Integer> protocoles = new ConcurrentHashMap<>();
    /** Builds qui ont raté leur essai : pas retentés avant le prochain démarrage du proxy (un de nos plugins a pu être mis à jour). */
    private final Set<String> rates = ConcurrentHashMap.newKeySet();
    private volatile Build pose;

    /** @param dossier dossier de travail du plugin, vidé à chaque recherche */
    MiseAJour(Path dossier, Precedents precedents) {
        this.dossier = dossier;
        this.precedents = precedents;
    }

    /**
     * @param jarEnPlace    jar du proxy à remplacer
     * @param enPlace       version du proxy en place
     * @param connaitNom    le proxy en place connaît ce nom de version de Minecraft
     * @param connaitProto  le proxy en place connaît ce numéro de protocole
     * @param testeur       essaie le nouveau jar avec nos plugins avant de le poser ; {@code null} : pas d'essai
     */
    Bilan verifier(Path jarEnPlace, VersionVelocity enPlace, Predicate<String> connaitNom, IntPredicate connaitProto,
                   Sources sources, EssaiProxy.Testeur testeur) throws IOException, InterruptedException {
        JsonObject manifeste = http.json(sources.manifeste()).getAsJsonObject();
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
        Build build = dernierBuild(enPlace.majeure(), sources);
        Build dejaPose = pose;
        if (dejaPose != null && build != null && dejaPose.equals(build) && build.sha256().equalsIgnoreCase(Jars.sha256(jarEnPlace))) {
            return bilan(Etat.POSE, sortie, build, "déjà posé, en service au prochain redémarrage");
        }
        if (build == null || !build.plusRecentQue(enPlace)) {
            return bilan(Etat.EN_ATTENTE, sortie, build, "aucun build de Velocity " + enPlace.majeure()
                + ".x plus récent que " + enPlace.version() + (enPlace.build() >= 0 ? " b" + enPlace.build() : ""));
        }
        if (precedents.refusee(VELOCITY, build.nom())) {
            return bilan(Etat.EN_ATTENTE, sortie, build, build.nom() + " a fait échouer un redémarrage, le build suivant est attendu");
        }
        if (rates.contains(build.nom())) {
            return bilan(Etat.EN_ATTENTE, sortie, build, build.nom() + " a raté son essai");
        }
        nettoyer();
        try {
            Path jar = telecharger(build);
            if (!connait(jar, sortie)) {
                return bilan(Etat.EN_ATTENTE, sortie, build, build.nom() + " ne connaît pas encore " + sortie);
            }
            String test = "";
            if (testeur != null) {
                String erreur = testeur.tester(jar);
                if (erreur != null) {
                    rates.add(build.nom());
                    return bilan(Etat.ESSAI_RATE, sortie, build, erreur);
                }
                test = ", essayé avec tous nos plugins";
            }
            precedents.garder(VELOCITY, jarEnPlace);
            precedents.attendre(VELOCITY, jarEnPlace, build.nom(), jar, enPlace.nom());
            Pose.poser(jar, jarEnPlace, jarEnPlace);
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
        JsonObject client = http.json(url).getAsJsonObject().getAsJsonObject("downloads").getAsJsonObject("client");
        Path jar = dossier.resolve("client-" + sortie + ".jar");
        try {
            Files.createDirectories(dossier);
            String sha1 = http.telecharger(client.get("url").getAsString(), jar, "SHA-1");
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
    Build dernierBuild(int majeure, Sources sources) throws IOException, InterruptedException {
        JsonObject familles = http.json(sources.projet()).getAsJsonObject().getAsJsonObject("versions");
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
            JsonArray builds = http.json(sources.projet() + "/versions/" + version + "/builds").getAsJsonArray();
            Build meilleur = null;
            for (JsonElement e : builds) {
                JsonObject b = e.getAsJsonObject();
                String canal = b.get("channel").getAsString().toUpperCase(Locale.ROOT);
                JsonObject serveur = b.getAsJsonObject("downloads").getAsJsonObject("server:default");
                if (!sources.canaux().contains(canal) || serveur == null) {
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
        String sha256 = http.telecharger(build.url(), jar, "SHA-256");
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

    /** Vide le dossier de travail : aucun jar téléchargé ne reste après une recherche. */
    void nettoyer() throws IOException {
        Essai.effacer(dossier);
    }
}
