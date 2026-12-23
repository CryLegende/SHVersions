package org.Cry_Legende.sHVersions;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.TabExecutor;
import org.bukkit.permissions.Permission;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Tient ViaVersion et ViaBackwards à jour sur ce serveur : les nouvelles sorties sont essayées sur un serveur jetable, posées dans le
 * dossier update de Paper, et prennent effet au prochain démarrage. Si ce démarrage se passe mal, la version d'avant revient toute seule.
 * Ce serveur ne touche à aucun autre dossier, sauf celui du proxy si on lui a demandé de le surveiller ({@link GardeProxy}).
 */
public final class SHVersions extends JavaPlugin implements TabExecutor {

    private static final String ADMIN = "shversions.admin";
    private static final List<String> SOUS_COMMANDES = List.of("status", "check", "reload");
    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.legacyAmpersand();
    private static final Pattern COULEURS = Pattern.compile("[&§][0-9a-fk-or]", Pattern.CASE_INSENSITIVE);
    private static final DateTimeFormatter HEURE = DateTimeFormatter.ofPattern("dd/MM HH:mm");
    /** Démarrages qu'une nouvelle version peut commencer sans jamais tenir : au-delà, elle fait planter le serveur en boucle. */
    private static final int DEMARRAGES = 3;
    /** Protocoles acceptés avant la mise à jour (etat.yml). */
    private static final String ACCEPTEES = "via.acceptees";
    private static final String REDEMARRAGE = "via.redemarrage";
    private static final String BOUCLE = "via.boucle";

