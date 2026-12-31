package org.Cry_Legende.sHVersions;

import com.google.inject.Inject;
import com.velocitypowered.api.command.CommandMeta;
import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.PreLoginEvent;
import com.velocitypowered.api.event.player.ServerPostConnectEvent;
import com.velocitypowered.api.event.proxy.ProxyInitializeEvent;
import com.velocitypowered.api.event.proxy.ProxyPingEvent;
import com.velocitypowered.api.event.proxy.ProxyShutdownEvent;
import com.velocitypowered.api.network.ProtocolVersion;
import com.velocitypowered.api.plugin.Dependency;
import com.velocitypowered.api.plugin.Plugin;
import com.velocitypowered.api.plugin.annotation.DataDirectory;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import com.velocitypowered.api.proxy.server.ServerPing;
import com.velocitypowered.api.scheduler.ScheduledTask;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.Cry_Legende.socle.FichierYaml;
import org.slf4j.Logger;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

@Plugin(
    id = "shversions",
    name = "SHVersions",
    version = "1.4.0",
    description = "Garde le réseau ouvert aux nouvelles versions de Minecraft : versions acceptées affichées et vérifiées à la connexion, Velocity, Floodgate, ViaVersion et ViaBackwards mis à jour tout seuls.",
    authors = {"Cry_Legende"},
    dependencies = {@Dependency(id = "floodgate", optional = true)}
)
public class SHVersions {

    private static final String ADMIN = "shversions.admin";
    private static final String STATUS = "shversions.admin.status";
    private static final String CHECK = "shversions.admin.check";
    private static final String RELOAD = "shversions.admin.reload";
    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.legacyAmpersand();
    private static final LegacyComponentSerializer SECTION = LegacyComponentSerializer.legacySection();
    private static final DateTimeFormatter HEURE = DateTimeFormatter.ofPattern("dd/MM HH:mm");
    private static final java.util.regex.Pattern COULEURS = java.util.regex.Pattern.compile("[&§][0-9a-fk-or]",
        java.util.regex.Pattern.CASE_INSENSITIVE);
    private static final DateTimeFormatter HEURE_MINUTE = DateTimeFormatter.ofPattern("H:mm");
    /** Dans la liste des serveurs : après SHMotd et SHVanish, avant SHTrackDomains (adresse refusée). */
    private static final short ORDRE_LISTE = -32000;
    /** Refus à la connexion : tôt, après Floodgate (EARLY), avant les plugins d'authentification (NORMAL). */
    private static final short ORDRE_CONNEXION = 1100;
    private static final int SONDE_DELAI_MS = 3000;
    /** Sections de config.yml propres à chaque serveur : les exemples du jar n'y sont jamais ajoutés. */
    private static final String[] CONTENUS_CONFIG = {"versions.serveurs-ignores", "mise-a-jour.canaux",
        "mise-a-jour.annonces-minutes", "floodgate.hotes-autorises", "version-minimum.rappel-pas-sur"};

    /**
     * Réglages du dernier chargement valide, remplacés d'un bloc.
     *
     * @param sources          où chercher les versions de Minecraft et les builds de Velocity
     * @param validation       minutes pendant lesquelles une nouvelle version doit tenir avant que l'ancienne soit effacée
     * @param heureRedemarrage heure du redémarrage qui met un nouveau Velocity (ou l'ancien, s'il est remis) en service ;
     *                         {@code null} = au prochain redémarrage du proxy, quel qu'il soit
     */
    record Settings(Set<String> serveursIgnores, int intervalleSecondes, boolean listeServeurs, boolean refuser,
                    boolean majActive, int majIntervalleMinutes, MiseAJour.Sources sources, boolean testDemarrage, int validation,
                    LocalTime heureRedemarrage, ZoneId fuseau, List<Integer> annonces, ReglagesFloodgate floodgate,
                    String webhook, String nomWebhook, Map<String, String> messages, Minimum minimum) {
    }

    /**
     * Réglages du suivi de Floodgate.
     *
     * @param actif           cherche et pose les nouveaux builds de Floodgate
     * @param delaiDemarrage  minutes entre le démarrage du proxy et la première recherche
     * @param intervalle      minutes entre deux recherches
     * @param verifierEnPlace ne remplace qu'un jar identique au build officiel qu'il dit être
     * @param testDemarrage   démarre un proxy jetable avec le nouveau jar avant de le poser
     * @param source          adresse du projet sur download.geysermc.org
     * @param hotes           hôtes autorisés pour les requêtes
     * @param tailleMax       taille maximale d'un jar téléchargé, en octets
     */
    record ReglagesFloodgate(boolean actif, int delaiDemarrage, int intervalle, boolean verifierEnPlace,
                             boolean testDemarrage, String source, Set<String> hotes, long tailleMax) {
    }

    /** Dernière réponse d'un serveur interrogé. */
    record Reponse(Set<Integer> acceptes, Instant quand, Instant echec, String erreur) {
    }

    /** Texte de la liste des serveurs déjà mis en forme pour cette plage et ces réglages. */
    private record TexteListe(Plage plage, Settings settings, String texte) {
    }

    /** La plage réduite à la version minimum, calculée une fois par plage. */
    private record Restreinte(Plage de, Minimum minimum, Plage plage) {
    }

    static final class ConfigException extends Exception {
        final String fichier;

        ConfigException(String fichier, String message, Throwable cause) {
            super(message, cause);
            this.fichier = fichier;
        }
    }

