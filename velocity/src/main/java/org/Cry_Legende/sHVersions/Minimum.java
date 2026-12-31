package org.Cry_Legende.sHVersions;

import com.velocitypowered.api.network.ProtocolVersion;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Version minimum prévue à une date : avant, les joueurs plus anciens reçoivent un rappel dans le chat ; à partir de là, ils sont
 * refusés à la connexion. Rien à changer le jour venu : la date est comparée à chaque connexion.
 *
 * @param protocole     numéro de protocole de la version minimum
 * @param version       la même, telle qu'écrite dans config.yml
 * @param date          moment à partir duquel elle est exigée
 * @param rappelJours   un rappel tous les tant de jours à chaque joueur concerné, 0 : aucun
 * @param delaiSecondes entre l'arrivée sur un serveur et le rappel
 * @param pasSur        serveurs où le rappel n'est pas envoyé
 */
record Minimum(int protocole, String version, ZonedDateTime date, int rappelJours, int delaiSecondes, Set<String> pasSur) {

    private static final DateTimeFormatter SAISIE = DateTimeFormatter.ofPattern("d/M/uuuu H:mm").withResolverStyle(ResolverStyle.STRICT);
    private static final DateTimeFormatter MOIS = DateTimeFormatter.ofPattern("MMMM", Locale.FRANCE);
    private static final DateTimeFormatter HEURE = DateTimeFormatter.ofPattern("HH:mm");

    /** @return {@code null} sans section ou sans version : aucune version minimum prévue */
    static Minimum lire(Map<String, Object> config) throws SHVersions.ConfigException {
        if (!(config.get("version-minimum") instanceof Map<?, ?> s)) {
            return null;
        }
        String version = s.get("version") == null ? "" : String.valueOf(s.get("version")).trim();
        if (version.isEmpty()) {
            return null;
        }
        ProtocolVersion protocole = SHVersions.versionNommee(version);
        if (protocole == null) {
            throw erreur("version : " + version + " n'est pas une version connue du proxy (exemple : \"1.21.6\")");
        }
        ZoneId fuseau;
        try {
            fuseau = ZoneId.of(s.get("fuseau") == null ? "Europe/Paris" : String.valueOf(s.get("fuseau")));
        } catch (RuntimeException e) {
            throw erreur("fuseau inconnu (exemple : Europe/Paris)");
        }
        ZonedDateTime date;
        try {
            date = LocalDateTime.parse(String.valueOf(s.get("date")).trim(), SAISIE).atZone(fuseau);
        } catch (DateTimeParseException e) {
            throw erreur("date : ecrire le jour et l'heure ainsi, \"01/02/2027 06:00\"");
        }
        Set<String> pasSur = new TreeSet<>();
        if (s.get("rappel-pas-sur") instanceof List<?> liste) {
            liste.forEach(nom -> pasSur.add(String.valueOf(nom).trim().toLowerCase(Locale.ROOT)));
        }
        return new Minimum(protocole.getProtocol(), version, date, nombre(s, "rappel-jours", 1),
            nombre(s, "rappel-delai-secondes", 8), Set.copyOf(pasSur));
    }

    private static int nombre(Map<?, ?> section, String cle, int defaut) throws SHVersions.ConfigException {
        Object v = section.get(cle);
        if (v == null) {
            return defaut;
        }
        if (!(v instanceof Number n) || n.intValue() < 0) {
            throw erreur(cle + " doit etre un nombre positif ou nul");
        }
        return n.intValue();
    }

    private static SHVersions.ConfigException erreur(String texte) {
        return new SHVersions.ConfigException("config.yml", "version-minimum." + texte, null);
    }

    boolean enVigueur(Instant maintenant) {
        return !maintenant.isBefore(date.toInstant());
    }

    /** Version Java plus ancienne que la version minimum. Une version inconnue du proxy est plus récente, jamais concernée. */
    boolean concerne(ProtocolVersion joueur) {
        return !joueur.isUnknown() && joueur.getProtocol() < protocole;
    }

    /** « 1er février », « 15 mars ». */
    String jour() {
        return (date.getDayOfMonth() == 1 ? "1er" : String.valueOf(date.getDayOfMonth())) + " " + MOIS.format(date);
    }

    String heure() {
        return HEURE.format(date);
    }
}
