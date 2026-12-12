package io.github.b077as.json.internal;

import io.github.b077as.json.JsonBindException;
import io.github.b077as.json.annotation.JsonAsValue;
import io.github.b077as.json.annotation.JsonCreator;
import io.github.b077as.json.annotation.JsonExtras;
import io.github.b077as.json.annotation.JsonFormat;
import io.github.b077as.json.annotation.JsonIgnore;
import io.github.b077as.json.annotation.JsonInclude;
import io.github.b077as.json.annotation.JsonNaming;
import io.github.b077as.json.annotation.JsonProperty;
import io.github.b077as.json.annotation.JsonSecret;
import io.github.b077as.json.annotation.JsonStrict;
import io.github.b077as.json.bind.Inclusion;
import io.github.b077as.json.bind.NamingStrategy;

import java.lang.annotation.Annotation;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.AccessibleObject;
import java.lang.reflect.AnnotatedElement;
import java.lang.reflect.Constructor;
import java.lang.reflect.Executable;
import java.lang.reflect.Field;
import java.lang.reflect.InaccessibleObjectException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Parameter;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Everything json77 knows about one class. Every annotation, from whatever member it sits on, is
 * merged into one {@link Property} and decided once, so no code path can see a different answer.
 */
final class ClassModel {

    static final class Property {
        final String javaName;
        String jsonName;
        String explicitName;
        boolean foreignName;
        final Set<String> aliases = new java.util.LinkedHashSet<>();
        boolean ignored;
        boolean required;
        boolean secret;
        boolean extras;
        boolean asValue;
        JsonProperty.Access access = JsonProperty.Access.READ_WRITE;
        JsonFormat format;
        Inclusion include;
        Type type;
        Field field;
        Method getter;
        Method setter;
        int creatorIndex = -1;
        /** Position in {@link ClassModel#properties}. */
        int index;
        /** The builder method that sets this property, when the class is built that way. */
        Method builderMethod;

        Property(String javaName) {
            this.javaName = javaName;
        }

        void annotate(AnnotatedElement element) {
            Foreign.property(this, element);
            if (element.isAnnotationPresent(JsonIgnore.class)) {
                ignored = true;
            }
            JsonProperty property = element.getAnnotation(JsonProperty.class);
            if (property != null) {
                if (!property.value().isEmpty()) {
                    if (explicitName != null && !foreignName && !explicitName.equals(property.value())) {
                        throw new JsonBindException("conflicting JSON names for property '" + javaName + "'");
                    }
                    explicitName = property.value();
                    foreignName = false;
                }
                Collections.addAll(aliases, property.aliases());
                required |= property.required();
                if (property.access() != JsonProperty.Access.READ_WRITE) {
                    access = property.access();
                }
            }
            secret |= element.isAnnotationPresent(JsonSecret.class);
            extras |= element.isAnnotationPresent(JsonExtras.class);
            asValue |= element.isAnnotationPresent(JsonAsValue.class);
            if (element.isAnnotationPresent(JsonFormat.class)) {
                format = element.getAnnotation(JsonFormat.class);
            }
            if (element.isAnnotationPresent(JsonInclude.class)) {
                include = element.getAnnotation(JsonInclude.class).value();
            }
        }

        boolean serialized() {
            return !ignored && !extras && access != JsonProperty.Access.WRITE_ONLY
                    && (field != null || getter != null);
        }

        boolean deserialized() {
            return !ignored && !extras && access != JsonProperty.Access.READ_ONLY
                    && (creatorIndex >= 0 || field != null || setter != null);
        }

        /**
         * The getter or field as a method handle of type {@code (Object)Object}, made on first use from
         * the member that was already made accessible. Faster than {@code Method.invoke}; no other access.
         */
        private MethodHandle reader;

        Object read(Object instance) {
            MethodHandle handle = reader;
            if (handle == null) {
                try {
                    MethodHandle direct = getter != null ? MethodHandles.lookup().unreflect(getter)
                            : MethodHandles.lookup().unreflectGetter(field);
                    handle = direct.asType(MethodType.methodType(Object.class, Object.class));
                } catch (IllegalAccessException e) {
                    throw new JsonBindException("cannot read '" + javaName + "'", e, null);
                }
                // A benign race: every thread makes an equivalent, immutable handle.
                reader = handle;
            }
            try {
                return (Object) handle.invokeExact(instance);
            } catch (Throwable e) {
                // As Method.invoke would have wrapped it in an InvocationTargetException.
                throw getter != null
                        ? new JsonBindException("the accessor of '" + javaName + "' failed", e, null)
                        : new JsonBindException("cannot read '" + javaName + "'", e, null);
            }
        }