    private final ScheduledExecutorService fil = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "SHVersions");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        return t;
    });
    private volatile Reglages reglages;
    private volatile MajVia maj;
    private volatile MajVia.Bilan bilan;
    private volatile Instant prochaine;
    private Memoire memoire;
    private Precedents precedents;
    /** Mises à jour de Via en service depuis ce démarrage, pas encore validées. */
    private volatile List<Precedents.Attente> aValider = List.of();
    private boolean demarrageControle;
    private volatile boolean enPanne;
    private String erreurProxy;
    private ScheduledFuture<?> tache;
    private ScheduledFuture<?> garde;

    /** Avant tous les onEnable : un démarrage qui n'irait pas au bout est quand même compté. */
    @Override
    public void onLoad() {
        memoire = new Memoire(getDataFolder().toPath().resolve("etat.yml"));
        precedents = new Precedents(getDataFolder().toPath(), memoire);
        List<Precedents.Attente> attentes = new ArrayList<>();
        for (Precedents.Attente a : precedents.attentes(MajVia.VIA_VERSION, MajVia.VIA_BACKWARDS)) {
            if (Precedents.enPlace(a)) {
                attentes.add(precedents.compter(a));
            } else if (Files.notExists(MajVia.miseEnAttente(a.cible()))) {
                // Le jar a été changé à la main : il n'y a plus rien à valider
                precedents.oublier(a.nom());
            }
        }
        if (attentes.stream().anyMatch(a -> a.demarrages() > DEMARRAGES)) {
            // Le serveur plante en boucle avant même le premier tick : on n'attend pas d'y arriver
            try {
                MajVia.revenir(precedents, attentes);
                memoire.retenir(BOUCLE, versions(attentes) + " | " + avant(attentes));
            } catch (IOException e) {
                getLogger().severe("Version d'avant de Via impossible à remettre : " + e.getMessage());
            }
            return;
        }
        aValider = List.copyOf(attentes);
    }

    @Override
    public void onEnable() {
        declarerPermissions();
        PluginCommand commande = getCommand("shversions");
        if (commande != null) {
            commande.setExecutor(this);
            commande.setTabCompleter(this);
        }
        try {
            reglages = chargement().charger();
        } catch (Reglages.ConfigException e) {
            getLogger().severe("Configuration illisible (" + e.fichier + " : " + e.getMessage()
                + "), plugin en pause jusqu'à /shversions reload");
            return;
        }
        planifier();
        String boucle = memoire.lire(BOUCLE);
        if (boucle != null) {
            memoire.oublier(BOUCLE);
            String[] v = boucle.split(" \\| ", 2);
            fil.execute(() -> direRetour(v[0], v[v.length - 1], texte(reglages.messages(), "raison-boucle").replace("{n}", String.valueOf(DEMARRAGES))
                .replace("{minutes}", String.valueOf(reglages.validation())), ""));
        }
        if (!aValider.isEmpty()) {
            // Premier tick : tous les plugins ont fini de s'activer
            getServer().getScheduler().runTask(this, this::controlerDemarrage);
            fil.schedule(this::validerVia, reglages.validation(), TimeUnit.MINUTES);
        }
        getLogger().info("Suivi de ViaVersion et de ViaBackwards " + (reglages.actif() ? "actif : première recherche dans "
            + reglages.delaiDemarrage() + " min, puis toutes les " + reglages.intervalle() + " min" : "coupé"));
    }

    @Override
    public void onDisable() {
        fil.shutdownNow();
    }

    private Chargement chargement() {
        return new Chargement(getDataFolder().toPath(), SHVersions.class, getLogger()::info, getLogger()::warning);
    }

    private Path dossierPlugins() {
        return getDataFolder().toPath().toAbsolutePath().getParent();
    }

    /** Nom du serveur dans les messages : celui de la configuration, sinon le nom de son dossier. */
    private String serveur() {
        Reglages r = reglages;
        if (r != null && !r.nomDuServeur().isEmpty()) {
            return r.nomDuServeur();
        }
        Path racine = dossierPlugins().getParent();
        return racine == null || racine.getFileName() == null ? "serveur" : racine.getFileName().toString();
    }

    // ------------------------------------------------------------------ recherche

    private synchronized void planifier() {
        if (tache != null) {
            tache.cancel(false);
            tache = null;
        }
        Reglages r = reglages;
        Path travail = getDataFolder().toPath().resolve("travail");
        maj = new MajVia(dossierPlugins(), travail, r, memoire, precedents, r.essai() == null ? null : essai(travail, r),
            Clock.systemUTC());
        // Restes d'un arrêt brutal. Sur le fil du plugin : un essai en cours pendant un reload finit d'abord, son dossier est dedans.
        MajVia recherche = maj;
        fil.execute(() -> {
            try {
                recherche.nettoyer();
            } catch (IOException e) {
                getLogger().warning("Dossier de travail impossible à vider : " + e.getMessage());
            }
        });
        if (garde != null) {
            garde.cancel(false);
            garde = null;
        }
        if (!r.proxy().isEmpty()) {
            Path proxy = racine().resolve(r.proxy()).normalize();
            GardeProxy surveillance = new GardeProxy(proxy, Duration.ofMinutes(r.proxyDelai()), new GardeProxy.Reelle(), Clock.systemUTC());
            if (surveillance.trouve()) {
                getLogger().info("Surveillance du proxy active (" + proxy + ")");
            } else {
                getLogger().warning("proxy.dossier dans config.yml : pas de proxy Velocity dans " + proxy + ", il n'est pas surveillé");
            }
            garde = fil.scheduleWithFixedDelay(() -> garderProxy(surveillance), 30, 20, TimeUnit.SECONDS);
        }
        if (!r.actif()) {
            prochaine = null;
            return;
        }
        prochaine = Instant.now().plusSeconds(r.delaiDemarrage() * 60L);
        tache = fil.scheduleWithFixedDelay(() -> {
            verifier(null);
            prochaine = Instant.now().plusSeconds(reglages.intervalle() * 60L);
        }, r.delaiDemarrage() * 60L, r.intervalle() * 60L, TimeUnit.SECONDS);
    }

    /**
     * Une recherche, sur le fil du plugin.
     *
     * @param demandeur celui qui l'a demandée par /shversions check, {@code null} pour la recherche périodique
     */
    private void verifier(CommandSender demandeur) {
        Reglages r = reglages;
        if (!aValider.isEmpty()) {
            // Une nouveauté à la fois : celle de ce démarrage doit d'abord tenir
            if (demandeur != null) {
                envoyer(demandeur, "check-fini", "{etat}", texte(r.messages(), "maj-a-valider").replace("{plugins}", versions(aValider)));
            }
            return;
        }
        if (!demarrageControle) {
            demarrageControle = true;
            enPanne = !demarre(MajVia.VIA_VERSION) || !demarre(MajVia.VIA_BACKWARDS);
        }
        if (enPanne) {
            maj.signalerPanne();
        }
        MajVia.Bilan resultat;
        try {
            resultat = maj.verifier();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        } catch (RuntimeException e) {
            resultat = new MajVia.Bilan(Instant.now(), MajVia.Etat.ERREUR, null, List.of(), String.valueOf(e), null,
                false);
        }
        MajVia.Bilan avant = bilan;
        bilan = resultat;
        boolean nouveau = avant == null || avant.etat() != resultat.etat() || !avant.detail().equals(resultat.detail());
        switch (resultat.etat()) {
            case POSE -> {
                if (!enPanne) {
                    retenirAcceptees();
                }
                annoncer(r, enPanne ? "retour-via" : "pose-via", Map.of("{plugins}", String.join(" et ", resultat.poses())), true, true);
            }
            case TROUVE -> {
                if (nouveau) {
                    getLogger().info(COULEURS.matcher(decrire(r.messages(), resultat)).replaceAll(""));
                }
                essaiCetteNuit(r);
            }
            case ESSAI_LENT -> {
                if (nouveau) {
                    getLogger().info(COULEURS.matcher(decrire(r.messages(), resultat)).replaceAll(""));
                }
            }
            case ESSAI_RATE -> annoncer(r, "essai-rate", Map.of("{detail}", resultat.detail()), true, true);
            case NON_OFFICIEL -> annoncer(r, "non-officiel", Map.of("{detail}", resultat.detail(),
                "{cible}", String.valueOf(resultat.cible())), nouveau || resultat.annoncer(), resultat.annoncer());
            case ERREUR -> {
                if ("empreinte".equals(resultat.plugin())) {
                    annoncer(r, "erreur-empreinte", Map.of("{detail}", resultat.detail()),
                        nouveau || resultat.annoncer(), resultat.annoncer());
                } else if ("essai".equals(resultat.plugin())) {
                    annoncer(r, "essai-impossible", Map.of("{detail}", resultat.detail()), nouveau || resultat.annoncer(),
                        resultat.annoncer());
                } else if (nouveau) {
                    getLogger().warning("Mise à jour de Via : " + resultat.detail());
                }
            }
            case ABSENT -> {
                if (nouveau) {
                    getLogger().info(resultat.detail());
                }
            }
            case A_JOUR -> {
                if (nouveau) {
                    getLogger().info("Via : " + resultat.detail());
                }
            }
        }
        if (demandeur != null) {
            envoyer(demandeur, "check-fini", "{etat}", decrire(r.messages(), resultat));
        }
    }

    // ------------------------------------------------------------------ essai

    private Path racine() {
        return dossierPlugins().getParent();
    }

    private EssaiVia essai(Path travail, Reglages r) {
        Path racine = racine();
        String depot = System.getProperty("bundlerRepoDir", "");
        return new EssaiVia(dossierPlugins(), travail, racine.resolve(System.getProperty("java.class.path", "")).normalize(),
            racine.resolve(depot).normalize(), r.essai(), this::acceptees, this::nomDeVersion);
    }

    /** La nouvelle version trouvée hors de l'heure creuse est essayée au début de celle-ci, quelques minutes après les autres serveurs. */
    private void essaiCetteNuit(Reglages r) {
        ZonedDateTime maintenant = ZonedDateTime.now(r.fuseau());
        ZonedDateTime debut = maintenant.with(r.essai().debut()).withSecond(0).withNano(0);
        if (!debut.isAfter(maintenant)) {
            debut = debut.plusDays(1);
        }
        long dans = Duration.between(maintenant, debut).toSeconds() + ThreadLocalRandom.current().nextInt(60, 900);
        if (dans < r.intervalle() * 60L) {
            fil.schedule(() -> verifier(null), dans, TimeUnit.SECONDS);
        }
    }

    /** Protocoles que ce serveur accepte en ce moment, demandés comme le ferait la liste des serveurs d'un joueur. */
    private Set<Integer> acceptees() throws IOException {
        String ip = getServer().getIp();
        return Sonde.interroger(new InetSocketAddress(ip.isBlank() || ip.equals("0.0.0.0") ? "127.0.0.1" : ip, getServer().getPort()),
            getServer().getUnsafe().getProtocolVersion(), 5000).acceptes();
    }

    /** Ce que ce serveur accepte juste avant la mise à jour : la nouvelle version devra accepter au moins ça. */
    private void retenirAcceptees() {
        try {
            memoire.retenir(ACCEPTEES, String.join(",", new TreeSet<>(acceptees()).stream().map(String::valueOf).toList()));
        } catch (IOException e) {
            memoire.oublier(ACCEPTEES);
        }
    }

    /** Nom de Minecraft d'un protocole (« 1.20.1 ») d'après ViaVersion s'il tourne, sinon son numéro. */
    private String nomDeVersion(int protocole) {
        Plugin via = getServer().getPluginManager().getPlugin(MajVia.VIA_VERSION);
        try {
            if (via != null && via.isEnabled()) {
                Class<?> versions = Class.forName("com.viaversion.viaversion.api.protocol.version.ProtocolVersion", true,
                    via.getClass().getClassLoader());
                Object version = versions.getMethod("getProtocol", int.class).invoke(null, protocole);
                return String.valueOf(versions.getMethod("getName").invoke(version));
            }
        } catch (ReflectiveOperationException | LinkageError e) {
            // ViaVersion a changé : le numéro suffit
        }
        return "(protocole " + protocole + ")";
    }

    // ------------------------------------------------------------------ premier démarrage d'une nouvelle version

    /** Tous les plugins sont activés : ViaVersion et ViaBackwards en font-ils partie ? */
    private void controlerDemarrage() {
        Map<String, String> m = reglages.messages();
        String cle = !demarre(MajVia.VIA_VERSION) ? "via" : !demarre(MajVia.VIA_BACKWARDS) ? "backwards" : null;
        if (cle != null) {
            String perte = texte(m, "perte-" + cle).replace("{minecraft}", getServer().getMinecraftVersion());
            fil.execute(() -> revenir(texte(m, "raison-" + cle), perte));
        }
    }

    /** La nouvelle version a tenu quelques minutes : si le serveur accepte toujours les mêmes versions, l'ancienne n'a plus à être gardée. */
    private void validerVia() {
        List<Precedents.Attente> attentes = aValider;
        if (attentes.isEmpty()) {
            return;
        }
        Reglages r = reglages;
        String avant = memoire.lire(ACCEPTEES);
        try {
            Set<Integer> perdues = avant == null || avant.isBlank() ? Set.of()
                : EssaiVia.perdues(Arrays.stream(avant.split(",")).map(Integer::valueOf).collect(Collectors.toSet()), acceptees());
            if (!perdues.isEmpty()) {
                String versions = EssaiVia.noms(perdues, this::nomDeVersion);
                revenir(texte(r.messages(), "raison-versions").replace("{versions}", versions),
                    texte(r.messages(), "perte-versions").replace("{versions}", versions));
                return;
            }
        } catch (IOException | RuntimeException e) {
            getLogger().warning("Versions acceptées par ce serveur illisibles (" + e.getMessage() + ") : seul le démarrage de Via est vérifié");
        }
        attentes.forEach(a -> precedents.oublier(a.nom()));
        aValider = List.of();
        annoncer(r, "validee-via", Map.of("{plugins}", versions(attentes)), true, false);
    }

    /** Remet la version d'avant et écarte la nouvelle. */
    private void revenir(String raison, String perte) {
        List<Precedents.Attente> attentes = aValider;
        if (attentes.isEmpty()) {
            return;
        }
        aValider = List.of();
        try {
            MajVia.revenir(precedents, attentes);
        } catch (IOException e) {
            annoncer(reglages, "echec-via-erreur", Map.of("{plugins}", versions(attentes), "{raison}", raison, "{erreur}",
                String.valueOf(e.getMessage())), true, true);
            return;
        }
        direRetour(versions(attentes), avant(attentes), raison, perte);
    }

    /** Prévient le staff de ce qui a été annulé et de ce que les joueurs perdent, puis redémarre une fois si ce serveur en a le droit. */
    private void direRetour(String nouvelles, String avant, String raison, String perte) {
        Reglages r = reglages;
        // Une seule fois par version : si l'ancienne ne démarre pas non plus, le problème est ailleurs
        boolean redemarre = r.redemarrer() && !memoire.dejaAnnonce(REDEMARRAGE, nouvelles);
        annoncer(r, "echec-via", Map.of("{plugins}", nouvelles, "{raison}", raison, "{perte}", redemarre ? "" : perte, "{avant}", avant,
            "{suite}", texte(r.messages(), redemarre ? "suite-redemarrage" : "suite-demarrage")), true, true);
        if (redemarre) {
            memoire.retenir(REDEMARRAGE, nouvelles);
            getServer().getScheduler().runTask(this, () -> getServer().shutdown());
        }
    }

    /** « ViaVersion 5.13.3 et ViaBackwards 5.13.3 » */
    private static String versions(List<Precedents.Attente> attentes) {
        return String.join(" et ", attentes.stream().map(a -> a.nom() + " " + a.version()).toList());
    }

    /** Les mêmes, dans leur version d'avant. */
    private static String avant(List<Precedents.Attente> attentes) {
        return String.join(" et ", attentes.stream().map(a -> a.nom() + " " + a.avant()).toList());
    }

    // ------------------------------------------------------------------ surveillance du proxy

    private void garderProxy(GardeProxy surveillance) {
        try {
            GardeProxy.Constat c = surveillance.passer();
            if (c != null) {
                annoncer(reglages, c.repond() ? "proxy-remis" : "proxy-muet", Map.of("{plugins}", versions(c.remises()), "{avant}", avant(c.remises()),
                    "{minutes}", String.valueOf(Math.max(1, c.fermeture().toMinutes()))), true, true);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException | RuntimeException e) {
            if (!String.valueOf(e.getMessage()).equals(erreurProxy)) {
                erreurProxy = String.valueOf(e.getMessage());
                getLogger().warning("Surveillance du proxy : " + e);
            }
        }
    }

    /** Le jar de ce plugin est là et le serveur l'a mis en service (ou il n'y a pas de jar). */
    private boolean demarre(String plugin) {
        return maj.enPlace(plugin).isEmpty() || getServer().getPluginManager().isPluginEnabled(plugin);
    }

    /**
     * Console, puis webhook du staff si une adresse est configurée (envoi depuis le fil du plugin, jamais celui du
     * serveur). La console le répète à chaque démarrage tant que ça dure ; le webhook, une seule fois.
     */
    private void annoncer(Reglages r, String cle, Map<String, String> valeurs, boolean console, boolean webhook) {
        String texte = texte(r.messages(), cle).replace("{serveur}", serveur());
        for (Map.Entry<String, String> e : valeurs.entrySet()) {
            texte = texte.replace(e.getKey(), e.getValue());
        }
        String simple = COULEURS.matcher(texte).replaceAll("").replaceAll(" {2,}", " ").trim();
        if (console && (cle.equals("pose-via") || cle.equals("validee-via"))) {
            getLogger().info(simple);
        } else if (console) {
            getLogger().warning(simple);
        }
        if (webhook && Webhook.configure(r.webhook())) {
            String erreur = Webhook.envoyer(r.webhook(), r.nomWebhook(), "**" + serveur() + "** · " + simple);
            if (erreur != null) {
                getLogger().warning("Webhook Discord : " + erreur);
            }
        }
    }

    // ------------------------------------------------------------------ commande

    @Override
    public boolean onCommand(CommandSender source, Command commande, String label, String[] args) {
        Reglages r = reglages;
        Map<String, String> m = r != null ? r.messages() : chargement().messagesDuJar();
        String sous = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
        if (sous.equals("reload") && peut(source, "reload")) {
            recharger(source);
        } else if (r == null) {
            envoyer(source, "pause");
        } else if (sous.equals("status") && peut(source, "status")) {
            status(source, r);
        } else if (sous.equals("check") && peut(source, "check")) {
            envoyer(source, "check-lance");
            fil.execute(() -> verifier(source));
        } else {
            envoyer(source, "usage", "{subcommands}", String.join("|", utilisables(source)));
        }
        return true;
    }

    private void status(CommandSender source, Reglages r) {
        for (String plugin : List.of(MajVia.VIA_VERSION, MajVia.VIA_BACKWARDS)) {
            MajVia.EnPlace p = maj.enPlace(plugin).orElse(null);
            if (p == null) {
                envoyer(source, "status-absent", "{plugin}", plugin);
            } else {
                envoyer(source, "status-plugin", "{plugin}", plugin, "{version}", p.version(), "{fichier}",
                    p.jar().getFileName().toString(), "{attente}", p.enAttente() == null ? ""
                        : texte(r.messages(), "status-attente").replace("{version}", p.enAttente()));
            }
        }
        MajVia.Bilan b = bilan;
        List<Precedents.Attente> attentes = aValider;
        envoyer(source, "status-maj", "{etat}", !attentes.isEmpty() ? texte(r.messages(), "maj-a-valider").replace("{plugins}", versions(attentes))
            : b == null ? texte(r.messages(), r.actif() ? "maj-jamais" : "maj-coupee") : decrire(r.messages(), b));
        Instant suite = prochaine;
        if (suite != null) {
            envoyer(source, "status-prochaine", "{date}", HEURE.withZone(fuseau()).format(suite));
        }
    }

    private ZoneId fuseau() {
        Reglages r = reglages;
        return r == null ? ZoneId.systemDefault() : r.fuseau();
    }

    private String decrire(Map<String, String> m, MajVia.Bilan b) {
        String cle = switch (b.etat()) {
            case A_JOUR -> "maj-a-jour";
            case TROUVE -> "maj-trouve";
            case ESSAI_RATE -> "maj-essai-rate";
            case ESSAI_LENT -> "maj-essai-lent";
            case POSE -> "maj-pose";
            case NON_OFFICIEL -> "maj-non-officiel";
            case ERREUR -> "maj-erreur";
            case ABSENT -> "maj-absent";
        };
        Reglages.Essai essai = reglages.essai();
        return texte(m, cle).replace("{detail}", b.detail()).replace("{cible}", String.valueOf(b.cible()))
            .replace("{debut}", essai == null ? "" : essai.debut().toString()).replace("{fin}", essai == null ? "" : essai.fin().toString())
            .replace("{date}", HEURE.withZone(fuseau()).format(b.quand()));
    }

    private void recharger(CommandSender source) {
        Reglages suivants;
        try {
            suivants = chargement().charger();
        } catch (Reglages.ConfigException e) {
            getLogger().severe("Rechargement refusé, ancienne configuration gardée (" + e.fichier + " : "
                + e.getMessage() + ")");
            envoyer(source, "reload-error", "{fichier}", e.fichier, "{erreur}", e.getMessage());
            return;
        }
        reglages = suivants;
        planifier();
        getLogger().info("Configuration rechargée (suivi de Via " + (suivants.actif() ? "actif" : "coupé") + ")");
        envoyer(source, "reload-ok");
    }

    @Override
    public List<String> onTabComplete(CommandSender source, Command commande, String label, String[] args) {
        if (args.length > 1) {
            return List.of();
        }
        String saisi = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
        return utilisables(source).stream().filter(n -> n.startsWith(saisi)).toList();
    }

    private List<String> utilisables(CommandSender source) {
        List<String> resultat = new ArrayList<>();
        for (String sous : SOUS_COMMANDES) {
            if (peut(source, sous)) {
                resultat.add(sous);
            }
        }
        return resultat;
    }

    private static boolean peut(CommandSender source, String sous) {
        return source.hasPermission(ADMIN + "." + sous) || source.hasPermission(ADMIN);
    }

    // ------------------------------------------------------------------ textes

    private String texte(Map<String, String> messages, String cle) {
        String t = messages.get(cle);
        return t != null ? t : chargement().messagesDuJar().getOrDefault(cle, cle);
    }

    private void envoyer(CommandSender source, String cle, String... remplacements) {
        Reglages r = reglages;
        String texte = texte(r != null ? r.messages() : Map.of(), cle);
        for (int i = 0; i + 1 < remplacements.length; i += 2) {
            texte = texte.replace(remplacements[i], remplacements[i + 1]);
        }
        Component message = LEGACY.deserialize(texte);
        source.sendMessage(message);
    }

    /** Un premier chargement à chaud n'enregistre pas les permissions de plugin.yml : elles le sont ici quand il en manque. */
    private void declarerPermissions() {
        PluginManager gestion = getServer().getPluginManager();
        for (Permission permission : getPluginMeta().getPermissions()) {
            if (gestion.getPermission(permission.getName()) == null) {
                gestion.addPermission(permission);
            }
        }
    }
}
