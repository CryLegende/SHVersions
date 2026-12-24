package org.Cry_Legende.sHVersions;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.Cry_Legende.socle.FusionYaml;
import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collection;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Lecture d'un jar de plugin sans le charger : son nom, sa version, et ce qui le distingue d'un autre jar. */
public final class Jars {

    private static final Pattern BUILD = Pattern.compile("\\bb(\\d+)\\b");

    private Jars() {
    }

    /** Nom et version d'un plugin, lus dans son plugin.yml (Paper) ou son velocity-plugin.json (Velocity). */
    public record Identite(String nom, String version) {

        /** Numéro de build écrit dans la version (« 2.2.5-SNAPSHOT (b143-822957f) » : 143), -1 s'il n'y en a pas. */
        public int build() {
            Matcher m = BUILD.matcher(version == null ? "" : version);
            return m.find() ? Integer.parseInt(m.group(1)) : -1;
        }
    }

    /** @return l'identité du plugin, ou {@code null} si le fichier n'est pas un jar de plugin lisible */
    public static Identite identite(Path jar) {
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            ZipEntry json = zip.getEntry("velocity-plugin.json");
            if (json != null) {
                try (InputStream in = zip.getInputStream(json)) {
                    JsonElement racine = JsonParser.parseString(new String(in.readAllBytes(), StandardCharsets.UTF_8));
                    JsonObject o = racine.getAsJsonObject();
                    return new Identite(texte(o, "id"), texte(o, "version"));
                }
            }
            for (String nom : new String[] {"paper-plugin.yml", "plugin.yml"}) {
                ZipEntry yml = zip.getEntry(nom);
                if (yml != null) {
                    try (InputStream in = zip.getInputStream(yml)) {
                        Object lu = new Yaml().load(FusionYaml.lecteur(new String(in.readAllBytes(), StandardCharsets.UTF_8)));
                        if (lu instanceof Map<?, ?> m && m.get("name") != null) {
                            return new Identite(String.valueOf(m.get("name")),
                                m.get("version") == null ? "" : String.valueOf(m.get("version")));
                        }
                    }
                }
            }
        } catch (IOException | RuntimeException e) {
            // Pas un jar de plugin lisible
        }
        return null;
    }

    private static String texte(JsonObject o, String cle) {
        return o.has(cle) && !o.get(cle).isJsonNull() ? o.get(cle).getAsString() : "";
    }

    /**
     * Fichiers qui diffèrent entre deux jars (contenu comparé par la somme de contrôle de chaque entrée), hors ceux
     * dont le nom se termine par l'un des suffixes ignorés (informations de build, différentes à chaque compilation).
     * Un fichier présent d'un seul côté compte comme une différence.
     */
    public static TreeSet<String> differences(Path a, Path b, Collection<String> suffixesIgnores) throws IOException {
        Map<String, Long> entreesA = sommes(a);
        Map<String, Long> entreesB = sommes(b);
        TreeSet<String> differents = new TreeSet<>();
        for (Map.Entry<String, Long> e : entreesA.entrySet()) {
            if (!e.getValue().equals(entreesB.get(e.getKey()))) {
                differents.add(e.getKey());
            }
        }
        for (String nom : entreesB.keySet()) {
            if (!entreesA.containsKey(nom)) {
                differents.add(nom);
            }
        }
        differents.removeIf(nom -> suffixesIgnores.stream().anyMatch(nom::endsWith));
        return differents;
    }

    private static Map<String, Long> sommes(Path jar) throws IOException {
        Map<String, Long> sommes = new HashMap<>();
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            zip.stream().filter(e -> !e.isDirectory() && !e.getName().equals("META-INF/MANIFEST.MF"))
                .forEach(e -> sommes.put(e.getName(), e.getCrc()));
        }
        return sommes;
    }

    public static String sha256(Path fichier) throws IOException {
        return empreinte(fichier, "SHA-256");
    }

    /** Empreinte du fichier, en hexadécimal minuscule. */
    static String empreinte(Path fichier, String algorithme) throws IOException {
        try (InputStream in = Files.newInputStream(fichier)) {
            MessageDigest md = MessageDigest.getInstance(algorithme);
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
}