        void write(Object instance, Object value) {
            try {
                if (setter != null) {
                    setter.invoke(instance, value);
                } else {
                    field.set(instance, value);
                }
            } catch (InvocationTargetException e) {
                throw new JsonBindException("the setter of '" + javaName + "' rejected the value", e.getCause(), null);
            } catch (ReflectiveOperationException | IllegalArgumentException e) {
                throw new JsonBindException("cannot set '" + javaName + "'", e, null);
            }
        }

        boolean writable() {
            return setter != null || field != null && !Modifier.isFinal(field.getModifiers());
        }
    }

    final Class<?> type;
    final List<Property> properties;
    /** The properties that are written, in order. */
    final List<Property> written;
    /** The parameter types of {@link #creator}, or null without one. */
    final Class<?>[] creatorParameterTypes;
    final Map<String, Property> byInputName = new HashMap<>();
    final Set<String> ignoredNames = new HashSet<>();
    final Set<String> outputNames = new HashSet<>();
    final boolean strict;
    final Inclusion include;
    Property extras;
    /** Set when the whole object is represented by one value. */
    Property asValue;
    Executable creator;
    final List<Property> creatorProperties = new ArrayList<>();
    Constructor<?> noArgs;
    /** Set together, when instances are made through a builder. */
    Method builderFactory;
    Method builderBuild;
    /** A single-value creator: it receives the whole JSON value. */
    boolean delegatingCreator;

    ClassModel(Class<?> type, BindConfig config) {
        this.type = type;
        Class<?> mixin = config.mixins.get(type);
        Map<String, Property> raw = new LinkedHashMap<>();
        if (type.isRecord()) {
            collectRecord(raw);
        } else {
            collectClass(raw, type);
        }
        if (config.includeGetters && !type.isRecord()) {
            getters(raw, type);
        }
        if (mixin != null) {
            applyMixin(raw, mixin);
        }
        for (Property property : raw.values()) {
            if (property.type != null && ignoredType(Types.raw(property.type))) {
                property.ignored = true;
            }
            if (config.gsonExposeOnly) {
                expose(property);
            }
        }
        chooseCreator(raw, mixin);
        this.properties = new ArrayList<>(raw.values());
        for (int i = 0; i < properties.size(); i++) {
            properties.get(i).index = i;
        }

        // Jackson's class annotations, which subclasses inherit.
        Set<String> classIgnored = new HashSet<>();
        Set<String> readOnly = new HashSet<>();
        Set<String> writeOnly = new HashSet<>();
        boolean ignoreUnknown = false;
        Inclusion foreignInclude = null;
        NamingStrategy foreignNaming = null;
        for (Class<?> current = type; current != null && !Binder.isPlatformClass(current);
                current = current.getSuperclass()) {
            refuseUnsupported(current);
            Annotation ignore = Foreign.jackson(current, "JsonIgnoreProperties");
            if (ignore != null) {
                String[] names = (String[]) Foreign.value(ignore, "value");
                boolean getters = Boolean.TRUE.equals(Foreign.value(ignore, "allowGetters"));
                boolean setters = Boolean.TRUE.equals(Foreign.value(ignore, "allowSetters"));
                Collections.addAll(getters ? readOnly : setters ? writeOnly : classIgnored, names);
                ignoreUnknown |= Boolean.TRUE.equals(Foreign.value(ignore, "ignoreUnknown"));
            }
            Annotation included = Foreign.jackson(current, "JsonInclude");
            if (included != null && foreignInclude == null) {
                foreignInclude = Foreign.inclusion(included);
            }
            if (foreignNaming == null) {
                foreignNaming = Foreign.naming(current);
            }
        }

        JsonInclude classInclude = type.getAnnotation(JsonInclude.class);
        this.include = classInclude != null ? classInclude.value()
                : foreignInclude != null ? foreignInclude : config.inclusion;
        this.strict = type.isAnnotationPresent(JsonStrict.class) || config.failOnUnknown && !ignoreUnknown;
        JsonNaming naming = type.getAnnotation(JsonNaming.class);
        name(naming != null ? naming.value() : foreignNaming != null ? foreignNaming : config.naming,
                classIgnored, readOnly, writeOnly);

        // Everything is decided by now: keep the answers the binder asks for on every instance.
        List<Property> serialized = new ArrayList<>();
        for (Property property : properties) {
            if (property.serialized()) {
                serialized.add(property);
            }
        }
        this.written = List.copyOf(serialized);
        this.creatorParameterTypes = creator == null ? null : creator.getParameterTypes();
    }

