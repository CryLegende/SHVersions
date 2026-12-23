package org.Cry_Legende.sHVersions;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Ce que l'essai retient de la console de deux proxys jetables. */
class EssaiProxyTest {

    private static EssaiProxy.Demarrage console(boolean pret, String... lignes) {
        return EssaiProxy.lire(new Essai.Resultat(pret, List.of(lignes), pret ? null : 1, 3));
    }

    private final EssaiProxy.Demarrage temoin = console(true,
        "[11:16:56 INFO]: Loaded plugin luckperms 5.5.96 by Luck",
        "[11:16:56 INFO]: Loaded plugin shtransfert 1.3 by Cry_Legende",
        "[11:16:57 ERROR]: Couldn't pass ProxyInitializeEvent to azlink",
        "[11:16:57 INFO]: Done (1s)!");

    @Test
    void lesPluginsChargésEtLesPannesSontLus() {
        assertNull(temoin.raison());
        assertEquals(Set.of("luckperms", "shtransfert"), temoin.charges());
        assertEquals(Set.of("Couldn't pass ProxyInitializeEvent to azlink"), temoin.pannes());
    }

    @Test
    void uneErreurQuiExistaitDéjàNeCompteePas() {
        assertNull(EssaiProxy.differences(temoin, temoin));
        assertNull(EssaiProxy.differences(temoin, console(true, "x: Loaded plugin luckperms 5.5.96 by Luck",
            "x: Loaded plugin shtransfert 1.3 by Cry_Legende", "x: Loaded plugin nouveau 1 by moi")));
    }

    @Test
    void unPluginQuiNeSeChargePlusFaitRefuserLaNouveauté() {
        String erreur = EssaiProxy.differences(temoin, console(true, "x: Loaded plugin shtransfert 1.3 by Cry_Legende",
            "[ERROR]: Can't create plugin luckperms", "java.lang.NoSuchMethodError: 'void a.B.c()'"));
        assertEquals("ne se charge plus avec lui : luckperms (NoSuchMethodError: 'void a.B.c()')", erreur);
        erreur = EssaiProxy.differences(temoin, console(true, "x: Loaded plugin luckperms 5.5.96 by Luck",
            "x: Loaded plugin shtransfert 1.3 by Cry_Legende", "Couldn't pass ProxyInitializeEvent to shtransfert"));
        assertEquals("erreur nouvelle au démarrage (Couldn't pass ProxyInitializeEvent to shtransfert)", erreur);
    }

    @Test
    void unProxyQuiNeDémarrePasDitPourquoi() {
        String erreur = EssaiProxy.differences(temoin, console(false, "java.lang.UnsupportedClassVersionError: Velocity has been compiled by a more recent version"));
        assertTrue(erreur.startsWith("arrêté tout seul (code 1) : java.lang.UnsupportedClassVersionError"), erreur);
    }
}
