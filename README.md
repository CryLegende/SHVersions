<div align="center">

<img src="assets/logo.png" alt="SkyHand" width="140">

# SHVersions

*Versions de Minecraft acceptées par le réseau : affichées dans la liste des serveurs, vérifiées à la connexion, et Velocity mis à jour tout seul quand une nouvelle version sort.*

<img src="https://img.shields.io/badge/Velocity-3.5.1-f2a900?style=for-the-badge" alt="Velocity 3.5.1"> <img src="https://img.shields.io/badge/Java-25-e76f00?style=for-the-badge" alt="Java 25"> <img src="https://img.shields.io/badge/SkyHand-Proxy-3aa655?style=for-the-badge" alt="SkyHand Proxy">

</div>

---

## Présentation

Un joueur entre sur le réseau si sa version de Minecraft passe deux portes : le proxy (Velocity doit connaître cette version) puis les serveurs de jeu (ViaVersion doit la traduire). SHVersions tient les deux à jour.

- **Versions acceptées** : toutes les `intervalle-secondes`, le plugin interroge chaque serveur du proxy comme le fait la liste des serveurs d'un joueur. ViaVersion y répond avec la liste exacte des versions qu'il laisse entrer (son option `send-supported-versions`, versions bloquées retirées) ; un serveur sans ViaVersion n'accepte que sa propre version. Le réseau accepte les versions que le proxy et chacun de ces serveurs acceptent. Un serveur éteint garde sa dernière réponse. Rien n'est écrit en dur : quand ViaVersion est mis à jour sur les serveurs, la plage suit toute seule.
- **Liste des serveurs** : la version de Velocity (« Velocity 1.7.2-26.4 ») est remplacée par le texte `liste-serveurs` de `messages.yml`, par exemple « SkyHand supporte 1.19.4 à 26.4 ». Un joueur dont la version n'est pas acceptée le voit en rouge à la place des barres de connexion. Une simple lecture en mémoire à chaque ping.
- **Connexion** : ce joueur est refusé tout de suite, avant l'authentification, avec `connexion-refusee` (la plage acceptée et sa version), au lieu d'un refus du serveur de jeu. La console le note.
- **Dernière version de Minecraft refusée par un serveur** : la console le signale une fois par version, avec les serveurs dont le ViaVersion est à mettre à jour.
- **Serveur qui ne donne pas sa liste** : un ViaVersion en `send-supported-versions: false` ne compte que pour la version du serveur, et toute la plage du réseau tombe à cette seule version. La console le signale une fois par serveur, avec l'option à corriger.

## Mise à jour de Velocity

Chaque version de Minecraft change ce que le proxy doit comprendre (connexion, chiffrement, numéros des paquets) : seul un Velocity qui la connaît peut la laisser passer. Toutes les `mise-a-jour.intervalle-minutes` :

1. le plugin lit la dernière version de Minecraft dans le manifeste de Mojang. Si le proxy la connaît (par son nom, ou par son numéro de protocole lu dans le `version.json` du client), rien à faire ;
2. sinon, il prend chez PaperMC le dernier build de Velocity, dans les canaux de `mise-a-jour.canaux`, de la même version majeure que celui en place (une version majeure peut casser les plugins) ;
3. il le télécharge, vérifie son empreinte SHA-256, vérifie qu'il connaît bien cette version de Minecraft (lecture de sa classe `ProtocolVersion`, sans l'exécuter), puis le démarre à vide, sans plugin, sur une adresse locale (`test-de-demarrage`) ;
4. il remplace d'un coup le jar du proxy (renommage dans le même dossier, droits et propriétaire gardés). Le proxy en marche garde l'ancien fichier ; le jar est trouvé par la classe du serveur, aucun chemin n'est écrit en dur ;
5. le proxy redémarre à `heure-redemarrage` (joueurs prévenus `annonces-minutes` avant, texte `redemarrage-annonce`), ou plus tôt s'il redémarre pour une autre raison.

Les jars téléchargés vont dans `plugins/shversions/travail/`, vidé à la fin de chaque recherche : aucune copie ne reste. Un build qui rate son test de démarrage n'est jamais posé ni retenté avant le prochain démarrage du proxy. Les requêtes n'envoient aucune information sur le serveur.

## Installation

Déposer le jar dans `plugins/` du proxy puis redémarrer. Régler `versions.serveurs-ignores` (serveurs de test ou de construction) dans `config.yml`, et laisser `send-supported-versions: true` dans la config de ViaVersion des serveurs.

## Commandes

| Commande | Alias | Description | Permission |
|---|---|---|---|
| `/shversions status` | — | Versions acceptées, réponse de chaque serveur, Velocity en place et la plus récente version de Minecraft qu'il connaît, dernière recherche de mise à jour, redémarrage prévu. | `shversions.admin.status` |
| `/shversions check` | — | Interroge les serveurs et cherche une mise à jour de Velocity tout de suite ; le résultat arrive à la fin. | `shversions.admin.check` |
| `/shversions reload` | — | Relit `config.yml` et `messages.yml`. En cas d'erreur, l'ancienne configuration reste en place et le message le dit. | `shversions.admin.reload` |

`/shversions` marche aussi depuis la console, qui n'a besoin d'aucune permission.

## Permissions

| Permission | Description | Par défaut |
|---|---|---|
| `shversions.admin` | Toute l'administration (donne les trois permissions suivantes). | `false` |
| `shversions.admin.status` | `/shversions status`. | `false` |
| `shversions.admin.check` | `/shversions check`. | `false` |
| `shversions.admin.reload` | `/shversions reload`. | `false` |

Sous Velocity, il n'y a pas de valeur par défaut : seuls les joueurs à qui le LuckPerms du proxy (il a sa propre base) accorde le nœud y ont droit.

## Configuration

Fichiers par défaut, avec des valeurs d'exemple. Cliquez sur un fichier pour l'ouvrir :

<pre>
plugins/shversions/
├── <a href="src/main/resources/config.yml">config.yml</a>
├── <a href="src/main/resources/messages.yml">messages.yml</a>
└── travail/   (téléchargements et test de démarrage pendant une recherche, vidé ensuite)
</pre>

## Compilation

Java 25 et Maven :

```bash
mvn clean package
```

Le jar est généré dans `target/`.

---

<div align="center">

<sub>Développé par <b>Cry_Legende</b> pour le serveur <b>SkyHand</b> · Tous droits réservés</sub>

</div>