    private static void refuseUnsupported(Class<?> type) {
        for (String name : new String[] {"JsonFilter", "JsonIdentityInfo"}) {
            if (Foreign.jackson(type, name) != null) {
                throw new JsonBindException("json77 does not support @" + name + " (on " + type.getName()
                        + "): map the object to a DTO, or register a JsonAdapter");
            }
        }
        Annotation format = Foreign.jackson(type, "JsonFormat");
        if (format != null && Foreign.text(format, "shape").equals("ARRAY")) {
            throw new JsonBindException("json77 does not write objects as arrays: " + type.getName());
        }
        for (Annotation annotation : type.getDeclaredAnnotations()) {
            if (Foreign.isForeign(annotation)) {
                Foreign.databind(annotation, annotation.annotationType().getSimpleName());
            }
        }
    }

    private static boolean ignoredType(Class<?> type) {
        Annotation annotation = Foreign.jackson(type, "JsonIgnoreType");
        return annotation != null && Boolean.TRUE.equals(Foreign.value(annotation, "value"));
    }

    /** Gson's {@code excludeFieldsWithoutExposeAnnotation()}. */
    private static void expose(Property property) {
        Annotation expose = property.field == null ? null : Foreign.gson(property.field, "Expose");
        if (expose == null) {
            property.ignored = true;
            return;
        }
        boolean written = Boolean.TRUE.equals(Foreign.value(expose, "serialize"));
        boolean read = Boolean.TRUE.equals(Foreign.value(expose, "deserialize"));
        if (!written && !read) {
            property.ignored = true;
        } else if (!written) {
            property.access = JsonProperty.Access.WRITE_ONLY;
        } else if (!read) {
            property.access = JsonProperty.Access.READ_ONLY;
        }
    }

    private static Property property(Map<String, Property> raw, String name) {
        return raw.computeIfAbsent(name, Property::new);
    }

    private void collectRecord(Map<String, Property> raw) {
        RecordComponent[] components = type.getRecordComponents();
        Class<?>[] parameterTypes = new Class<?>[components.length];
        for (int i = 0; i < components.length; i++) {
            parameterTypes[i] = components[i].getType();
        }
        Constructor<?> canonical;
        try {
            canonical = type.getDeclaredConstructor(parameterTypes);
        } catch (NoSuchMethodException e) {
            throw new JsonBindException("record without a canonical constructor: " + type.getName(), e, null);
        }
        for (int i = 0; i < components.length; i++) {
            RecordComponent component = components[i];
            Property property = property(raw, component.getName());
            property.type = component.getGenericType();
            property.getter = component.getAccessor();
            access(property.getter);
            property.annotate(component);
            property.annotate(component.getAccessor());
            property.annotate(canonical.getParameters()[i]);
            try {
                property.annotate(type.getDeclaredField(component.getName()));
            } catch (NoSuchFieldException e) {
                throw new JsonBindException("cannot inspect record " + type.getName(), e, null);
            }
        }
        annotatedMethods(raw, type);
    }

    private void collectClass(Map<String, Property> raw, Class<?> current) {
        if (current == null || current == Object.class || current == Record.class || current == Enum.class) {
            return;
        }
        if (Binder.isPlatformClass(current)) {
            throw new JsonBindException(type.getName() + " extends a JDK class; register a JsonAdapter for it");
        }
        collectClass(raw, current.getSuperclass());
        for (Field field : current.getDeclaredFields()) {
            int modifiers = field.getModifiers();
            if (Modifier.isStatic(modifiers) || Modifier.isTransient(modifiers) || field.isSynthetic()) {
                continue;
            }
            Property property = property(raw, field.getName());
            property.field = field;
            property.type = field.getGenericType();
            property.annotate(field);
            access(field);
        }
        annotatedMethods(raw, current);
    }