    private final ProxyServer proxy;
    private final Logger logger;
    private final Path dataFolder;
    private final ScheduledExecutorService fil = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "SHVersions");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        return t;
    });
    private final Map<String, Reponse> reponses = new ConcurrentHashMap<>();
    private final Set<String> sansListe = ConcurrentHashMap.newKeySet();
    private final MiseAJour miseAJour;
    private final Path travail;
    private final Memoire memoire;
    private final Precedents precedents;
    private final RetourProxy retour;
    /** Mises à jour en service depuis ce démarrage, pas encore validées. */
    private volatile List<Precedents.Attente> aValider;
    private final List<ScheduledTask> redemarrage = new ArrayList<>();
    private volatile MajFloodgate majFloodgate;
    private volatile MajFloodgate.Bilan bilanFloodgate;
    private volatile Settings settings;
    private volatile Plage plage;
    private volatile MiseAJour.Bilan bilan;
    private volatile ZonedDateTime redemarrageA;
    private volatile TexteListe texteListe;
    private volatile Restreinte restreinte;
    /** Jour du dernier rappel de version envoyé à chaque joueur (rappels.yml). */
    private final Memoire rappels;
    private volatile String sortieSignalee;
    private ScheduledFuture<?> tacheSondes;
    private ScheduledFuture<?> tacheMaj;
    private ScheduledFuture<?> tacheFloodgate;

    @Inject
    public SHVersions(ProxyServer proxy, Logger logger, @DataDirectory Path dataFolder) {
        this.proxy = proxy;
        this.logger = logger;
        this.dataFolder = dataFolder;
        this.travail = dataFolder.resolve("travail");
        this.memoire = new Memoire(dataFolder.resolve("etat.yml"));
        this.precedents = new Precedents(dataFolder, memoire);
        this.rappels = new Memoire(dataFolder.resolve("rappels.yml"));
        this.miseAJour = new MiseAJour(travail, precedents);
        this.retour = new RetourProxy(precedents, memoire);
        // Dès le chargement : un démarrage qui n'irait pas au bout est quand même compté
        this.aValider = retour.commencer();
    }

    @Subscribe
    public void onInit(ProxyInitializeEvent event) {
        CommandMeta meta = proxy.getCommandManager().metaBuilder("shversions").plugin(this).build();
        proxy.getCommandManager().register(meta, new AdminCommand());
        fil.execute(() -> retour.demarrer(jarsDesPlugins()));
        try {
            miseAJour.nettoyer();
        } catch (IOException e) {
            logger.warn("Dossier de travail impossible a vider : {}", e.getMessage());
        }
        try {
            settings = load();
        } catch (ConfigException e) {
            settings = disabled();
            // Sans la trace : elle citerait la ligne fautive, qui peut porter l'adresse du webhook
            logger.error("Configuration illisible ({} : {}), plugin en pause jusqu'a /shversions reload", e.fichier, e.getMessage());
            return;
        }
        planifier();
        annoncerMinimum(settings);
        if (!aValider.isEmpty()) {
            fil.execute(this::controlerDemarrage);
            fil.schedule(this::validerDemarrage, settings.validation(), TimeUnit.MINUTES);
        }
        logger.info("Velocity {} connait Minecraft jusqu'a {} ; mise a jour automatique {}",
            proxy.getVersion().getVersion(), ProtocolVersion.MAXIMUM_VERSION.getMostRecentSupportedVersion(),
            settings.majActive() ? "active" : "coupee");
    }

    @Subscribe
    public void onShutdown(ProxyShutdownEvent event) {
        fil.shutdownNow();
    }

    /** Liste des serveurs : la version du proxy devient le texte liste-serveurs, compatible ou non selon la plage. */
    @Subscribe(priority = ORDRE_LISTE)
    public void onPing(ProxyPingEvent event) {
        Settings s = settings;
        Plage p = s == null ? null : enVigueur(s.minimum());
        if (s == null || !s.listeServeurs() || p == null) {
            return;
        }
        ProtocolVersion version = event.getConnection().getProtocolVersion();
        boolean acceptee = !version.isUnknown() && p.accepte(version.getProtocol());
        String modele = text(s.messages(), "liste-serveurs");
        String texte;
        if (modele.contains("{version}")) {
            texte = SECTION.serialize(LEGACY.deserialize(remplir(modele, p, version)));
        } else {
            // Même texte pour tous les joueurs : mis en forme une fois par plage
            TexteListe cache = texteListe;
            if (cache == null || cache.plage() != p || cache.settings() != s) {
                cache = new TexteListe(p, s, SECTION.serialize(LEGACY.deserialize(remplir(modele, p, version))));
                texteListe = cache;
            }
            texte = cache.texte();
        }
        event.setPing(event.getPing().asBuilder()
            .version(new ServerPing.Version(acceptee ? version.getProtocol() : -1, texte)).build());
    }

    /**
     * Refus avant l'authentification : version plus ancienne que la version minimum une fois la date venue, ou version que le réseau
     * n'accepte pas. Un joueur Bedrock n'est jamais concerné par la version minimum.
     */
    @Subscribe(priority = ORDRE_CONNEXION)
    public void onPreLogin(PreLoginEvent event) {
        Settings s = settings;
        if (s == null || !event.getResult().isAllowed()) {
            return;
        }
        ProtocolVersion version = event.getConnection().getProtocolVersion();
        Minimum m = s.minimum();
        // Floodgate force le mode hors ligne de ses joueurs juste avant : les deux ensemble désignent un joueur Bedrock
        if (m != null && event.getResult().isForceOfflineMode() && bedrock(() -> Bedrock.pseudo(event.getUsername()))) {
            m = null;
        }
        if (m != null && m.enVigueur(Instant.now()) && m.concerne(version) && minimumApplicable(m)) {
            logger.info("{} refuse : Minecraft {} (protocole {}), version minimum {}", event.getUsername(), nom(version),
                version.getProtocol(), m.version());
            refuser(event, remplirMinimum(text(s.messages(), "version-minimum-refus"), m, version));
            return;
        }
        Plage p = enVigueur(m);
        if (!s.refuser() || p == null || !version.isUnknown() && p.accepte(version.getProtocol())) {
            return;
        }
        logger.info("{} refuse : Minecraft {} (protocole {}), versions acceptees {} a {}", event.getUsername(),
            nom(version), version.getProtocol(), p.min(), p.max());
        refuser(event, remplir(text(s.messages(), "connexion-refusee"), p, version));
    }

    private static void refuser(PreLoginEvent event, String texte) {
        event.setResult(PreLoginEvent.PreLoginComponentResult.denied(LEGACY.deserialize(texte)));
    }

    // ------------------------------------------------------------------ version minimum

    /** Après l'arrivée sur un serveur : le rappel aux joueurs dont la version ne passera plus. */
    @Subscribe
    public void onArrivee(ServerPostConnectEvent event) {
        Settings s = settings;
        Player joueur = event.getPlayer();
        if (s == null || s.minimum() == null || s.minimum().rappelJours() == 0 || !s.minimum().concerne(joueur.getProtocolVersion())) {
            return;
        }
        proxy.getScheduler().buildTask(this, () -> rappeler(joueur)).delay(s.minimum().delaiSecondes(), TimeUnit.SECONDS).schedule();
    }

    private void rappeler(Player joueur) {
        Settings s = settings;
        Minimum m = s.minimum();
        Instant maintenant = Instant.now();
        ProtocolVersion version = joueur.getProtocolVersion();
        String serveur = joueur.getCurrentServer().map(c -> c.getServerInfo().getName().toLowerCase(Locale.ROOT)).orElse(null);
        if (m == null || m.rappelJours() == 0 || m.enVigueur(maintenant) || !m.concerne(version) || !minimumApplicable(m)
            || !joueur.isActive() || serveur == null || m.pasSur().contains(serveur)
            || bedrock(() -> Bedrock.joueur(joueur.getUniqueId()))) {
            return;
        }
        if (noterRappel(rappels, joueur.getUniqueId(), LocalDate.ofInstant(maintenant, m.date().getZone()), m.rappelJours())) {
            joueur.sendMessage(LEGACY.deserialize(remplirMinimum(text(s.messages(), "version-minimum-rappel"), m, version)));
        }
    }

    /** Vrai, et noté, si ce joueur n'a pas eu de rappel depuis {@code tousLesJours} jours : un rappel par jour quand il vaut 1. */
    static boolean noterRappel(Memoire rappels, UUID joueur, LocalDate jour, int tousLesJours) {
        synchronized (rappels) {
            String dernier = rappels.lire(joueur.toString());
            // Les dates s'écrivent année-mois-jour : leur ordre est celui du texte
            if (dernier != null && dernier.compareTo(jour.minusDays(tousLesJours).toString()) > 0) {
                return false;
            }
            rappels.retenir(joueur.toString(), jour.toString());
            return true;
        }
    }

    private boolean bedrock(BooleanSupplier question) {
        if (!proxy.getPluginManager().isLoaded("floodgate")) {
            return false;
        }
        try {
            return question.getAsBoolean();
        } catch (RuntimeException | LinkageError e) {
            logger.warn("Floodgate ne dit pas si ce joueur est sur Bedrock : {}", e.toString());
            return false;
        }
    }

    /** Une version minimum que le réseau n'accepte pas fermerait la porte à tout le monde : elle est alors laissée de côté. */
    private boolean minimumApplicable(Minimum m) {
        Plage p = plage;
        return p == null || p.protocoles().last() >= m.protocole();
    }

    /** Les versions acceptées en ce moment : à partir de la date, celles d'en dessous de la version minimum en sortent. */
    private Plage enVigueur(Minimum m) {
        Plage p = plage;
        if (p == null || m == null || !m.enVigueur(Instant.now())) {
            return p;
        }
        Restreinte r = restreinte;
        if (r == null || r.de() != p || r.minimum() != m) {
            restreinte = r = new Restreinte(p, m, p.depuis(m.protocole(), SHVersions::nomMin));
        }
        return r.plage();
    }

    private String remplirMinimum(String texte, Minimum m, ProtocolVersion version) {
        Plage p = plage;
        return texte.replace("{version}", nom(version)).replace("{minimum}", m.version())
            .replace("{max}", p == null ? ProtocolVersion.MAXIMUM_VERSION.getMostRecentSupportedVersion() : p.max())
            .replace("{date}", m.jour()).replace("{heure}", m.heure());
    }

    private void annoncerMinimum(Settings s) {
        Minimum m = s.minimum();
        if (m != null) {
            logger.info("Version minimum : Minecraft {} a partir du {} ({})", m.version(), m.date().format(HEURE),
                m.enVigueur(Instant.now()) ? "en vigueur" : "rappel dans le chat d'ici la");
        }
    }

    // ------------------------------------------------------------------ tâches de fond

    private synchronized void planifier() {
        if (tacheSondes != null) {
            tacheSondes.cancel(false);
        }
        if (tacheMaj != null) {
            tacheMaj.cancel(false);
        }
        if (tacheFloodgate != null) {
            tacheFloodgate.cancel(false);
        }
        Settings s = settings;
        tacheSondes = fil.scheduleWithFixedDelay(this::sonderSansErreur, 3, s.intervalleSecondes(), TimeUnit.SECONDS);
        if (s.majActive()) {
            tacheMaj = fil.scheduleWithFixedDelay(() -> verifierMiseAJour(null), 60L,
                TimeUnit.MINUTES.toSeconds(s.majIntervalleMinutes()), TimeUnit.SECONDS);
        } else {
            tacheMaj = null;
        }
        majFloodgate = new MajFloodgate(travail, s.floodgate(), memoire, precedents);
        if (s.floodgate().actif()) {
            tacheFloodgate = fil.scheduleWithFixedDelay(() -> verifierFloodgate(null),
                s.floodgate().delaiDemarrage() * 60L, s.floodgate().intervalle() * 60L, TimeUnit.SECONDS);
        } else {
            tacheFloodgate = null;
        }
    }

    private void sonderSansErreur() {
        try {
            sonder();
        } catch (RuntimeException e) {
            logger.warn("Interrogation des serveurs interrompue : {}", e.toString());
        }
    }

    /** Interroge chaque serveur du proxy (sauf les ignorés) et recalcule la plage acceptée. */
    private void sonder() {
        Settings s = settings;
        Set<String> presents = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        int protocole = ProtocolVersion.MAXIMUM_VERSION.getProtocol();
        for (RegisteredServer serveur : proxy.getAllServers()) {
            String nom = serveur.getServerInfo().getName();
            if (s.serveursIgnores().contains(nom.toLowerCase(Locale.ROOT))) {
                continue;
            }
            presents.add(nom);
            try {
                Sonde.Reponse r = Sonde.interroger(serveur.getServerInfo().getAddress(), protocole, SONDE_DELAI_MS);
                if (sArrete(r, reponses.get(nom))) {
                    throw new IOException("ViaVersion n'y repond plus");
                }
                reponses.put(nom, new Reponse(r.acceptes(), Instant.now(), null, null));
                signalerSansListe(nom, r);
            } catch (IOException e) {
                // Un serveur éteint (redémarrage) garde sa dernière réponse
                reponses.compute(nom, (k, avant) -> avant == null
                    ? new Reponse(null, null, Instant.now(), e.getMessage())
                    : new Reponse(avant.acceptes(), avant.quand(), Instant.now(), e.getMessage()));
            }
        }
        reponses.keySet().removeIf(nom -> !presents.contains(nom));
        sansListe.removeIf(nom -> !presents.contains(nom));
        recalculer();
    }

    /**
     * Un serveur qui s'arrête répond encore quelques secondes sans ViaVersion : prise au mot, cette réponse ne laisserait entrer que la
     * version du serveur dans tout le réseau jusqu'à l'interrogation suivante. À la deuxième de suite, il ne donne vraiment plus sa liste.
     */
    static boolean sArrete(Sonde.Reponse r, Reponse avant) {
        return !r.liste() && avant != null && avant.acceptes() != null && avant.acceptes().size() > 1 && avant.echec() == null;
    }

    /**
     * Une fois par serveur : sans la liste de ViaVersion, seule la version du serveur compte et la plage de tout le
     * réseau s'y réduit. Signalé de nouveau s'il la retire après l'avoir donnée.
     */
    private void signalerSansListe(String nom, Sonde.Reponse r) {
        if (r.liste()) {
            sansListe.remove(nom);
        } else if (sansListe.add(nom)) {
            ProtocolVersion version = ProtocolVersion.getProtocolVersion(r.protocole());
            logger.warn("{} n'annonce pas les versions qu'il accepte : seule sa version ({}) compte pour le reseau. "
                + "ViaVersion de ce serveur : send-supported-versions: true", nom,
                version == ProtocolVersion.UNKNOWN ? "protocole " + r.protocole() : version.getMostRecentSupportedVersion());
        }
    }

    private void recalculer() {
        Map<String, Set<Integer>> connues = new TreeMap<>();
        reponses.forEach((nom, r) -> {
            if (r.acceptes() != null) {
                connues.put(nom, r.acceptes());
            }
        });
        List<Integer> duProxy = ProtocolVersion.SUPPORTED_VERSIONS.stream().map(ProtocolVersion::getProtocol).toList();
        Plage nouvelle = Plage.calculer(duProxy, connues,
            p -> ProtocolVersion.getProtocolVersion(p).getVersionIntroducedIn(),
            p -> ProtocolVersion.getProtocolVersion(p).getMostRecentSupportedVersion());
        Plage avant = plage;
        plage = nouvelle;
        if (nouvelle != null && !nouvelle.memeQue(avant)) {
            logger.info("Versions acceptees : {} a {} ({})", nouvelle.min(), nouvelle.max(),
                String.join(", ", nouvelle.serveurs()));
        } else if (nouvelle == null && avant != null) {
            logger.warn("Plus aucune version commune entre le proxy et les serveurs : liste des serveurs et connexions "
                + "laissees a Velocity");
        }
        signalerSortie();
    }

    /** Une fois par version : la dernière version de Minecraft que le proxy connaît mais que des serveurs refusent. */
    private void signalerSortie() {
        MiseAJour.Bilan b = bilan;
        Plage p = plage;
        if (b == null || b.sortie() == null || p == null || b.sortie().equals(sortieSignalee)) {
            return;
        }
        ProtocolVersion version = versionNommee(b.sortie());
        if (version == null || p.accepte(version.getProtocol())) {
            return;
        }
        List<String> refusent = new ArrayList<>();
        reponses.forEach((nom, r) -> {
            if (r.acceptes() != null && !r.acceptes().contains(version.getProtocol())) {
                refusent.add(nom);
            }
        });
        refusent.sort(String.CASE_INSENSITIVE_ORDER);
        sortieSignalee = b.sortie();
        logger.warn("Minecraft {} : le proxy l'accepte, pas encore {} (ViaVersion a mettre a jour)", b.sortie(),
            String.join(", ", refusent));
    }

    /**
     * Cherche un Velocity qui connaît la dernière version de Minecraft et le pose s'il le faut.
     *
     * @param demandeur expéditeur de /shversions check, {@code null} pour la recherche périodique
     */
    private void verifierMiseAJour(CommandSource demandeur) {
        Settings s = settings;
        if (!s.majActive()) {
            if (demandeur != null) {
                send(demandeur, s.messages(), "check-fini", "{etat}", text(s.messages(), "maj-coupee"));
            }
            return;
        }
        MiseAJour.Bilan resultat;
        try {
            Path jar = jarDuProxy();
            MiseAJour.VersionVelocity enPlace = MiseAJour.VersionVelocity.lire(proxy.getVersion().getVersion());
            EssaiProxy.Testeur testeur = s.testDemarrage()
                ? candidat -> new EssaiProxy(travail).comparer(jar, greffons(null), candidat, greffons(null)) : null;
            resultat = miseAJour.verifier(jar, enPlace, nom -> versionNommee(nom) != null,
                p -> !ProtocolVersion.getProtocolVersion(p).isUnknown(), s.sources(), testeur);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        } catch (Essai.ImpossibleException e) {
            essaiImpossible(e);
            resultat = new MiseAJour.Bilan(Instant.now(), MiseAJour.Etat.ERREUR, null, null, e.getMessage());
        } catch (IOException | RuntimeException e) {
            resultat = new MiseAJour.Bilan(Instant.now(), MiseAJour.Etat.ERREUR, null, null, motif(e));
        }
        MiseAJour.Bilan avant = bilan;
        bilan = resultat;
        boolean nouveau = avant == null || avant.etat() != resultat.etat()
            || !String.valueOf(avant.detail()).equals(String.valueOf(resultat.detail()));
        switch (resultat.etat()) {
            case POSE -> {
                if (avant == null || avant.etat() != MiseAJour.Etat.POSE || !resultat.build().equals(avant.build())) {
                    retour.noter();
                    logger.info("Velocity {} connait Minecraft {} : {}", resultat.build().nom(), resultat.sortie(),
                        resultat.detail());
                    prevenirStaff("pose-velocity", true, "{build}", resultat.build().nom(), "{sortie}", resultat.sortie());
                }
                planifierRedemarrage("Velocity " + resultat.build().nom() + " pour Minecraft " + resultat.sortie(),
                    "redemarrage-annonce", "redemarrage-deconnexion", resultat.sortie());
            }
            case ESSAI_RATE -> {
                String cle = "velocity.essai-rate";
                boolean dire = !memoire.dejaAnnonce(cle, resultat.build().nom());
                if (dire) {
                    memoire.retenir(cle, resultat.build().nom());
                }
                prevenirStaff("essai-rate-velocity", dire, "{build}", resultat.build().nom(), "{sortie}", resultat.sortie(),
                    "{detail}", resultat.detail());
            }
            case EN_ATTENTE -> {
                if (nouveau) {
                    logger.info("Minecraft {} pas encore connue du proxy : {}", resultat.sortie(), resultat.detail());
                }
            }
            case ERREUR -> {
                if (nouveau) {
                    logger.warn("Mise a jour de Velocity : {}", resultat.detail());
                }
            }
            case A_JOUR -> {
            }
        }
        signalerSortie();
        if (demandeur != null) {
            send(demandeur, s.messages(), "check-fini", "{etat}", describe(s.messages(), resultat));
        }
    }

    /**
     * Cherche un build de Floodgate plus récent et le pose s'il le faut.
     *
     * @param demandeur expéditeur de /shversions check, {@code null} pour la recherche périodique
     */
    private void verifierFloodgate(CommandSource demandeur) {
        Settings s = settings;
        if (!s.floodgate().actif()) {
            if (demandeur != null) {
                send(demandeur, s.messages(), "check-floodgate", "{etat}", text(s.messages(), "floodgate-coupe"));
            }
            return;
        }
        MajFloodgate.Bilan resultat;
        try {
            Path jar = jarDePlugin(MajFloodgate.FLOODGATE);
            Path proxyJar = s.floodgate().testDemarrage() ? jarDuProxy() : null;
            EssaiProxy.Testeur testeur = proxyJar != null
                ? candidat -> new EssaiProxy(travail).comparer(proxyJar, greffons(null), proxyJar, greffons(candidat)) : null;
            resultat = majFloodgate.verifier(jar, testeur);
            if (resultat.etat() == MajFloodgate.Etat.ERREUR && resultat.detail().startsWith(Essai.IMPOSSIBLE)) {
                essaiImpossible(new IOException(resultat.detail()));
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        } catch (IOException | RuntimeException e) {
            resultat = new MajFloodgate.Bilan(Instant.now(), MajFloodgate.Etat.ERREUR, null, motif(e), false);
        }
        MajFloodgate.Bilan avant = bilanFloodgate;
        bilanFloodgate = resultat;
        boolean nouveau = avant == null || avant.etat() != resultat.etat()
            || !String.valueOf(avant.detail()).equals(String.valueOf(resultat.detail()));
        switch (resultat.etat()) {
            case POSE -> {
                retour.noter();
                prevenirStaff("pose-floodgate", true, "{detail}", resultat.detail(), "{build}", resultat.cible());
            }
            case NON_OFFICIEL -> prevenirStaff("non-officiel-floodgate", resultat.annoncer(), "{detail}",
                resultat.detail(), "{build}", String.valueOf(resultat.cible()));
            case ERREUR -> {
                if (resultat.annoncer()) {
                    prevenirStaff("erreur-floodgate", true, "{detail}", resultat.detail());
                } else if (nouveau) {
                    logger.warn("Mise a jour de Floodgate : {}", ascii(resultat.detail()));
                }
            }
            case ABSENT, A_JOUR -> {
                if (nouveau) {
                    logger.info("{}", ascii(resultat.detail()));
                }
            }
        }
        if (demandeur != null) {
            send(demandeur, s.messages(), "check-floodgate", "{etat}", decrireFloodgate(s.messages(), resultat));
        }
    }

    /**
     * Les plugins du proxy, pour un essai. Leur jar est relu sur le disque : c'est celui du prochain démarrage.
     *
     * @param floodgate jar à mettre à la place de Floodgate, {@code null} : aucun
     */
    private List<EssaiProxy.Greffon> greffons(Path floodgate) {
        List<EssaiProxy.Greffon> greffons = new ArrayList<>();
        jarsDesPlugins().forEach((id, jar) -> greffons.add(new EssaiProxy.Greffon(id,
            floodgate != null && id.equals(MajFloodgate.FLOODGATE) ? floodgate : jar,
            // Son propre dossier garde des jars du proxy, pas des bibliothèques
            id.equals("shversions") ? null : dataFolder.resolveSibling(id))));
        return greffons;
    }

    private Map<String, Path> jarsDesPlugins() {
        Map<String, Path> jars = new TreeMap<>();
        proxy.getPluginManager().getPlugins().forEach(c -> c.getDescription().getSource().filter(Files::isRegularFile)
            .ifPresent(jar -> jars.put(c.getDescription().getId(), jar)));
        return jars;
    }

    // ------------------------------------------------------------------ premier démarrage d'une nouvelle version

    /** Tous les plugins sont chargés : en manque-t-il depuis la mise à jour ? */
    private void controlerDemarrage() {
        for (Precedents.Attente a : aValider) {
            if (a.demarrages() > RetourProxy.DEMARRAGES) {
                revenir(a, "echec-boucle", "{n}", String.valueOf(RetourProxy.DEMARRAGES), "{minutes}", String.valueOf(settings.validation()));
            }
        }
        Set<String> manquants;
        try {
            manquants = retour.manquants(proxy.getPluginManager()::isLoaded, dataFolder.getParent());
        } catch (IOException e) {
            logger.warn("Plugins du proxy illisibles, seul Floodgate est verifie : {}", e.getMessage());
            manquants = new TreeSet<>();
        }
        Precedents.Attente floodgate = attente(MajFloodgate.FLOODGATE);
        if (floodgate != null) {
            manquants.remove(MajFloodgate.FLOODGATE);
            if (!proxy.getPluginManager().isLoaded(MajFloodgate.FLOODGATE)) {
                revenir(floodgate, "echec-floodgate");
            }
        }
        Precedents.Attente velocity = attente(MiseAJour.VELOCITY);
        if (velocity != null && !manquants.isEmpty()) {
            revenir(velocity, "echec-velocity", "{plugins}", String.join(", ", manquants));
        }
    }

    private Precedents.Attente attente(String nom) {
        return aValider.stream().filter(a -> a.nom().equals(nom)).findFirst().orElse(null);
    }

    /** La nouvelle version tient depuis quelques minutes : l'ancienne n'a plus à être gardée. */
    private void validerDemarrage() {
        controlerDemarrage();
        for (Precedents.Attente a : aValider) {
            precedents.oublier(a.nom());
            logger.info("{} {} : premier demarrage reussi, l'ancienne version gardee est effacee", a.nom(), a.version());
        }
        aValider = List.of();
    }

    /** Remet la version d'avant sur le disque, écarte la nouvelle, et prévoit le redémarrage du proxy à son heure habituelle. */
    private void revenir(Precedents.Attente a, String cle, String... remplacements) {
        aValider = aValider.stream().filter(autre -> !autre.nom().equals(a.nom())).toList();
        List<String> valeurs = new ArrayList<>(List.of(remplacements));
        valeurs.addAll(List.of("{nom}", a.nom().equals(MajFloodgate.FLOODGATE) ? "Floodgate" : a.nom(), "{build}", a.version(), "{avant}", a.avant()));
        try {
            precedents.remettre(a, a.cible());
        } catch (IOException e) {
            valeurs.addAll(List.of("{suite}", "Elle n'a pas pu être remise (" + e.getMessage() + ") : à faire à la main."));
            prevenirStaff(cle, true, valeurs.toArray(String[]::new));
            return;
        }
        ZonedDateTime quand = planifierRedemarrage(a.nom() + " " + a.avant() + " remis", "redemarrage-retour-annonce",
            "redemarrage-retour-deconnexion", "");
        valeurs.addAll(List.of("{suite}", quand == null ? text(settings.messages(), "suite-prochain")
            : text(settings.messages(), "suite-date").replace("{date}", quand.format(HEURE))));
        prevenirStaff(cle, true, valeurs.toArray(String[]::new));
    }

    /** Jar d'un plugin du proxy, {@code null} s'il n'est pas installé ou ne vient pas d'un jar. */
    private Path jarDePlugin(String id) {
        return proxy.getPluginManager().getPlugin(id).flatMap(c -> c.getDescription().getSource())
            .filter(Files::isRegularFile).orElse(null);
    }

    /** Console, puis webhook du staff si une adresse est configurée (envoi hors du fil du proxy). */
    private void prevenirStaff(String cle, boolean webhook, String... remplacements) {
        Settings s = settings;
        String texte = text(s.messages(), cle);
        for (int i = 0; i + 1 < remplacements.length; i += 2) {
            texte = texte.replace(remplacements[i], remplacements[i + 1]);
        }
        String simple = COULEURS.matcher(texte).replaceAll("");
        if (cle.startsWith("pose-")) {
            logger.info("{}", ascii(simple));
        } else {
            logger.warn("{}", ascii(simple));
        }
        if (webhook && Webhook.configure(s.webhook())) {
            String message = "**proxy** · " + simple;
            fil.execute(() -> {
                String erreur = Webhook.envoyer(s.webhook(), s.nomWebhook(), message);
                if (erreur != null) {
                    logger.warn("Webhook Discord : {}", erreur);
                }
            });
        }
    }

    /** L'essai échoue même avec les jars en place : rien ne sera posé tant que ça dure, le staff doit le savoir (une seule fois). */
    private void essaiImpossible(IOException e) {
        boolean dire = !memoire.dejaAnnonce("essai-impossible", e.getMessage());
        if (dire) {
            memoire.retenir("essai-impossible", e.getMessage());
            prevenirStaff("essai-impossible", true, "{detail}", e.getMessage());
        }
    }

    /** Un site injoignable n'a pas toujours de message. */
    private static String motif(Exception e) {
        return e.getMessage() == null ? "site injoignable (" + e.getClass().getSimpleName() + ")" : e.getMessage();
    }

    /** Texte sans accents pour la console du proxy, qui les affiche mal. */
    private static String ascii(String texte) {
        return java.text.Normalizer.normalize(texte, java.text.Normalizer.Form.NFD).replaceAll("\\p{M}", "");
    }

    private String decrireFloodgate(Map<String, String> m, MajFloodgate.Bilan b) {
        String cle = switch (b.etat()) {
            case A_JOUR -> "floodgate-a-jour";
            case POSE -> "floodgate-pose";
            case NON_OFFICIEL -> "floodgate-non-officiel";
            case ERREUR -> "floodgate-erreur";
            case ABSENT -> "floodgate-absent";
        };
        return text(m, cle).replace("{detail}", String.valueOf(b.detail())).replace("{cible}", String.valueOf(b.cible()))
            .replace("{date}", HEURE.withZone(settings.fuseau()).format(b.quand()));
    }

    /** Jar du proxy en place, trouvé par la classe du serveur : aucun chemin écrit en dur. */
    private Path jarDuProxy() throws IOException {
        try {
            Path jar = Path.of(proxy.getClass().getProtectionDomain().getCodeSource().getLocation().toURI());
            if (!Files.isRegularFile(jar) || !jar.getFileName().toString().endsWith(".jar")) {
                throw new IOException("le proxy ne tourne pas depuis un jar (" + jar + ")");
            }
            return jar;
        } catch (URISyntaxException | RuntimeException e) {
            throw new IOException("jar du proxy introuvable : " + e.getMessage());
        }
    }

    /**
     * Redémarrage qui met en service le jar posé, avec les annonces aux joueurs. Une seule planification.
     *
     * @param raison      ce que le redémarrage met en service, pour la console
     * @param annonce     texte dit aux joueurs avant
     * @param deconnexion texte des joueurs déconnectés
     * @return quand il aura lieu, {@code null} : au prochain redémarrage du proxy, quel qu'il soit
     */
    private synchronized ZonedDateTime planifierRedemarrage(String raison, String annonce, String deconnexion, String version) {
        Settings s = settings;
        if (s.heureRedemarrage() == null || redemarrageA != null) {
            return redemarrageA;
        }
        int annonceMax = s.annonces().stream().mapToInt(Integer::intValue).max().orElse(0);
        ZonedDateTime maintenant = ZonedDateTime.now(s.fuseau());
        ZonedDateTime quand = maintenant.with(s.heureRedemarrage()).withSecond(0).withNano(0);
        while (!quand.isAfter(maintenant.plusMinutes(annonceMax + 1L))) {
            quand = quand.plusDays(1);
        }
        redemarrageA = quand;
        long dans = Duration.between(maintenant, quand).toMillis();
        for (int minutes : s.annonces()) {
            long delai = dans - TimeUnit.MINUTES.toMillis(minutes);
            if (delai > 0) {
                redemarrage.add(proxy.getScheduler().buildTask(this, () -> proxy.sendMessage(LEGACY.deserialize(
                    text(settings.messages(), annonce).replace("{minutes}", String.valueOf(minutes))
                        .replace("{version}", version)))).delay(delai, TimeUnit.MILLISECONDS).schedule());
            }
        }
        redemarrage.add(proxy.getScheduler().buildTask(this, () -> {
            logger.info("Redemarrage du proxy : {}", ascii(raison));
            proxy.shutdown(LEGACY.deserialize(text(settings.messages(), deconnexion).replace("{version}", version)));
        }).delay(dans, TimeUnit.MILLISECONDS).schedule());
        logger.info("Redemarrage du proxy prevu le {} : {}", quand.format(HEURE), ascii(raison));
        return quand;
    }

    // ------------------------------------------------------------------ commande

    private final class AdminCommand implements SimpleCommand {

        @Override
        public void execute(Invocation invocation) {
            CommandSource source = invocation.source();
            String[] args = invocation.arguments();
            String sub = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
            if (sub.equals("status") && can(source, STATUS)) {
                status(source);
                return;
            }
            if (sub.equals("check") && can(source, CHECK)) {
                send(source, settings.messages(), "check-lance");
                fil.execute(() -> {
                    sonderSansErreur();
                    verifierMiseAJour(source);
                    verifierFloodgate(source);
                });
                return;
            }
            if (sub.equals("reload") && can(source, RELOAD)) {
                reload(source);
                return;
            }
            send(source, settings.messages(), "usage", "{subcommands}", String.join("|", usable(source)));
        }

        // Sans aucun droit d'admin, Velocity ne l'exécute pas et passe la commande au serveur de jeu
        @Override
        public boolean hasPermission(Invocation invocation) {
            return !usable(invocation.source()).isEmpty();
        }

        @Override
        public List<String> suggest(Invocation invocation) {
            String[] args = invocation.arguments();
            if (args.length > 1) {
                return List.of();
            }
            String typed = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
            return usable(invocation.source()).stream().filter(name -> name.startsWith(typed)).toList();
        }
    }

    private List<String> usable(CommandSource source) {
        List<String> result = new ArrayList<>();
        if (can(source, STATUS)) {
            result.add("status");
        }
        if (can(source, CHECK)) {
            result.add("check");
        }
        if (can(source, RELOAD)) {
            result.add("reload");
        }
        return result;
    }

    // Velocity ne propage pas les enfants d'un nœud : le parent est testé aussi
    private static boolean can(CommandSource source, String node) {
        return source.hasPermission(node) || source.hasPermission(ADMIN);
    }

    private void status(CommandSource source) {
        Settings s = settings;
        Map<String, String> m = s.messages();
        Plage p = plage;
        send(source, m, p == null ? "status-plage-inconnue" : "status-plage",
            "{min}", p == null ? "" : p.min(), "{max}", p == null ? "" : p.max(),
            "{serveurs}", p == null ? "" : String.join(", ", p.serveurs()));
        Minimum minimum = s.minimum();
        if (minimum != null) {
            send(source, m, minimum.enVigueur(Instant.now()) ? "status-minimum-en-vigueur" : "status-minimum-prevu",
                "{minimum}", minimum.version(), "{date}", minimum.date().format(HEURE));
        }
        new TreeMap<>(reponses).forEach((nom, r) -> {
            if (r.acceptes() == null) {
                send(source, m, "status-serveur-muet", "{serveur}", nom, "{erreur}", String.valueOf(r.erreur()));
                return;
            }
            TreeSet<Integer> tri = new TreeSet<>(r.acceptes());
            send(source, m, r.echec() != null && r.echec().isAfter(r.quand()) ? "status-serveur-eteint" : "status-serveur",
                "{serveur}", nom, "{min}", nomMin(tri.first()), "{max}", nomMax(tri.last()),
                "{date}", HEURE.withZone(s.fuseau()).format(r.quand()));
        });
        send(source, m, "status-velocity", "{version}", proxy.getVersion().getVersion(),
            "{max}", ProtocolVersion.MAXIMUM_VERSION.getMostRecentSupportedVersion());
        for (Precedents.Attente a : aValider) {
            send(source, m, "status-validation", "{nom}", a.nom(), "{build}", a.version());
        }
        MiseAJour.Bilan b = bilan;
        send(source, m, "status-maj", "{etat}", b == null ? text(m, s.majActive() ? "maj-jamais" : "maj-coupee")
            : describe(m, b));
        ZonedDateTime r = redemarrageA;
        if (r != null) {
            send(source, m, "status-redemarrage", "{date}", r.format(HEURE));
        }
        statusFloodgate(source, s);
    }

    private void statusFloodgate(CommandSource source, Settings s) {
        Map<String, String> m = s.messages();
        Path jar = jarDePlugin("floodgate");
        if (jar == null) {
            send(source, m, "status-floodgate-absent");
            return;
        }
        Jars.Identite disque = Jars.identite(jar);
        String enService = proxy.getPluginManager().getPlugin("floodgate")
            .map(c -> c.getDescription().getVersion().orElse("?")).orElse("?");
        String surDisque = disque == null ? "?" : disque.version();
        send(source, m, "status-floodgate", "{version}", enService, "{attente}", enService.equals(surDisque) ? ""
            : text(m, "status-floodgate-attente").replace("{version}", surDisque));
        MajFloodgate.Bilan b = bilanFloodgate;
        send(source, m, "status-floodgate-maj", "{etat}", b == null ? text(m, s.floodgate().actif()
            ? "floodgate-jamais" : "floodgate-coupe") : decrireFloodgate(m, b));
    }

    private String describe(Map<String, String> m, MiseAJour.Bilan b) {
        String cle = switch (b.etat()) {
            case A_JOUR -> "maj-a-jour";
            case EN_ATTENTE -> "maj-en-attente";
            case POSE -> "maj-pose";
            case ESSAI_RATE -> "maj-essai-rate";
            case ERREUR -> "maj-erreur";
        };
        return text(m, cle).replace("{sortie}", String.valueOf(b.sortie()))
            .replace("{build}", b.build() == null ? "-" : b.build().nom())
            .replace("{detail}", String.valueOf(b.detail()))
            .replace("{date}", HEURE.withZone(settings.fuseau()).format(b.quand()));
    }

    private void reload(CommandSource source) {
        Settings next;
        try {
            next = load();
        } catch (ConfigException e) {
            logger.error("Rechargement refuse, ancienne configuration gardee ({} : {})", e.fichier, e.getMessage());
            send(source, settings.messages(), "reload-error", "{fichier}", e.fichier, "{erreur}", e.getMessage());
            return;
        }
        settings = next;
        planifier();
        annoncerMinimum(next);
        logger.info("Configuration rechargee (liste des serveurs : {}, refus a la connexion : {}, mise a jour : {})",
            next.listeServeurs(), next.refuser(), next.majActive());
        send(source, next.messages(), "reload-ok");
    }

    // ------------------------------------------------------------------ textes

    /** Remplit {min}, {max} et {version} (version du joueur). */
    private static String remplir(String texte, Plage p, ProtocolVersion version) {
        return texte.replace("{min}", p.min()).replace("{max}", p.max()).replace("{version}", nom(version));
    }

    private static String nom(ProtocolVersion version) {
        return version.isUnknown() || version.isLegacy() ? "?" : version.getMostRecentSupportedVersion();
    }

    private static String nomMin(int protocole) {
        ProtocolVersion v = ProtocolVersion.getProtocolVersion(protocole);
        return v.isUnknown() ? String.valueOf(protocole) : v.getVersionIntroducedIn();
    }

    private static String nomMax(int protocole) {
        ProtocolVersion v = ProtocolVersion.getProtocolVersion(protocole);
        return v.isUnknown() ? String.valueOf(protocole) : v.getMostRecentSupportedVersion();
    }

    /** Version du proxy qui porte ce nom de version de Minecraft, {@code null} si le proxy ne la connaît pas. */
    static ProtocolVersion versionNommee(String nom) {
        for (ProtocolVersion v : ProtocolVersion.SUPPORTED_VERSIONS) {
            if (v.getVersionsSupportedBy().contains(nom)) {
                return v;
            }
        }
        return null;
    }

    /** Texte de messages.yml ; une clé absente du fichier du serveur prend le texte du jar. */
    private String text(Map<String, String> messages, String key) {
        String text = messages.get(key);
        return text != null ? text : jarMessages().getOrDefault(key, key);
    }

    private void send(CommandSource source, Map<String, String> messages, String key, String... replacements) {
        String text = text(messages, key);
        for (int i = 0; i + 1 < replacements.length; i += 2) {
            text = text.replace(replacements[i], replacements[i + 1]);
        }
        source.sendMessage(LEGACY.deserialize(text));
    }

    // ------------------------------------------------------------------ chargement

    private Settings disabled() {
        return new Settings(Set.of(), 300, false, false, false, 60, new MiseAJour.Sources("", "", Set.of()), true, 5, null, ZoneId.systemDefault(),
            List.of(), new ReglagesFloodgate(false, 10, 360, true, true, "https://download.geysermc.org/v2/projects/floodgate",
                Set.of("download.geysermc.org"), 64L * 1024 * 1024), "", "SkyHand", jarMessages(), null);
    }

    /** Lit les deux fichiers et valide tout avant de rendre les nouveaux réglages. */
    private Settings load() throws ConfigException {
        Map<String, Object> config = read("config.yml", CONTENUS_CONFIG);
        Map<String, String> messages = jarMessages();
        messages.putAll(textes(read("messages.yml")));
        return parse(config, messages);
    }

    /** Réglages tirés du config.yml déjà lu ; séparé de la lecture des fichiers pour les tests. */
    static Settings parse(Map<String, Object> config, Map<String, String> messages) throws ConfigException {
        Map<?, ?> versions = section(config, "versions");
        Map<?, ?> maj = section(config, "mise-a-jour");
        Set<String> ignores = new TreeSet<>();
        if (versions.get("serveurs-ignores") instanceof List<?> liste) {
            liste.forEach(nom -> ignores.add(String.valueOf(nom).trim().toLowerCase(Locale.ROOT)));
        }
        int intervalle = entier(versions, "intervalle-secondes", 300, "versions");
        if (intervalle < 10) {
            throw new ConfigException("config.yml", "versions.intervalle-secondes doit valoir au moins 10", null);
        }
        int majIntervalle = entier(maj, "intervalle-minutes", 60, "mise-a-jour");
        if (majIntervalle < 5) {
            throw new ConfigException("config.yml", "mise-a-jour.intervalle-minutes doit valoir au moins 5", null);
        }
        Set<String> canaux = new TreeSet<>();
        if (maj.get("canaux") instanceof List<?> liste) {
            liste.forEach(c -> canaux.add(String.valueOf(c).trim().toUpperCase(Locale.ROOT)));
        }
        if (canaux.isEmpty()) {
            throw new ConfigException("config.yml", "mise-a-jour.canaux doit nommer au moins un canal (STABLE, BETA)",
                null);
        }
        int validation = entier(maj, "validation-minutes", 5, "mise-a-jour");
        if (validation < 1) {
            throw new ConfigException("config.yml", "mise-a-jour.validation-minutes doit valoir au moins 1", null);
        }
        MiseAJour.Sources sources = new MiseAJour.Sources(adresse(maj, "manifeste", "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json"),
            adresse(maj, "source", "https://fill.papermc.io/v3/projects/velocity"), Set.copyOf(canaux));
        LocalTime heure = null;
        Object valeur = maj.get("heure-redemarrage");
        if (valeur instanceof Number n && n.longValue() >= 0 && n.longValue() < 24 * 60) {
            // Sans guillemets, YAML lit 3:00 comme un nombre en base 60 (180) : c'est le nombre de minutes
            heure = LocalTime.of(n.intValue() / 60, n.intValue() % 60);
        } else if (valeur != null && !String.valueOf(valeur).isBlank()) {
            try {
                heure = LocalTime.parse(String.valueOf(valeur).trim(), HEURE_MINUTE);
            } catch (DateTimeParseException e) {
                throw new ConfigException("config.yml", "mise-a-jour.heure-redemarrage doit etre une heure HH:MM ou vide",
                    null);
            }
        }
        ZoneId fuseau;
        try {
            fuseau = maj.get("fuseau") == null ? ZoneId.systemDefault() : ZoneId.of(String.valueOf(maj.get("fuseau")));
        } catch (RuntimeException e) {
            throw new ConfigException("config.yml", "mise-a-jour.fuseau inconnu (exemple : Europe/Paris)", null);
        }
        List<Integer> annonces = new ArrayList<>();
        if (maj.get("annonces-minutes") instanceof List<?> liste) {
            for (Object o : liste) {
                if (!(o instanceof Number n) || n.intValue() <= 0) {
                    throw new ConfigException("config.yml", "mise-a-jour.annonces-minutes : des nombres de minutes", null);
                }
                annonces.add(n.intValue());
            }
        }
        for (String cle : List.of("liste-serveurs", "connexion-refusee", "pose-floodgate", "non-officiel-floodgate",
            "erreur-floodgate")) {
            if (messages.get(cle) == null) {
                throw new ConfigException("messages.yml", cle + " absent", null);
            }
        }
        Map<?, ?> discord = config.get("discord") instanceof Map<?, ?> d ? d : Map.of();
        return new Settings(Set.copyOf(ignores), intervalle, !Boolean.FALSE.equals(versions.get("liste-serveurs")),
            !Boolean.FALSE.equals(versions.get("refuser-a-la-connexion")), !Boolean.FALSE.equals(maj.get("actif")),
            majIntervalle, sources, !Boolean.FALSE.equals(maj.get("test-de-demarrage")), validation, heure, fuseau,
            List.copyOf(annonces), floodgate(config), String.valueOf(discord.get("webhook") == null ? "" : discord.get("webhook")).trim(),
            String.valueOf(discord.get("nom") == null ? "SkyHand" : discord.get("nom")).trim(), Map.copyOf(messages),
            Minimum.lire(config));
    }

    private static String adresse(Map<?, ?> section, String cle, String defaut) throws ConfigException {
        String valeur = section.get(cle) == null ? defaut : String.valueOf(section.get(cle)).trim();
        // http vers cette machine seulement, pour les essais
        if (!valeur.startsWith("https://") && !valeur.startsWith("http://127.0.0.1") || valeur.endsWith("/")) {
            throw new ConfigException("config.yml", "mise-a-jour." + cle + " doit etre une adresse https sans / a la fin", null);
        }
        return valeur;
    }

    /** Section floodgate de config.yml : valeurs vérifiées avant d'être gardées. */
    private static ReglagesFloodgate floodgate(Map<String, Object> config) throws ConfigException {
        Map<?, ?> f = section(config, "floodgate");
        int delai = entier(f, "delai-demarrage-minutes", 10, "floodgate");
        if (delai < 0) {
            throw new ConfigException("config.yml", "floodgate.delai-demarrage-minutes ne peut pas etre negatif", null);
        }
        int intervalle = entier(f, "intervalle-minutes", 360, "floodgate");
        if (intervalle < 5) {
            throw new ConfigException("config.yml", "floodgate.intervalle-minutes doit valoir au moins 5", null);
        }
        String source = String.valueOf(f.get("source") == null ? "" : f.get("source")).trim();
        if (source.isEmpty() || source.endsWith("/")) {
            throw new ConfigException("config.yml", "floodgate.source doit etre une adresse sans / a la fin", null);
        }
        Set<String> hotes = new TreeSet<>();
        if (f.get("hotes-autorises") instanceof List<?> liste) {
            liste.forEach(h -> hotes.add(String.valueOf(h).trim().toLowerCase(Locale.ROOT)));
        }
        if (hotes.isEmpty()) {
            throw new ConfigException("config.yml", "floodgate.hotes-autorises doit nommer au moins un hote", null);
        }
        int tailleMo = entier(f, "taille-max-mo", 64, "floodgate");
        if (tailleMo < 1) {
            throw new ConfigException("config.yml", "floodgate.taille-max-mo doit valoir au moins 1", null);
        }
        return new ReglagesFloodgate(!Boolean.FALSE.equals(f.get("actif")), delai, intervalle,
            !Boolean.FALSE.equals(f.get("verifier-jar-en-place")), !Boolean.FALSE.equals(f.get("test-de-demarrage")),
            source, Set.copyOf(hotes), tailleMo * 1024L * 1024L);
    }

    private static int entier(Map<?, ?> section, String cle, int defaut, String nomSection) throws ConfigException {
        Object v = section.get(cle);
        if (v == null) {
            return defaut;
        }
        if (!(v instanceof Number n)) {
            throw new ConfigException("config.yml", nomSection + "." + cle + " doit etre un nombre", null);
        }
        return n.intValue();
    }

    private static Map<?, ?> section(Map<String, Object> config, String key) throws ConfigException {
        if (config.get(key) instanceof Map<?, ?> section) {
            return section;
        }
        throw new ConfigException("config.yml", "section " + key + " absente ou invalide", null);
    }

    /** Textes du messages.yml du jar : valeurs par défaut des clés absentes du fichier du serveur. */
    private Map<String, String> jarMessages() {
        try {
            return textes(FichierYaml.lire("messages.yml", FichierYaml.duJar("messages.yml")));
        } catch (IOException e) {
            logger.error("messages.yml du jar illisible", e);
            return new HashMap<>();
        }
    }

    private static Map<String, String> textes(Map<String, Object> contenu) {
        Map<String, String> textes = new HashMap<>();
        contenu.forEach((cle, valeur) -> {
            if (valeur != null) {
                textes.put(cle, String.valueOf(valeur));
            }
        });
        return textes;
    }

    /** Lit un fichier du dossier du plugin, créé depuis le jar s'il manque et complété par ses options nouvelles. */
    private Map<String, Object> read(String nom, String... contenus) throws ConfigException {
        try {
            return FichierYaml.charger(dataFolder, nom, logger::info, logger::warn, contenus);
        } catch (FichierYaml.Illisible e) {
            throw new ConfigException(nom, (e.ligne() > 0 ? "ligne " + e.ligne() + " : " : "") + e.probleme(), e);
        } catch (IOException e) {
            throw new ConfigException(nom, e.getMessage(), e);
        }
    }
}
