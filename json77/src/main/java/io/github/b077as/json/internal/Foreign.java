package io.github.b077as.json.internal;

import io.github.b077as.json.JsonBindException;
import io.github.b077as.json.annotation.JsonFormat;
import io.github.b077as.json.bind.DateStyle;
import io.github.b077as.json.bind.Inclusion;
import io.github.b077as.json.bind.NamingStrategy;

import java.lang.annotation.Annotation;
import java.lang.reflect.AnnotatedElement;
import java.lang.reflect.Method;
import java.util.Objects;

/**
 * Understands the Jackson and Gson annotations already on a class, by name, so that neither library
 * is needed. Ignoring them would silently expose what the author had hidden, so the ones that change
 * what is exposed and that json77 cannot honour are refused instead of being skipped.
 */
final class Foreign {

    private static final String JACKSON = "com.fasterxml.jackson.annotation.";
    private static final String JACKSON_2 = "com.fasterxml.jackson.databind.annotation.";
    private static final String JACKSON_3 = "tools.jackson.databind.annotation.";
    private static final String GSON = "com.google.gson.annotations.";

    private Foreign() {
    }

    static boolean isForeign(Annotation annotation) {
        String name = annotation.annotationType().getName();
        return name.startsWith(JACKSON) || name.startsWith(JACKSON_2) || name.startsWith(JACKSON_3)
                || name.startsWith(GSON);
    }

    static boolean present(AnnotatedElement element) {
        for (Annotation annotation : element.getDeclaredAnnotations()) {
            if (isForeign(annotation)) {
                return true;
            }
        }
        return false;
    }

    /** A Jackson annotation by simple name, or null. */
    static Annotation jackson(AnnotatedElement element, String simpleName) {
        return find(element, JACKSON + simpleName);
    }

    static Annotation gson(AnnotatedElement element, String simpleName) {
        return find(element, GSON + simpleName);
    }

    private static Annotation find(AnnotatedElement element, String type) {
        for (Annotation annotation : element.getDeclaredAnnotations()) {
            if (annotation.annotationType().getName().equals(type)) {
                return annotation;
            }
        }
        return null;
    }

    static Object value(Annotation annotation, String name) {
        try {
            Method method = annotation.annotationType().getMethod(name);
            method.setAccessible(true);
            return method.invoke(annotation);
        } catch (NoSuchMethodException e) {
            return null;
        } catch (ReflectiveOperationException e) {
            throw new JsonBindException("cannot read @" + annotation.annotationType().getSimpleName(), e, null);
        }
    }

    static String text(Annotation annotation, String name) {
        Object value = value(annotation, name);
        return value == null ? "" : value.toString();
    }

    private static JsonBindException unsupported(Annotation annotation, String advice) {
        return new JsonBindException("json77 does not support @" + annotation.annotationType().getName() + ": "
                + advice);
    }

    /** Applies the annotations of a field, accessor or parameter. json77's own always win. */
    static void property(ClassModel.Property property, AnnotatedElement element) {
        for (Annotation annotation : element.getDeclaredAnnotations()) {
            if (!isForeign(annotation)) {
                continue;
            }
            String type = annotation.annotationType().getName();
            String simple = annotation.annotationType().getSimpleName();
            if (type.startsWith(JACKSON)) {
                jacksonProperty(property, annotation, simple);
            } else if (type.startsWith(GSON)) {
                gsonProperty(property, annotation, simple);
            } else {
                databind(annotation, simple);
            }
        }
    }

    private static void name(ClassModel.Property property, String name) {
        if (!name.isEmpty() && property.explicitName == null) {
            property.explicitName = name;
            property.foreignName = true;
        }
    }

    private static void jacksonProperty(ClassModel.Property property, Annotation annotation, String simple) {
        switch (simple) {
            case "JsonIgnore" -> property.ignored |= Boolean.TRUE.equals(value(annotation, "value"));
            case "JsonBackReference" -> property.ignored = true;
            case "JsonProperty" -> {
                name(property, text(annotation, "value"));
                property.required |= Boolean.TRUE.equals(value(annotation, "required"));
                String access = text(annotation, "access");
                if (access.equals("READ_ONLY")) {
                    property.access = io.github.b077as.json.annotation.JsonProperty.Access.READ_ONLY;
                } else if (access.equals("WRITE_ONLY")) {
                    property.access = io.github.b077as.json.annotation.JsonProperty.Access.WRITE_ONLY;
                }
            }
            case "JsonGetter", "JsonSetter" -> name(property, text(annotation, "value"));
            case "JsonAlias" -> {
                for (String alias : (String[]) value(annotation, "value")) {
                    property.aliases.add(alias);
                }
            }
            case "JsonInclude" -> property.include = inclusion(annotation);
            case "JsonFormat" -> property.format = format(annotation);
            case "JsonValue" -> property.asValue |= Boolean.TRUE.equals(value(annotation, "value"));
            case "JsonAnyGetter", "JsonAnySetter" -> property.extras = true;
            case "JsonIgnoreProperties" -> {
                // Commonly used to hide ORM proxy internals, which json77 never writes anyway.
                for (String name : (String[]) value(annotation, "value")) {
                    if (!name.equals("hibernateLazyInitializer") && !name.equals("handler")) {
                        throw unsupported(annotation, "ignore the members on the nested class itself");
                    }
                }
            }
            case "JsonUnwrapped" -> {
                if (!Boolean.FALSE.equals(value(annotation, "enabled"))) {
                    property.unwrap(text(annotation, "prefix"), text(annotation, "suffix"));
                }
            }
            case "JsonView", "JsonFilter", "JsonIdentityInfo", "JsonRawValue", "JsonIncludeProperties",
                 "JacksonInject" -> throw unsupported(annotation, "map the object to a DTO, or register a JsonAdapter");
            default -> {
                // Creator, type and naming annotations are read elsewhere; the rest only document.
            }
        }
    }