    private static boolean isAnnotated(Method method) {
        return method.isAnnotationPresent(JsonProperty.class) || method.isAnnotationPresent(JsonIgnore.class)
                || method.isAnnotationPresent(JsonSecret.class) || method.isAnnotationPresent(JsonAsValue.class)
                || method.isAnnotationPresent(JsonFormat.class) || method.isAnnotationPresent(JsonInclude.class)
                || Foreign.present(method);
    }

    private static String logicalName(Map<String, Property> raw, Method method) {
        String name = method.getName();
        if (raw.containsKey(name)) {
            return name;
        }
        for (String prefix : new String[] {"get", "set", "is"}) {
            if (name.length() > prefix.length() && name.startsWith(prefix)
                    && Character.isUpperCase(name.charAt(prefix.length()))) {
                return Character.toLowerCase(name.charAt(prefix.length())) + name.substring(prefix.length() + 1);
            }
        }
        return name;
    }

    private void annotatedMethods(Map<String, Property> raw, Class<?> current) {
        List<Method> methods = new ArrayList<>();
        for (Class<?> implemented : current.getInterfaces()) {
            Collections.addAll(methods, implemented.getDeclaredMethods());
        }
        Collections.addAll(methods, current.getDeclaredMethods());
        for (Method method : methods) {
            if (Modifier.isStatic(method.getModifiers()) || method.isBridge() || method.isSynthetic()
                    || !isAnnotated(method)) {
                continue;
            }
            Property property = property(raw, logicalName(raw, method));
            property.annotate(method);
            if (method.getParameterCount() == 0 && method.getReturnType() != void.class) {
                if (!type.isRecord() || property.getter == null) {
                    access(method);
                    property.getter = method;
                    if (property.type == null) {
                        property.type = method.getGenericReturnType();
                    }
                }
            } else if (method.getParameterCount() == 1) {
                access(method);
                property.setter = method;
                if (property.type == null) {
                    property.type = method.getGenericParameterTypes()[0];
                }
            }
        }
    }

    /** Public {@code getX()} and {@code isX()} methods without a field: computed values, output only. */
    private void getters(Map<String, Property> raw, Class<?> current) {
        if (current == null || Binder.isPlatformClass(current)) {
            return;
        }
        getters(raw, current.getSuperclass());
        for (Method method : current.getDeclaredMethods()) {
            int modifiers = method.getModifiers();
            if (!Modifier.isPublic(modifiers) || Modifier.isStatic(modifiers) || method.isBridge() || method.isSynthetic()
                    || method.getParameterCount() != 0) {
                continue;
            }
            String name = method.getName();
            boolean get = name.length() > 3 && name.startsWith("get") && method.getReturnType() != void.class;
            boolean is = name.length() > 2 && name.startsWith("is")
                    && (method.getReturnType() == boolean.class || method.getReturnType() == Boolean.class);
            if (!get && !is || !Character.isUpperCase(name.charAt(get ? 3 : 2))) {
                continue;
            }
            Property property = property(raw, logicalName(raw, method));
            if (property.field == null && property.getter == null) {
                access(method);
                property.getter = method;
                property.type = method.getGenericReturnType();
            }
        }
    }

    private void applyMixin(Map<String, Property> raw, Class<?> mixin) {
        for (Field field : mixin.getDeclaredFields()) {
            Property property = raw.get(field.getName());
            if (property != null) {
                property.annotate(field);
            }
        }
        for (Method method : mixin.getDeclaredMethods()) {
            Property property = raw.get(logicalName(raw, method));
            if (property != null) {
                property.annotate(method);
            }
        }
    }

    private Executable annotatedCreator() {
        Executable found = null;
        List<Executable> candidates = new ArrayList<>();
        Collections.addAll(candidates, type.getDeclaredConstructors());
        for (Method method : type.getDeclaredMethods()) {
            if (Modifier.isStatic(method.getModifiers()) && type.isAssignableFrom(method.getReturnType())) {
                candidates.add(method);
            }
        }
        for (Executable candidate : candidates) {
            Annotation jackson = Foreign.jackson(candidate, "JsonCreator");
            if (candidate.isAnnotationPresent(JsonCreator.class)
                    || jackson != null && !Foreign.text(jackson, "mode").equals("DISABLED")) {
                if (found != null) {
                    throw new JsonBindException("more than one @JsonCreator on " + type.getName());
                }
                found = candidate;
            }
        }
        return found;
    }

