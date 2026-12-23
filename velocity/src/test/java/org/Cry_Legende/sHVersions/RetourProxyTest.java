package org.Cry_Legende.sHVersions;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RetourProxyTest {

    @TempDir
    Path proxy;
    private Path plugins;
    private Memoire memoireEnMarche;
    private RetourProxy enMarche;

    @BeforeEach
    void installer() throws Exception {
        plugins = Files.createDirectories(proxy.resolve("plugins"));
        Files.writeString(proxy.resolve("Velocity.jar"), "ancien");
        plugin("luckperms", "LuckPerms.jar", "a");
        plugin("litebans", "LiteBans.jar", "b");
        demarrer();
    }

    private Path plugin(String id, String fichier, String contenu) throws Exception {
        Path jar = plugins.resolve(fichier);
        try (OutputStream out = Files.newOutputStream(jar); ZipOutputStream zip = new ZipOutputStream(out)) {
            zip.putNextEntry(new ZipEntry("velocity-plugin.json"));
            zip.write(("{\"id\":\"" + id + "\",\"version\":\"1\"}").getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry("code"));
            zip.write(contenu.getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        return jar;
    }

    private Memoire memoire() {
        return new Memoire(plugins.resolve("shversions").resolve("etat.yml"));
    }

    private Precedents precedents() {
        return new Precedents(plugins.resolve("shversions"), memoire());
    }

    /** Le proxy en marche : une seule mémoire, et ce qu'il a chargé à son démarrage. */
    private void demarrer() {
        memoireEnMarche = memoire();
        enMarche = new RetourProxy(new Precedents(plugins.resolve("shversions"), memoireEnMarche), memoireEnMarche);
        enMarche.demarrer(Map.of("luckperms", plugins.resolve("LuckPerms.jar"), "litebans", plugins.resolve("LiteBans.jar")));
    }

    private void poser() throws Exception {
        Path jar = proxy.resolve("Velocity.jar");
        Path nouveau = Files.writeString(proxy.resolve("nouveau.jar"), "nouveau");
        Precedents p = new Precedents(plugins.resolve("shversions"), memoireEnMarche);
        p.garder("Velocity", jar);
        p.attendre("Velocity", jar, "4.5.0 b60", nouveau, "4.4.1 b57");
        MiseAJour.poser(nouveau, jar);
        enMarche.noter();
    }

    /** Un démarrage du proxy : tout est relu sur le disque. */
    private RetourProxy retour() {
        Memoire m = memoire();
        return new RetourProxy(new Precedents(plugins.resolve("shversions"), m), m);
    }

    @Test
    void sansMiseÀJourIlNYARienÀValider() {
        assertEquals(List.of(), retour().commencer());
    }

    @Test
    void chaqueDémarrageEstComptéJusquÀLaValidation() throws Exception {
        poser();
        assertEquals(1, retour().commencer().getFirst().demarrages());
        assertEquals(2, retour().commencer().getFirst().demarrages());
        Precedents.Attente a = retour().commencer().getFirst();
        assertEquals("4.5.0 b60", a.version());
        assertEquals("4.4.1 b57", a.avant());
        precedents().oublier("Velocity");
        assertEquals(List.of(), retour().commencer());
        assertFalse(Files.exists(plugins.resolve("shversions/precedent")));
        assertEquals("nouveau", Files.readString(proxy.resolve("Velocity.jar")));
    }

    @Test
    void unJarChangéÀLaMainEntreTempsNEstPlusSuivi() throws Exception {
        poser();
        Files.writeString(proxy.resolve("Velocity.jar"), "mis à la main");
        assertEquals(List.of(), retour().commencer());
        assertEquals("mis à la main", Files.readString(proxy.resolve("Velocity.jar")));
        assertFalse(Files.exists(precedents().jar("Velocity")));
    }

    @Test
    void seulUnPluginToujoursLàEtInchangéCompteCommeManquant() throws Exception {
        poser();
        assertEquals(Set.of(), retour().manquants(id -> true, plugins));
        assertEquals(Set.of("litebans"), retour().manquants(id -> id.equals("luckperms"), plugins));
        plugin("litebans", "LiteBans.jar", "version suivante");
        assertEquals(Set.of(), retour().manquants(id -> id.equals("luckperms"), plugins), "remplacé en même temps : la mise à jour n'y est pour rien");
        Files.delete(plugins.resolve("LiteBans.jar"));
        assertEquals(Set.of(), retour().manquants(id -> id.equals("luckperms"), plugins), "retiré exprès");
    }

    @Test
    void unPluginRemplacéSurLeDisqueAvantLaPoseNAccusePasVelocity() throws Exception {
        // Déposé dans la journée pour le prochain démarrage ; de même taille que l'ancien, et cassé
        long taille = Files.size(plugins.resolve("LiteBans.jar"));
        plugin("litebans", "LiteBans.jar", "c");
        assertEquals(taille, Files.size(plugins.resolve("LiteBans.jar")));
        poser();
        assertEquals(Set.of(), retour().manquants(id -> id.equals("luckperms"), plugins));
        // LuckPerms, lui, est celui du démarrage d'avant : s'il manque, c'est Velocity
        assertEquals(Set.of("luckperms"), retour().manquants(id -> false, plugins));
    }

    @Test
    void lAncienVelocityRevientEtLeFautifEstÉcarté() throws Exception {
        poser();
        Precedents p = precedents();
        Precedents.Attente a = p.attente("Velocity");
        p.remettre(a, a.cible());
        assertEquals("ancien", Files.readString(proxy.resolve("Velocity.jar")));
        assertTrue(precedents().refusee("Velocity", "4.5.0 b60"));
        assertFalse(precedents().refusee("Velocity", "4.5.0 b61"));
        assertEquals(List.of(), retour().commencer());
    }
}
