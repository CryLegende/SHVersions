package org.Cry_Legende.sHVersions;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Un faux dossier de proxy, une horloge et un port qu'on ouvre et qu'on ferme. */
class GardeProxyTest {

    @TempDir
    Path proxy;
    private Instant maintenant = Instant.parse("2026-12-25T02:00:00Z");
    private boolean ouvert = true;
    /** Le proxy ne démarre qu'avec ce jar. */
    private String marcheAvec = "ancien";
    private int bloquesArretes;
    private GardeProxy garde;

    private final GardeProxy.Machine machine = new GardeProxy.Machine() {
        @Override
        public boolean repond(InetSocketAddress adresse) {
            assertEquals(new InetSocketAddress("127.0.0.1", 25565), adresse);
            return ouvert;
        }

        @Override
        public void arreterBloque(Path dossier, Instant lanceAvant) {
            bloquesArretes++;
        }

        @Override
        public void attendre(Duration duree) {
            maintenant = maintenant.plus(duree);
            // La boucle de démarrage du proxy prend le jar du moment
            ouvert = lire("Velocity.jar").equals(marcheAvec);
        }
    };

    @BeforeEach
    void installer() throws Exception {
        Files.writeString(proxy.resolve("velocity.toml"), "config-version = \"2.9\"\nbind = \"0.0.0.0:25565\"\n[query]\nport = 1\n");
        Files.writeString(proxy.resolve("Velocity.jar"), "ancien");
        Clock horloge = new Clock() {
            @Override
            public ZoneId getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return maintenant;
            }
        };
        garde = new GardeProxy(proxy, Duration.ofMinutes(3), machine, horloge);
    }

    private String lire(String fichier) {
        try {
            return Files.readString(proxy.resolve(fichier));
        } catch (java.io.IOException e) {
            throw new AssertionError(e);
        }
    }

    private Precedents precedents() {
        Path dossier = proxy.resolve("plugins/shversions");
        return new Precedents(dossier, new Memoire(dossier.resolve("etat.yml")));
    }

    /** Ce que fait le SHVersions du proxy quand il pose un nouveau Velocity. */
    private void poser() throws Exception {
        Path jar = proxy.resolve("Velocity.jar");
        Path nouveau = Files.writeString(proxy.resolve("nouveau.jar"), "nouveau");
        Precedents p = precedents();
        p.garder("Velocity", jar);
        p.attendre("Velocity", jar, "4.5.0 b60", nouveau, "4.4.1 b57");
        Files.copy(nouveau, jar, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
    }

    private GardeProxy.Constat apres(int secondes) throws Exception {
        maintenant = maintenant.plusSeconds(secondes);
        return garde.passer();
    }

    @Test
    void unProxyFerméSansMiseÀJourEnAttenteNEstPasTouché() throws Exception {
        ouvert = false;
        assertNull(apres(0));
        assertNull(apres(3600));
        assertEquals("ancien", lire("Velocity.jar"));
    }

    @Test
    void unRedémarrageNormalNeDéclencheRien() throws Exception {
        poser();
        assertNull(apres(0));
        ouvert = false;
        assertNull(apres(20));
        assertNull(apres(60));
        ouvert = true;
        assertNull(apres(20));
        ouvert = false;
        assertNull(apres(20), "le compte repart de zéro");
        assertNull(apres(170));
        assertEquals("nouveau", lire("Velocity.jar"));
    }

    @Test
    void unNouveauVelocityQuiNeDémarrePasEstRemplacéParLAncien() throws Exception {
        poser();
        ouvert = false;
        assertNull(apres(0));
        assertNull(apres(160));
        GardeProxy.Constat c = apres(20);
        assertNotNull(c);
        assertTrue(c.repond());
        assertEquals("4.5.0 b60", c.remises().getFirst().version());
        assertEquals("4.4.1 b57", c.remises().getFirst().avant());
        assertTrue(c.fermeture().toMinutes() >= 3);
        assertEquals("ancien", lire("Velocity.jar"));
        assertEquals(1, bloquesArretes);
        assertTrue(precedents().refusee("Velocity", "4.5.0 b60"));
        assertFalse(Files.exists(proxy.resolve("plugins/shversions/precedent")));
        assertNull(apres(20), "une seule fois");
    }

    @Test
    void siLAncienNeRépondPasNonPlusLeStaffLApprend() throws Exception {
        poser();
        marcheAvec = "aucun";
        ouvert = false;
        apres(0);
        GardeProxy.Constat c = apres(200);
        assertNotNull(c);
        assertFalse(c.repond());
    }

    @Test
    void lAdresseVientDeLaConfigurationDuProxy() {
        assertEquals(new InetSocketAddress("127.0.0.1", 25565), GardeProxy.adresse("bind = \"0.0.0.0:25565\""));
        assertEquals(new InetSocketAddress("127.0.0.1", 25999), GardeProxy.adresse("motd=\"x\"\n  bind=\"127.0.0.1:25999\""));
        assertNull(GardeProxy.adresse("[servers]\nlogin = \"127.0.0.1:10000\""));
    }
}