    private void chooseCreator(Map<String, Property> raw, Class<?> mixin) {
        for (Property property : raw.values()) {
            if (property.asValue) {
                if (asValue != null) {
                    throw new JsonBindException("more than one @JsonAsValue on " + type.getName());
                }
                asValue = property;
            }
        }
        creator = annotatedCreator();
        Annotation jackson = creator == null ? null : Foreign.jackson(creator, "JsonCreator");
        if (creator != null && creator.getParameterCount() == 1
                && (asValue != null || jackson != null && Foreign.text(jackson, "mode").equals("DELEGATING"))) {
            delegatingCreator = true;
            access((AccessibleObject) creator);
            return;
        }
        if (creator == null && type.isRecord()) {
            Class<?>[] parameterTypes = new Class<?>[type.getRecordComponents().length];
            for (int i = 0; i < parameterTypes.length; i++) {
                parameterTypes[i] = type.getRecordComponents()[i].getType();
            }
            try {
                creator = type.getDeclaredConstructor(parameterTypes);
            } catch (NoSuchMethodException e) {
                throw new JsonBindException("record without a canonical constructor: " + type.getName(), e, null);
            }
            access((AccessibleObject) creator);
            int index = 0;
            for (RecordComponent component : type.getRecordComponents()) {
                Property property = raw.get(component.getName());
                property.creatorIndex = index++;
                creatorProperties.add(property);
            }
            return;
        }
        if (creator == null) {
            try {
                noArgs = type.getDeclaredConstructor();
            } catch (NoSuchMethodException e) {
                noArgs = null;
            }
            boolean hasFinalState = raw.values().stream().anyMatch(p -> !p.ignored && p.field != null
                    && Modifier.isFinal(p.field.getModifiers()));
            if ((noArgs == null || hasFinalState) && asValue == null && useBuilder(raw)) {
                noArgs = null;
                return;
            }
            Constructor<?>[] constructors = type.getDeclaredConstructors();
            if ((noArgs == null || hasFinalState) && constructors.length >= 1) {
                Constructor<?> named = null;
                int usable = 0;
                for (Constructor<?> candidate : constructors) {
                    if (candidate.getParameterCount() > 0 && !candidate.isSynthetic() && named(candidate)) {
                        named = candidate;
                        usable++;
                    }
                }
                if (usable == 1) {
                    creator = named;
                    noArgs = null;
                }
            }
            if (creator == null) {
                if (noArgs != null) {
                    access(noArgs);
                }
                return;
            }
        }
        access((AccessibleObject) creator);
        Parameter[] parameters = creator.getParameters();
        for (int i = 0; i < parameters.length; i++) {
            Parameter parameter = parameters[i];
            // Read the annotations on their own first, to learn which property this parameter is.
            Property onParameter = new Property("");
            onParameter.annotate(parameter);
            String explicit = onParameter.explicitName;
            String name = parameter.isNamePresent() ? parameter.getName() : null;
            Property property = name != null ? raw.get(name) : null;
            if (property == null && explicit != null) {
                for (Property candidate : raw.values()) {
                    if (explicit.equals(candidate.explicitName) || explicit.equals(candidate.javaName)) {
                        property = candidate;
                        break;
                    }
                }
            }
            if (property == null) {
                if (name == null && explicit == null) {
                    throw new JsonBindException("cannot name the parameters of the creator of " + type.getName()
                            + ": annotate them with @JsonProperty or compile with -parameters");
                }
                property = property(raw, name != null ? name : explicit);
            }
            if (property.creatorIndex >= 0) {
                throw new JsonBindException("two creator parameters map to '" + property.javaName + "' in "
                        + type.getName());
            }
            property.annotate(parameter);
            property.type = parameter.getParameterizedType();
            property.creatorIndex = i;
            creatorProperties.add(property);
        }
    }

