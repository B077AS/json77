package io.github.b077as.json.internal;

import java.lang.reflect.Array;
import java.lang.reflect.GenericArrayType;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.lang.reflect.TypeVariable;
import java.lang.reflect.WildcardType;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Generic type arithmetic. */
final class Types {

    private Types() {
    }

    static Class<?> raw(Type type) {
        if (type instanceof Class<?> c) {
            return c;
        }
        if (type instanceof ParameterizedType p) {
            return raw(p.getRawType());
        }
        if (type instanceof GenericArrayType a) {
            return Array.newInstance(raw(a.getGenericComponentType()), 0).getClass();
        }
        if (type instanceof TypeVariable<?> v) {
            return raw(v.getBounds()[0]);
        }
        if (type instanceof WildcardType w) {
            return raw(w.getUpperBounds()[0]);
        }
        return Object.class;
    }

    /** Replaces type variables; unbound ones become their erasure, which cannot recurse. */
    static Type substitute(Type type, Map<TypeVariable<?>, Type> variables) {
        if (type instanceof Class<?>) {
            return type;
        }
        if (type instanceof TypeVariable<?> v) {
            Type bound = variables.get(v);
            return bound != null ? bound : raw(v);
        }
        if (type instanceof ParameterizedType p) {
            Type[] arguments = p.getActualTypeArguments();
            Type[] resolved = new Type[arguments.length];
            for (int i = 0; i < arguments.length; i++) {
                resolved[i] = substitute(arguments[i], variables);
            }
            return new Parameterized(raw(p), resolved);
        }
        if (type instanceof GenericArrayType a) {
            Type component = substitute(a.getGenericComponentType(), variables);
            return component instanceof Class<?> c ? Array.newInstance(c, 0).getClass() : new GenericArray(component);
        }
        if (type instanceof WildcardType w) {
            return substitute(w.getUpperBounds()[0], variables);
        }
        return Object.class;
    }

    /** The bindings of the type parameters of {@code type} and of all its superclasses. */
    static Map<TypeVariable<?>, Type> variables(Type type) {
        Map<TypeVariable<?>, Type> variables = new HashMap<>();
        Class<?> current = raw(type);
        if (type instanceof ParameterizedType p) {
            bind(variables, current, p.getActualTypeArguments());
        }
        while (current != null && current != Object.class) {
            Type parent = current.getGenericSuperclass();
            Class<?> parentClass = current.getSuperclass();
            if (parent instanceof ParameterizedType p) {
                bind(variables, parentClass, p.getActualTypeArguments());
            }
            current = parentClass;
        }
        return variables;
    }

    private static void bind(Map<TypeVariable<?>, Type> variables, Class<?> declaring, Type[] arguments) {
        TypeVariable<?>[] parameters = declaring.getTypeParameters();
        for (int i = 0; i < parameters.length && i < arguments.length; i++) {
            variables.put(parameters[i], substitute(arguments[i], variables));
        }
    }

    /** The type arguments {@code type} gives to its supertype {@code target}, such as E of a List. */
    static Type[] argumentsOf(Type type, Class<?> target) {
        Class<?> current = raw(type);
        Map<TypeVariable<?>, Type> variables = new HashMap<>();
        if (type instanceof ParameterizedType p) {
            bind(variables, current, p.getActualTypeArguments());
        }
        if (current == target) {
            TypeVariable<?>[] parameters = target.getTypeParameters();
            Type[] result = new Type[parameters.length];
            for (int i = 0; i < parameters.length; i++) {
                result[i] = substitute(parameters[i], variables);
            }
            return result;
        }
        List<Type> parents = new ArrayList<>(Arrays.asList(current.getGenericInterfaces()));
        if (current.getGenericSuperclass() != null) {
            parents.add(current.getGenericSuperclass());
        }
        for (Type parent : parents) {
            if (target.isAssignableFrom(raw(parent))) {
                return argumentsOf(substitute(parent, variables), target);
            }
        }
        Type[] unknown = new Type[target.getTypeParameters().length];
        Arrays.fill(unknown, Object.class);
        return unknown;
    }

    /** Gives a generic subtype the arguments implied by the base type it is read as. */
    static Type subtypeOf(Type base, Class<?> subtype) {
        TypeVariable<?>[] own = subtype.getTypeParameters();
        if (own.length == 0 || !(base instanceof ParameterizedType p)) {
            return subtype;
        }
        Class<?> baseClass = raw(base);
        List<Type> parents = new ArrayList<>(Arrays.asList(subtype.getGenericInterfaces()));
        if (subtype.getGenericSuperclass() != null) {
            parents.add(subtype.getGenericSuperclass());
        }
        Map<TypeVariable<?>, Type> found = new HashMap<>();
        for (Type parent : parents) {
            if (parent instanceof ParameterizedType declared && raw(declared) == baseClass) {
                Type[] declaredArguments = declared.getActualTypeArguments();
                for (int i = 0; i < declaredArguments.length; i++) {
                    if (declaredArguments[i] instanceof TypeVariable<?> v) {
                        found.put(v, p.getActualTypeArguments()[i]);
                    }
                }
            }
        }
        Type[] arguments = new Type[own.length];
        for (int i = 0; i < own.length; i++) {
            arguments[i] = found.containsKey(own[i]) ? found.get(own[i]) : raw(own[i]);
        }
        return new Parameterized(subtype, arguments);
    }

    private record Parameterized(Class<?> rawClass, Type[] arguments) implements ParameterizedType {
        @Override
        public Type[] getActualTypeArguments() {
            return arguments.clone();
        }

        @Override
        public Type getRawType() {
            return rawClass;
        }

        @Override
        public Type getOwnerType() {
            return rawClass.getEnclosingClass();
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof ParameterizedType p && Objects.equals(rawClass, p.getRawType())
                    && Arrays.equals(arguments, p.getActualTypeArguments());
        }

        @Override
        public int hashCode() {
            return rawClass.hashCode() ^ Arrays.hashCode(arguments);
        }
    }

    private record GenericArray(Type component) implements GenericArrayType {
        @Override
        public Type getGenericComponentType() {
            return component;
        }
    }
}
