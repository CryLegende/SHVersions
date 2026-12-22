package org.Cry_Legende.sHVersions;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.TabExecutor;
import org.bukkit.permissions.Permission;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * Tient ViaVersion et ViaBackwards à jour sur ce serveur : les nouvelles sorties sont posées dans le dossier
 * update de Paper et prennent effet au prochain démarrage. Ce serveur se suffit : il ne touche à aucun autre dossier.
 */
public final class SHVersions extends JavaPlugin implements TabExecutor {

    private static final String ADMIN = "shversions.admin";
    private static final List<String> SOUS_COMMANDES = List.of("status", "check", "reload");
    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.legacyAmpersand();
    private static final Pattern COULEURS = Pattern.compile("[&§][0-9a-fk-or]", Pattern.CASE_INSENSITIVE);
    private static final DateTimeFormatter HEURE = DateTimeFormatter.ofPattern("dd/MM HH:mm");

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
    private boolean demarrageControle;
    private volatile boolean enPanne;
    private ScheduledFuture<?> tache;

    @Override
    public void onEnable() {
        declarerPermissions();
        PluginCommand commande = getCommand("shversions");
        if (commande != null) {
            commande.setExecutor(this);
            commande.setTabCompleter(this);
        }
        memoire = new Memoire(getDataFolder().toPath().resolve("etat.yml"));
        try {
            reglages = chargement().charger();
        } catch (Reglages.ConfigException e) {
            getLogger().severe("Configuration illisible (" + e.fichier + " : " + e.getMessage()
                + "), plugin en pause jusqu'à /shversions reload");
            return;
        }
        planifier();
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
        maj = new MajVia(dossierPlugins(), getDataFolder().toPath().resolve("travail"), r, memoire);
        try {
            maj.nettoyer();
        } catch (IOException e) {
            getLogger().warning("Dossier de travail impossible à vider : " + e.getMessage());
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
            case POSE -> annoncer(r, enPanne ? "retour-via" : "pose-via", Map.of("{plugins}", String.join(" et ", resultat.poses())), true, true);
            case NON_OFFICIEL -> annoncer(r, "non-officiel", Map.of("{detail}", resultat.detail(),
                "{cible}", String.valueOf(resultat.cible())), nouveau || resultat.annoncer(), resultat.annoncer());
            case ERREUR -> {
                if ("empreinte".equals(resultat.plugin())) {
                    annoncer(r, "erreur-empreinte", Map.of("{detail}", resultat.detail()),
                        nouveau || resultat.annoncer(), resultat.annoncer());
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
        String simple = COULEURS.matcher(texte).replaceAll("");
        if (console && cle.equals("pose-via")) {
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
        envoyer(source, "status-maj", "{etat}", b == null ? texte(r.messages(),
            r.actif() ? "maj-jamais" : "maj-coupee") : decrire(r.messages(), b));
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
            case POSE -> "maj-pose";
            case NON_OFFICIEL -> "maj-non-officiel";
            case ERREUR -> "maj-erreur";
            case ABSENT -> "maj-absent";
        };
        return texte(m, cle).replace("{detail}", b.detail()).replace("{cible}", String.valueOf(b.cible()))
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