    /**
     * Uses a static {@code builder()} (Lombok's {@code @Builder} and {@code @SuperBuilder}, or a
     * hand-written one), so that the builder's defaults apply to members the input leaves out. Only
     * when it has a method for every property, so that nothing from input is silently lost; and only
     * methods named after declared fields are ever called.
     */
    private boolean useBuilder(Map<String, Property> raw) {
        Method factory;
        try {
            factory = type.getDeclaredMethod("builder");
        } catch (NoSuchMethodException e) {
            return false;
        }
        Class<?> builder = factory.getReturnType();
        Method build = method(builder, "build", null);
        if (!Modifier.isStatic(factory.getModifiers()) || build == null
                || !type.isAssignableFrom(build.getReturnType())) {
            return false;
        }
        Map<Property, Method> methods = new HashMap<>();
        for (Property property : raw.values()) {
            boolean needed = !property.ignored
                    && (property.extras || property.access != JsonProperty.Access.READ_ONLY
                            && (property.field != null || property.setter != null));
            if (!needed) {
                continue;
            }
            Method method = property.field == null ? null
                    : method(builder, property.javaName, Types.raw(property.type));
            if (method == null) {
                return false;
            }
            methods.put(property, method);
        }
        access(factory);
        access(build);
        methods.forEach((property, method) -> {
            access(method);
            property.builderMethod = method;
        });
        builderFactory = factory;
        builderBuild = build;
        return true;
    }

    /**
     * An instance method of a builder or its superclasses, with no parameter if {@code parameter} is
     * null, otherwise with one that accepts that type.
     */
    private static Method method(Class<?> builder, String name, Class<?> parameter) {
        for (Class<?> current = builder; current != null && current != Object.class; current = current.getSuperclass()) {
            for (Method method : current.getDeclaredMethods()) {
                if (!method.getName().equals(name) || Modifier.isStatic(method.getModifiers()) || method.isBridge()
                        || method.isSynthetic() || method.getParameterCount() != (parameter == null ? 0 : 1)) {
                    continue;
                }
                if (parameter == null || boxed(method.getParameterTypes()[0]).isAssignableFrom(boxed(parameter))) {
                    return method;
                }
            }
        }
        return null;
    }

    private static Class<?> boxed(Class<?> type) {
        return type.isPrimitive() ? java.lang.reflect.Array.get(java.lang.reflect.Array.newInstance(type, 1), 0)
                .getClass() : type;
    }

    private static boolean named(Constructor<?> constructor) {
        for (Parameter parameter : constructor.getParameters()) {
            if (!parameter.isNamePresent() && !parameter.isAnnotationPresent(JsonProperty.class)
                    && Foreign.jackson(parameter, "JsonProperty") == null) {
                return false;
            }
        }
        return true;
    }

    private void name(NamingStrategy naming, Set<String> classIgnored, Set<String> readOnly, Set<String> writeOnly) {
        for (Property property : properties) {
            property.jsonName = property.explicitName != null ? property.explicitName
                    : naming.translate(property.javaName);
            if (classIgnored.contains(property.jsonName)) {
                property.ignored = true;
            } else if (readOnly.contains(property.jsonName)) {
                property.access = JsonProperty.Access.READ_ONLY;
            } else if (writeOnly.contains(property.jsonName)) {
                property.access = JsonProperty.Access.WRITE_ONLY;
            }
            if (property.ignored) {
                ignoredNames.add(property.jsonName);
                ignoredNames.add(property.javaName);
                ignoredNames.addAll(property.aliases);
            }
        }
        for (Property property : properties) {
            if (property.ignored) {
                continue;
            }
            if (property.extras) {
                if (!Map.class.isAssignableFrom(Types.raw(property.type))) {
                    throw new JsonBindException("@JsonExtras must be a Map in " + type.getName());
                }
                extras = property;
                continue;
            }
            if (property.serialized() && !outputNames.add(property.jsonName)) {
                throw new JsonBindException("two properties are written as '" + property.jsonName + "' in "
                        + type.getName());
            }
            register(property.jsonName, property);
            for (String alias : property.aliases) {
                register(alias, property);
            }
        }
    }

    private void register(String name, Property property) {
        Property previous = byInputName.put(name, property);
        if (previous != null && previous != property) {
            throw new JsonBindException("two properties are read from '" + name + "' in " + type.getName());
        }
    }

    private void access(AccessibleObject member) {
        try {
            member.setAccessible(true);
        } catch (InaccessibleObjectException | SecurityException e) {
            throw new JsonBindException("no reflective access to " + type.getName()
                    + "; in your module-info add: opens <package> to io.github.b077as.json;", e, null);
        }
    }
}
