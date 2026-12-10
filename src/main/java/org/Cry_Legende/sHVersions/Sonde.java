package org.Cry_Legende.sHVersions;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Interroge un serveur comme la liste des serveurs d'un joueur (handshake puis demande de statut) et lit les versions
 * qu'il accepte : la liste {@code version.supportedVersions} que ViaVersion ajoute à sa réponse, sinon la seule
 * version du serveur.
 */
final class Sonde {

    /** Réponse plus longue que ça : pas un serveur Minecraft. */
    private static final int TAILLE_MAX = 1 << 21;

    /**
     * @param protocole version du serveur ({@code version.protocol})
     * @param acceptes  protocoles que le serveur laisse entrer
     * @param liste     le serveur a donné sa liste ({@code supportedVersions}) ; sinon seule sa version compte
     */
    record Reponse(int protocole, Set<Integer> acceptes, boolean liste) {
    }

    private Sonde() {
    }

    static Reponse interroger(InetSocketAddress adresse, int protocole, int delaiMs) throws IOException {
        try (Socket socket = new Socket()) {
            socket.connect(adresse, delaiMs);
            socket.setSoTimeout(delaiMs);
            ByteArrayOutputStream handshake = new ByteArrayOutputStream();
            varInt(handshake, 0x00);
            varInt(handshake, protocole);
            byte[] hote = adresse.getHostString().getBytes(StandardCharsets.UTF_8);
            varInt(handshake, hote.length);
            handshake.write(hote);
            handshake.write(adresse.getPort() >> 8);
            handshake.write(adresse.getPort() & 0xFF);
            varInt(handshake, 1);
            OutputStream sortie = new BufferedOutputStream(socket.getOutputStream());
            paquet(sortie, handshake.toByteArray());
            paquet(sortie, new byte[]{0x00});
            sortie.flush();

            DataInputStream entree = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
            int longueur = lireVarInt(entree);
            if (longueur <= 0 || longueur > TAILLE_MAX) {
                throw new IOException("réponse de " + longueur + " octets");
            }
            DataInputStream corps = new DataInputStream(new ByteArrayInputStream(entree.readNBytes(longueur)));
            if (lireVarInt(corps) != 0x00) {
                throw new IOException("réponse inattendue");
            }
            int taille = lireVarInt(corps);
            if (taille < 0 || taille > longueur) {
                throw new IOException("statut de " + taille + " octets");
            }
            byte[] json = corps.readNBytes(taille);
            if (json.length < taille) {
                throw new EOFException("statut tronqué");
            }
            return lire(new String(json, StandardCharsets.UTF_8));
        }
    }

    /** Lit la réponse de statut ; une réponse sans version ni liste n'accepte rien. */
    static Reponse lire(String json) throws IOException {
        JsonObject version;
        try {
            JsonElement racine = JsonParser.parseString(json);
            version = racine.isJsonObject() && racine.getAsJsonObject().get("version") instanceof JsonObject v ? v : null;
        } catch (RuntimeException e) {
            throw new IOException("statut illisible : " + e.getMessage());
        }
        if (version == null) {
            throw new IOException("statut sans version");
        }
        int protocole = version.get("protocol") != null && version.get("protocol").isJsonPrimitive()
            ? version.get("protocol").getAsInt() : -1;
        Set<Integer> acceptes = new LinkedHashSet<>();
        if (version.get("supportedVersions") instanceof JsonArray liste) {
            for (JsonElement e : liste) {
                if (e.isJsonPrimitive() && e.getAsJsonPrimitive().isNumber()) {
                    acceptes.add(e.getAsInt());
                }
            }
        }
        boolean liste = !acceptes.isEmpty();
        if (!liste && protocole > 0) {
            acceptes.add(protocole);
        }
        return new Reponse(protocole, Set.copyOf(acceptes), liste);
    }

    private static void paquet(OutputStream sortie, byte[] donnees) throws IOException {
        ByteArrayOutputStream tete = new ByteArrayOutputStream();
        varInt(tete, donnees.length);
        sortie.write(tete.toByteArray());
        sortie.write(donnees);
    }

    private static void varInt(ByteArrayOutputStream sortie, int valeur) {
        int v = valeur;
        while ((v & ~0x7F) != 0) {
            sortie.write((v & 0x7F) | 0x80);
            v >>>= 7;
        }
        sortie.write(v);
    }

    private static int lireVarInt(InputStream entree) throws IOException {
        int valeur = 0;
        for (int i = 0; i < 5; i++) {
            int octet = entree.read();
            if (octet < 0) {
                throw new EOFException("fin de réponse");
            }
            valeur |= (octet & 0x7F) << (7 * i);
            if ((octet & 0x80) == 0) {
                return valeur;
            }
        }
        throw new IOException("varint trop long");
    }
}
