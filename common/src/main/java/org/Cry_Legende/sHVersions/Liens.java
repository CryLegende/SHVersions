package org.Cry_Legende.sHVersions;

import java.io.IOException;
import java.io.InputStream;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.constantpool.ClassEntry;
import java.lang.classfile.constantpool.MemberRefEntry;
import java.lang.classfile.constantpool.PoolEntry;
import java.nio.file.Path;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Vérifie, sans rien charger, qu'un plugin trouve dans un autre tout ce qu'il y appelle : classes, méthodes et champs.
 * Sert à marier un ViaBackwards et un ViaVersion de numéros différents : une méthode disparue ferait planter
 * ViaBackwards au démarrage du serveur, elle se voit ici avant de poser quoi que ce soit.
 */
public final class Liens {

    private Liens() {
    }

    private record Classe(Set<String> membres, Set<String> parents) {
    }

    /**
     * @param plugin   jar qui appelle
     * @param socle    jar qui doit répondre
     * @param prefixe  paquet suivi, avec des / (com/viaversion/) : le reste (serveur, Java) n'est pas regardé
     * @return ce qui manque, vide si tout est là
     */
    public static TreeSet<String> manquants(Path plugin, Path socle, String prefixe) throws IOException {
        Map<String, Classe> connues = new HashMap<>();
        TreeSet<String> manquants = new TreeSet<>();
        try {
            lire(socle, m -> connues.put(nom(m), classe(m)));
            lire(plugin, m -> connues.put(nom(m), classe(m)));
            lire(plugin, m -> {
                for (PoolEntry e : m.constantPool()) {
                    if (e instanceof MemberRefEntry ref) {
                        String proprietaire = ref.owner().asInternalName();
                        if (proprietaire.startsWith(prefixe) && connues.containsKey(proprietaire)
                            && !existe(connues, proprietaire, ref.name().stringValue() + ref.type().stringValue(),
                                new HashSet<>())) {
                            manquants.add(proprietaire + "." + ref.name().stringValue());
                        }
                    } else if (e instanceof ClassEntry c && c.asInternalName().startsWith(prefixe)
                        && !connues.containsKey(c.asInternalName())) {
                        manquants.add(c.asInternalName());
                    }
                }
            });
        } catch (IllegalArgumentException e) {
            throw new IOException("classe illisible : " + e.getMessage());
        }
        return manquants;
    }

    /** Un parent hors des deux jars (Java, serveur) peut porter le membre : dans le doute, il est tenu pour présent. */
    private static boolean existe(Map<String, Classe> connues, String classe, String membre, Set<String> vues) {
        if (!vues.add(classe) || classe.equals("java/lang/Object")) {
            return false;
        }
        Classe c = connues.get(classe);
        if (c == null || c.membres().contains(membre)) {
            return true;
        }
        for (String parent : c.parents()) {
            if (existe(connues, parent, membre, vues)) {
                return true;
            }
        }
        return membre.startsWith("getClass()") || membre.startsWith("hashCode()") || membre.startsWith("toString()")
            || membre.startsWith("equals(Ljava/lang/Object;)") || membre.startsWith("clone()");
    }

    private static String nom(ClassModel m) {
        return m.thisClass().asInternalName();
    }

    private static Classe classe(ClassModel m) {
        Set<String> membres = new HashSet<>();
        m.methods().forEach(x -> membres.add(x.methodName().stringValue() + x.methodType().stringValue()));
        m.fields().forEach(x -> membres.add(x.fieldName().stringValue() + x.fieldType().stringValue()));
        Set<String> parents = new HashSet<>();
        m.superclass().ifPresent(s -> parents.add(s.asInternalName()));
        m.interfaces().forEach(i -> parents.add(i.asInternalName()));
        return new Classe(membres, parents);
    }

    private static void lire(Path jar, java.util.function.Consumer<ClassModel> suite) throws IOException {
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            Enumeration<? extends ZipEntry> entrees = zip.entries();
            while (entrees.hasMoreElements()) {
                ZipEntry e = entrees.nextElement();
                if (e.getName().endsWith(".class") && !e.getName().startsWith("META-INF/")
                    && !e.getName().endsWith("module-info.class")) {
                    try (InputStream in = zip.getInputStream(e)) {
                        suite.accept(ClassFile.of().parse(in.readAllBytes()));
                    }
                }
            }
        }
    }
}
