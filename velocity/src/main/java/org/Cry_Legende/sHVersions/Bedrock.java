package org.Cry_Legende.sHVersions;

import org.geysermc.floodgate.api.FloodgateApi;

import java.util.UUID;

/**
 * Seule classe qui touche à l'API de Floodgate : elle n'est chargée que si Floodgate est sur le proxy. Un joueur Bedrock arrive
 * par Geyser avec une version Java récente qu'il n'a pas choisie : la version minimum ne le concerne jamais.
 */
final class Bedrock {

    private Bedrock() {
    }

    static boolean joueur(UUID uuid) {
        return FloodgateApi.getInstance().isFloodgatePlayer(uuid);
    }

    /** À la connexion, avant que le joueur ait un identifiant : Floodgate l'a déjà inscrit à la poignée de main. */
    static boolean pseudo(String pseudo) {
        return FloodgateApi.getInstance().getPlayers().stream().anyMatch(p -> pseudo.equalsIgnoreCase(p.getUsername())
            || pseudo.equalsIgnoreCase(p.getJavaUsername()) || pseudo.equalsIgnoreCase(p.getCorrectUsername()));
    }
}
