package org.Cry_Legende.sHVersions;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PlageTest {

    private static final List<Integer> PROXY = List.of(47, 761, 762, 774, 777, 778);

    private static Plage calculer(Map<String, Set<Integer>> reponses) {
        return Plage.calculer(PROXY, reponses, p -> "min" + p, p -> "max" + p);
    }

    @Test
    void lesServeursReduisentLaPlageDuProxy() {
        Map<String, Set<Integer>> reponses = new TreeMap<>();
        reponses.put("opale", Set.of(762, 774, 777));
        reponses.put("lobby", Set.of(47, 761, 762, 774, 777));
        Plage p = calculer(reponses);
        assertEquals("min762", p.min());
        assertEquals("max777", p.max());
        assertEquals(List.of("lobby", "opale"), p.serveurs());
        assertTrue(p.accepte(774));
        assertFalse(p.accepte(47));
        assertFalse(p.accepte(778));
    }

    @Test
    void uneVersionQueLeProxyNeConnaitPasNestJamaisAcceptee() {
        Plage p = calculer(Map.of("opale", Set.of(777, 778, 779)));
        assertEquals("max778", p.max());
        assertFalse(p.accepte(779));
    }

    @Test
    void sansReponseOuSansVersionCommuneLaPlageEstInconnue() {
        assertNull(calculer(Map.of()));
        assertNull(calculer(Map.of("opale", Set.of(762), "lobby", Set.of(777))));
    }

    @Test
    void memeQueCompareVersionsEtServeurs() {
        Plage a = calculer(Map.of("opale", Set.of(762, 777)));
        assertTrue(a.memeQue(calculer(Map.of("opale", Set.of(762, 777)))));
        assertFalse(a.memeQue(calculer(Map.of("opale", Set.of(762, 778)))));
        assertFalse(a.memeQue(calculer(Map.of("login", Set.of(762, 777)))));
        assertFalse(a.memeQue(null));
    }
}
