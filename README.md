<div align="center">

<img src="assets/logo.png" alt="SkyHand" width="140">

# SHVersions

*Garde le réseau ouvert aux nouvelles versions de Minecraft : versions acceptées affichées et vérifiées à la connexion, Velocity, Floodgate, ViaVersion et ViaBackwards mis à jour tout seuls.*

<img src="https://img.shields.io/badge/Velocity-3.5.1-f2a900?style=for-the-badge" alt="Velocity 3.5.1"> <img src="https://img.shields.io/badge/Paper-26.3-1b6ac9?style=for-the-badge" alt="Paper 26.3"> <img src="https://img.shields.io/badge/Java-25-e76f00?style=for-the-badge" alt="Java 25"> <img src="https://img.shields.io/badge/SkyHand-Proxy%20%C2%B7%20Serveurs%20de%20jeu-3aa655?style=for-the-badge" alt="SkyHand Proxy et serveurs de jeu">

</div>

---

## Présentation

Un joueur entre sur le réseau si sa version de Minecraft passe deux portes : le proxy (Velocity doit connaître cette version, Floodgate pour les joueurs Bedrock) puis les serveurs de jeu (ViaVersion doit la traduire, ViaBackwards pour les versions plus anciennes). SHVersions tient ces plugins à jour : ce sont les seuls que le réseau suit seul, aucun autre plugin n'est jamais touché.

Le plugin existe en deux jars :

- **Proxy** (`SHVersions-velocity`) : versions acceptées par le réseau, mise à jour de Velocity et de Floodgate.
- **Serveurs de jeu** (`SHVersions-paper`) : mise à jour de ViaVersion et de ViaBackwards. Chaque serveur se suffit : il cherche, vérifie et pose ses propres jars, sans jamais écrire dans le dossier d'un autre serveur.

Utilisé sur : **Proxy**.
Prévu pour : **Opale · Lobby · Login · Build** (partie serveurs de jeu, pas encore installée).

## Proxy

- **Versions acceptées** : toutes les `intervalle-secondes`, le plugin interroge chaque serveur du proxy comme le fait la liste des serveurs d'un joueur. ViaVersion y répond avec la liste exacte des versions qu'il laisse entrer (son option `send-supported-versions`, versions bloquées retirées) ; un serveur sans ViaVersion n'accepte que sa propre version. Le réseau accepte les versions que le proxy et chacun de ces serveurs acceptent. Un serveur éteint garde sa dernière réponse. Rien n'est écrit en dur : quand ViaVersion est mis à jour sur les serveurs, la plage suit toute seule.
- **Liste des serveurs** : la version de Velocity (« Velocity 1.7.2-26.4 ») est remplacée par le texte `liste-serveurs` de `messages.yml`, par exemple « SkyHand supporte 1.19.4 à 26.4 ». Un joueur dont la version n'est pas acceptée le voit en rouge à la place des barres de connexion. Une simple lecture en mémoire à chaque ping.
- **Connexion** : ce joueur est refusé tout de suite, avant l'authentification, avec `connexion-refusee` (la plage acceptée et sa version), au lieu d'un refus du serveur de jeu. La console le note.
- **Dernière version de Minecraft refusée par un serveur** : la console le signale une fois par version, avec les serveurs dont le ViaVersion est à mettre à jour.
- **Serveur qui ne donne pas sa liste** : un ViaVersion en `send-supported-versions: false` ne compte que pour la version du serveur, et toute la plage du réseau tombe à cette seule version. La console le signale une fois par serveur, avec l'option à corriger.

### Mise à jour de Velocity

Chaque version de Minecraft change ce que le proxy doit comprendre (connexion, chiffrement, numéros des paquets) : seul un Velocity qui la connaît peut la laisser passer. Toutes les `mise-a-jour.intervalle-minutes` :

1. le plugin lit la dernière version de Minecraft dans le manifeste de Mojang. Si le proxy la connaît (par son nom, ou par son numéro de protocole lu dans le `version.json` du client), rien à faire ;
2. sinon, il prend chez PaperMC le dernier build de Velocity, dans les canaux de `mise-a-jour.canaux`, de la même version majeure que celui en place (une version majeure peut casser les plugins) ;
3. il le télécharge, vérifie son empreinte SHA-256, vérifie qu'il connaît bien cette version de Minecraft (lecture de sa classe `ProtocolVersion`, sans l'exécuter), puis le démarre à vide, sans plugin, sur une adresse locale (`test-de-demarrage`) ;
4. il remplace d'un coup le jar du proxy (renommage dans le même dossier, droits et propriétaire gardés). Le proxy en marche garde l'ancien fichier ; le jar est trouvé par la classe du serveur, aucun chemin n'est écrit en dur ;
5. le proxy redémarre à `heure-redemarrage` (joueurs prévenus `annonces-minutes` avant, texte `redemarrage-annonce`), ou plus tôt s'il redémarre pour une autre raison.

Les jars téléchargés vont dans `plugins/shversions/travail/`, vidé à la fin de chaque recherche : aucune copie ne reste. Un build qui rate son test de démarrage n'est jamais posé ni retenté avant le prochain démarrage du proxy. Les requêtes n'envoient aucune information sur le serveur.

### Mise à jour de Floodgate

Sans Floodgate à jour, les joueurs Bedrock ne peuvent plus entrer après une nouvelle version de Minecraft. Toutes les `floodgate.intervalle-minutes` :

