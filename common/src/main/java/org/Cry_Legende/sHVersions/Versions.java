package org.Cry_Legende.sHVersions;

import java.util.Comparator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Comparaison des numéros de version (5.13.2, 4.3.2-SNAPSHOT, 5.13.3-SNAPSHOT+1171). */
public final class Versions {

    private static final Pattern RELEASE = Pattern.compile("\\d+(\\.\\d+)*");
    private static final Pattern BUILD = Pattern.compile("\\+(\\d+)$");

    private Versions() {
    }

    /**
     * Ordre des versions : 4.10.0 > 4.3.2 > 4.3.2-SNAPSHOT > 4.3.1. Une version finale passe avant sa préversion ;
     * deux préversions du même numéro se départagent par leur numéro de build (+1171).
     */
    public static final Comparator<String> ORDRE = (a, b) -> {
        String[] pa = sansBuild(a).split("-", 2);
        String[] pb = sansBuild(b).split("-", 2);
        String[] na = pa[0].split("\\.");
        String[] nb = pb[0].split("\\.");
        for (int i = 0; i < Math.max(na.length, nb.length); i++) {
            int x = i < na.length ? nombre(na[i]) : 0;
            int y = i < nb.length ? nombre(nb[i]) : 0;
            if (x != y) {
                return Integer.compare(x, y);
            }
        }
        int final_ = Boolean.compare(pa.length == 1, pb.length == 1);
        return final_ != 0 ? final_ : Integer.compare(build(a), build(b));
    };

    /** Version publiée : des nombres séparés par des points, sans -SNAPSHOT ni suffixe maison. */
    public static boolean estRelease(String version) {
        return version != null && RELEASE.matcher(version.trim()).matches();
    }

    /** « 2.2.5-SNAPSHOT » devient « 2.2.5 » : les nombres seuls, pour comparer un jar à une sortie du site officiel. */
    public static String nombres(String version) {
        if (version == null) {
            return "";
        }
        String v = sansBuild(version.trim());
        int tiret = v.indexOf('-');
        int espace = v.indexOf(' ');
        int fin = v.length();
        if (tiret >= 0) {
            fin = Math.min(fin, tiret);
        }
        if (espace >= 0) {
            fin = Math.min(fin, espace);
        }
        return v.substring(0, fin);
    }

    /** Premier nombre de la version (5 pour 5.13.2), -1 s'il n'y en a pas. */
    public static int majeure(String version) {
        Matcher m = Pattern.compile("^(\\d+)").matcher(version == null ? "" : version.trim());
        return m.find() ? Integer.parseInt(m.group(1)) : -1;
    }

    /** « 5.13.3-SNAPSHOT+1171 » devient « 5.13.3-SNAPSHOT » : ce qui est écrit dans le jar. */
    public static String sansBuild(String version) {
        return BUILD.matcher(version).replaceFirst("");
    }

    private static int build(String version) {
        Matcher m = BUILD.matcher(version);
        return m.find() ? Integer.parseInt(m.group(1)) : -1;
    }

    private static int nombre(String texte) {
        try {
            return Integer.parseInt(texte.trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