    private static void gsonProperty(ClassModel.Property property, Annotation annotation, String simple) {
        if (simple.equals("SerializedName")) {
            name(property, text(annotation, "value"));
            Object alternates = value(annotation, "alternate");
            if (alternates != null) {
                for (String alias : (String[]) alternates) {
                    property.aliases.add(alias);
                }
            }
        } else if (simple.equals("JsonAdapter")) {
            throw unsupported(annotation, "register a io.github.b077as.json.bind.JsonAdapter instead");
        }
    }

    /** A custom serializer changes the output in ways only it knows; a builder hint is harmless. */
    static void databind(Annotation annotation, String simple) {
        if (simple.equals("JsonSerialize")) {
            throw unsupported(annotation, "register a JsonAdapter instead");
        }
        if (simple.equals("JsonDeserialize")) {
            for (Method method : annotation.annotationType().getDeclaredMethods()) {
                if (!method.getName().equals("builder")
                        && !Objects.deepEquals(method.getDefaultValue(), value(annotation, method.getName()))) {
                    throw unsupported(annotation, "register a JsonAdapter instead");
                }
            }
        }
    }

    static Inclusion inclusion(Annotation annotation) {
        String value = text(annotation, "value");
        return switch (value) {
            case "NON_NULL", "NON_ABSENT" -> Inclusion.NON_NULL;
            case "NON_EMPTY" -> Inclusion.NON_EMPTY;
            case "NON_DEFAULT" -> Inclusion.NON_DEFAULT;
            case "ALWAYS" -> Inclusion.ALWAYS;
            case "USE_DEFAULTS" -> null;
            default -> throw unsupported(annotation, "only ALWAYS, NON_NULL, NON_EMPTY and NON_DEFAULT are available");
        };
    }

    private static JsonFormat format(Annotation annotation) {
        String pattern = text(annotation, "pattern");
        String shape = text(annotation, "shape");
        String zone = text(annotation, "timezone").startsWith("##") ? "" : text(annotation, "timezone");
        DateStyle date = shape.equals("NUMBER") || shape.equals("NUMBER_INT") ? DateStyle.EPOCH_MILLIS
                : DateStyle.DEFAULT;
        if (shape.equals("ARRAY") || shape.equals("OBJECT") || shape.equals("POJO")) {
            throw unsupported(annotation, "that shape is not available");
        }
        boolean asString = shape.equals("STRING") && pattern.isEmpty();
        return new JsonFormat() {
            @Override
            public String pattern() {
                return pattern;
            }

            @Override
            public String zone() {
                return zone;
            }

            @Override
            public DateStyle date() {
                return date;
            }

            @Override
            public boolean asString() {
                return asString;
            }

            @Override
            public Class<? extends Annotation> annotationType() {
                return JsonFormat.class;
            }
        };
    }

    /** The strategy named by Jackson's {@code @JsonNaming}, or null if the class has none. */
    static NamingStrategy naming(Class<?> type) {
        for (String annotationType : new String[] {JACKSON_2 + "JsonNaming", JACKSON_3 + "JsonNaming"}) {
            Annotation annotation = find(type, annotationType);
            if (annotation == null) {
                continue;
            }
            String strategy = ((Class<?>) value(annotation, "value")).getSimpleName();
            return switch (strategy) {
                case "SnakeCaseStrategy" -> NamingStrategy.SNAKE_CASE;
                case "UpperSnakeCaseStrategy" -> NamingStrategy.SCREAMING_SNAKE_CASE;
                case "KebabCaseStrategy" -> NamingStrategy.KEBAB_CASE;
                case "UpperCamelCaseStrategy" -> NamingStrategy.PASCAL_CASE;
                case "LowerCaseStrategy" -> NamingStrategy.LOWER_CASE;
                case "LowerCamelCaseStrategy" -> NamingStrategy.AS_IS;
                default -> throw unsupported(annotation, "use a json77 NamingStrategy");
            };
        }
        return null;
    }
}