1. le plugin lit sur `download.geysermc.org` le dernier build de Floodgate de la même version majeure que celui en place ; s'il n'est pas plus récent que le jar en place, rien à faire (jamais de retour en arrière) ;
2. il vérifie que le jar en place est bien le build officiel dont il porte le numéro (`verifier-jar-en-place`). Un jar modifié n'est jamais remplacé : la console et le webhook le disent une seule fois ;
3. il télécharge le nouveau build, vérifie son empreinte SHA-256 (celle du site), puis le démarre seul sur un proxy jetable (`test-de-demarrage`) : un build qui ne charge pas n'est pas posé ;
4. il le pose sous le nom du jar en place (copie à côté puis renommage d'un coup). Le proxy en marche garde l'ancien fichier : le nouveau prend effet au prochain redémarrage du proxy, aucun n'est provoqué.

## Serveurs de jeu

Toutes les `via.intervalle-minutes` (la première `via.delai-demarrage-minutes` après le démarrage) :

1. le plugin lit sur Hangar (`hangar.papermc.io`) les sorties de ViaVersion et de ViaBackwards dans les canaux de `via.canaux` : `Release` (versions publiées) et `Snapshot` (versions de développement, où une nouvelle version de Minecraft arrive en premier). `Release` seul : versions publiées seulement ;
2. il prend le ViaVersion le plus récent de tous ces canaux, puis le ViaBackwards le plus récent qui ne dépasse pas son numéro. Avant de les poser, il vérifie dans les jars que ViaBackwards retrouve dans ViaVersion tout ce qu'il y appelle ; une paire incompatible est refusée et la suivante essayée. Jamais de numéro plus ancien que celui en place, sauf si les deux plugins n'ont pas démarré : la dernière version publiée est alors remise ;
3. il vérifie que les jars en place sont les jars officiels de leur version (`verifier-jar-en-place`) : même contenu que le jar de Hangar, seul le fichier d'informations de build peut différer. Un jar modifié n'est jamais remplacé, et aucun des deux ne l'est : le staff en est prévenu une seule fois ;
4. il télécharge les deux jars hors du fil du serveur, vérifie l'empreinte SHA-256 de Hangar, puis le nom et la version écrits dans chaque jar. Si une vérification échoue, rien n'est posé ;
5. il les pose dans `plugins/update/` sous le nom du jar en place : Paper les met en service au prochain démarrage du serveur, rien ne change avant et aucun redémarrage n'est provoqué.

Le staff est prévenu dans la console et sur le webhook Discord (`discord.webhook`) : « ViaVersion 5.13.3 et ViaBackwards 5.13.2 : mise à jour posée, active au prochain démarrage. »

## Installation

Proxy : déposer `SHVersions-velocity` dans `plugins/` puis redémarrer. Régler `versions.serveurs-ignores` (serveurs de test ou de construction) dans `config.yml`, et laisser `send-supported-versions: true` dans la config de ViaVersion des serveurs.

Serveurs de jeu : déposer `SHVersions-paper` dans `plugins/` de chaque serveur puis redémarrer. Renseigner `discord.webhook` pour que le staff soit prévenu sur Discord.

## Commandes

| Commande | Alias | Description | Permission |
|---|---|---|---|
| `/shversions status` | — | Proxy : versions acceptées, réponse de chaque serveur, Velocity et Floodgate en place, dernières recherches, redémarrage prévu. Serveurs de jeu : jars de ViaVersion et de ViaBackwards en place, version qui attend le prochain démarrage, dernière recherche. | `shversions.admin.status` |
| `/shversions check` | — | Interroge les serveurs (proxy) et cherche les mises à jour tout de suite ; le résultat arrive à la fin. | `shversions.admin.check` |
| `/shversions reload` | — | Relit `config.yml` et `messages.yml`. En cas d'erreur, l'ancienne configuration reste en place et le message le dit. | `shversions.admin.reload` |

`/shversions` marche aussi depuis la console, qui n'a besoin d'aucune permission.

## Permissions

| Permission | Description | Par défaut |
|---|---|---|
| `shversions.admin` | Toute l'administration (donne les trois permissions suivantes). | `op` (serveurs de jeu), `false` (proxy) |
| `shversions.admin.status` | `/shversions status`. | `op` (serveurs de jeu), `false` (proxy) |
| `shversions.admin.check` | `/shversions check`. | `op` (serveurs de jeu), `false` (proxy) |
| `shversions.admin.reload` | `/shversions reload`. | `op` (serveurs de jeu), `false` (proxy) |

Sous Velocity, il n'y a pas de valeur par défaut : seuls les joueurs à qui le LuckPerms du proxy (il a sa propre base) accorde le nœud y ont droit.

## Configuration

Fichiers par défaut, avec des valeurs d'exemple. Cliquez sur un fichier pour l'ouvrir :

<pre>
Proxy : plugins/shversions/
├── <a href="velocity/src/main/resources/config.yml">config.yml</a>
├── <a href="velocity/src/main/resources/messages.yml">messages.yml</a>
├── etat.yml   (ce qui a déjà été annoncé au staff, écrit par le plugin)
└── travail/   (téléchargements et test de démarrage pendant une recherche, vidé ensuite)

Serveurs de jeu : plugins/SHVersions/
├── <a href="paper/src/main/resources/config.yml">config.yml</a>
├── <a href="paper/src/main/resources/messages.yml">messages.yml</a>
├── etat.yml   (ce qui a déjà été annoncé au staff, écrit par le plugin)
└── travail/   (téléchargements pendant une recherche, vidé ensuite)
</pre>

## Compilation

Java 25 et Maven :

```bash
mvn clean package
```

Les jars sont générés dans `velocity/target/` (proxy) et `paper/target/` (serveurs de jeu).

---

<div align="center">

<sub>Développé par <b>Cry_Legende</b> pour le serveur <b>SkyHand</b> · Tous droits réservés</sub>

</div>
