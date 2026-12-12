package io.github.b077as.json.internal;

import io.github.b077as.json.JsonBindException;
import io.github.b077as.json.annotation.JsonDiscriminator;
import io.github.b077as.json.annotation.JsonSubTypes;
import io.github.b077as.json.annotation.JsonTypeName;
import io.github.b077as.json.bind.NamingStrategy;

import java.lang.annotation.Annotation;
import java.lang.reflect.Modifier;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * Polymorphism over closed sets only: a {@code sealed} hierarchy, or a list in
 * {@link JsonSubTypes} (or Jackson's). The name in the input is only ever looked up in that list;
 * there is no path from input text to {@link Class#forName}.
 */
final class Hierarchy {

    private Hierarchy() {
    }

    /** How a hierarchy is written. {@code content} is empty unless values sit in an envelope. */
    record Tagging(String property, String content, NamingStrategy names) {
        boolean envelope() {
            return !content.isEmpty();
        }
    }

    private static final Tagging DEFAULT = new Tagging("type", "", NamingStrategy.AS_IS);

    /** The discriminator values of a class: it is written with {@code name} and read by any of {@code names}. */
    record Membership(Tagging tagging, String name, Set<String> names) {
    }

    static boolean isBase(Class<?> type) {
        return type.isAnnotationPresent(JsonSubTypes.class)
                || Foreign.jackson(type, "JsonSubTypes") != null
                || Foreign.jackson(type, "JsonTypeInfo") != null
                || type.isSealed() && !Binder.isPlatformClass(type);
    }

    private static boolean isConcrete(Class<?> type) {
        return !type.isInterface() && !Modifier.isAbstract(type.getModifiers());
    }

    /** JSON name to concrete class. The first name of a class is the one it is written with. */
    static Map<String, Class<?>> variants(Class<?> base) {
        Map<String, Class<?>> variants = new LinkedHashMap<>();
        collect(base, null, tagging(base).names(), variants, new HashSet<>());
        return variants;
    }

    private static void collect(Class<?> type, String explicitName, NamingStrategy naming,
                                Map<String, Class<?>> into, Set<Class<?>> seen) {
        if (!seen.add(type)) {
            return;
        }
        if (isConcrete(type)) {
            put(into, explicitName != null ? explicitName : defaultName(type, naming), type);
        }
        JsonSubTypes listed = type.getAnnotation(JsonSubTypes.class);
        Annotation jackson = Foreign.jackson(type, "JsonSubTypes");
        if (listed != null) {
            for (JsonSubTypes.Type entry : listed.value()) {
                child(type, entry.value(), entry.name(), naming, into, seen);
            }
        } else if (jackson != null) {
            for (Annotation entry : (Annotation[]) Foreign.value(jackson, "value")) {
                Class<?> subtype = (Class<?>) Foreign.value(entry, "value");
                child(type, subtype, Foreign.text(entry, "name"), naming, into, seen);
                Object aliases = Foreign.value(entry, "names");
                if (aliases != null) {
                    for (String alias : (String[]) aliases) {
                        put(into, alias, subtype);
                    }
                }
            }
        } else if (type.isSealed()) {
            for (Class<?> permitted : type.getPermittedSubclasses()) {
                collect(permitted, null, naming, into, seen);
            }
        }
    }

    private static void child(Class<?> parent, Class<?> subtype, String name, NamingStrategy naming,
                              Map<String, Class<?>> into, Set<Class<?>> seen) {
        if (!parent.isAssignableFrom(subtype)) {
            throw new JsonBindException(subtype.getName() + " is not a subtype of " + parent.getName());
        }
        collect(subtype, name.isEmpty() ? null : name, naming, into, seen);
    }

    private static void put(Map<String, Class<?>> into, String name, Class<?> type) {
        Class<?> other = into.put(name, type);
        if (other != null && other != type) {
            throw new JsonBindException("two subtypes are named '" + name + "': " + other.getName() + " and "
                    + type.getName() + " (use @JsonTypeName)");
        }
    }

    private static String defaultName(Class<?> type, NamingStrategy naming) {
        JsonTypeName own = type.getAnnotation(JsonTypeName.class);
        if (own != null) {
            return own.value();
        }
        Annotation jackson = Foreign.jackson(type, "JsonTypeName");
        String name = jackson == null ? "" : Foreign.text(jackson, "value");
        return name.isEmpty() ? naming.translate(type.getSimpleName()) : name;
    }

    /** The bases a class belongs to (itself included if it is one). */
    private static Set<Class<?>> bases(Class<?> type) {
        Set<Class<?>> bases = new LinkedHashSet<>();
        Set<Class<?>> seen = new HashSet<>();
        Deque<Class<?>> queue = new ArrayDeque<>();
        queue.add(type);
        while (!queue.isEmpty()) {
            Class<?> current = queue.poll();
            if (!seen.add(current) || Binder.isPlatformClass(current)) {
                continue;
            }
            if (isBase(current)) {
                bases.add(current);
            }
            if (current.getSuperclass() != null) {
                queue.add(current.getSuperclass());
            }
            for (Class<?> implemented : current.getInterfaces()) {
                queue.add(implemented);
            }
        }
        return bases;
    }

    static Tagging tagging(Class<?> type) {
        Tagging found = null;
        Set<Class<?>> candidates = bases(type);
        candidates.add(type);
        for (Class<?> base : candidates) {
            Tagging declared = declared(base);
            if (declared != null) {
                if (found != null && !found.equals(declared)) {
                    throw new JsonBindException("conflicting discriminator settings for " + type.getName());
                }
                found = declared;
            }
        }
        return found != null ? found : DEFAULT;
    }

    private static Tagging declared(Class<?> base) {
        JsonDiscriminator own = base.getAnnotation(JsonDiscriminator.class);
        if (own != null) {
            if (own.value().equals(own.content())) {
                throw new JsonBindException("discriminator and content must differ on " + base.getName());
            }
            return new Tagging(own.value(), own.content(), own.names());
        }
        Annotation info = Foreign.jackson(base, "JsonTypeInfo");
        if (info == null) {
            return null;
        }
        String use = Foreign.text(info, "use");
        if (!use.equals("NAME") && !use.equals("SIMPLE_NAME")) {
            // CLASS and friends are exactly the door that remote code execution came through.
            throw new JsonBindException("json77 only supports @JsonTypeInfo with names, not " + use + ": "
                    + base.getName());
        }
        String include = Foreign.text(info, "include");
        if (!include.isEmpty() && !include.equals("PROPERTY") && !include.equals("EXISTING_PROPERTY")) {
            throw new JsonBindException("unsupported @JsonTypeInfo include " + include + " on " + base.getName()
                    + " (use @JsonDiscriminator)");
        }
        String property = Foreign.text(info, "property");
        return new Tagging(property.isEmpty() ? "@type" : property, "", NamingStrategy.AS_IS);
    }

    /** {@code null} if the class is not part of a hierarchy. */
    static Membership membership(Class<?> type) {
        Set<Class<?>> bases = bases(type);
        // A concrete sealed class is also one of its own variants.
        if (!isConcrete(type) || type.isEnum()) {
            bases.remove(type);
        }
        if (bases.isEmpty() || type.isEnum()) {
            return null;
        }
        for (Class<?> base : bases) {
            Set<String> names = new LinkedHashSet<>();
            variants(base).forEach((name, variant) -> {
                if (variant == type) {
                    names.add(name);
                }
            });
            if (!names.isEmpty()) {
                return new Membership(tagging(type), names.iterator().next(), names);
            }
        }
        throw new JsonBindException(type.getName() + " is not a registered subtype of its sealed or "
                + "@JsonSubTypes parent");
    }
}
