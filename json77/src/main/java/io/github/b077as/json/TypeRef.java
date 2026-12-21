package io.github.b077as.json;

import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.Arrays;
import java.util.Objects;

/**
 * Captures a generic type: {@code new TypeRef<List<User>>() {}}, or {@code TypeRef.of(List.class, User.class)}.
 */
public abstract class TypeRef<T> {

    private final Type type;

    protected TypeRef() {
        Type superclass = getClass().getGenericSuperclass();
        if (!(superclass instanceof ParameterizedType parameterized) || parameterized.getRawType() != TypeRef.class) {
            throw new IllegalStateException("Create as: new TypeRef<YourType>() {}");
        }
        this.type = parameterized.getActualTypeArguments()[0];
    }

    private TypeRef(Type type) {
        this.type = type;
    }

    /**
     * The same as the anonymous subclass form, without reflection; meant for generated code. The caller is responsible
     * for {@code T} matching the arguments.
     */
    public static <T> TypeRef<T> of(Class<?> raw, Type... arguments) {
        Objects.requireNonNull(raw, "raw");
        if (arguments.length == 0) {
            return new Fixed<>(raw);
        }
        if (arguments.length != raw.getTypeParameters().length) {
            throw new IllegalArgumentException(raw.getName() + " takes " + raw.getTypeParameters().length + " type arguments");
        }
        return new Fixed<>(new Parameterized(raw, arguments.clone()));
    }

    public final Type type() {
        return type;
    }

    private static final class Fixed<T> extends TypeRef<T> {
        Fixed(Type type) {
            super(type);
        }
    }

    private record Parameterized(Class<?> raw, Type[] arguments) implements ParameterizedType {
        @Override
        public Type[] getActualTypeArguments() {
            return arguments.clone();
        }

        @Override
        public Type getRawType() {
            return raw;
        }

        @Override
        public Type getOwnerType() {
            return raw.getEnclosingClass();
        }

        // equal to the JDK's own implementation, so that caches keyed by Type see one type
        @Override
        public boolean equals(Object other) {
            return other instanceof ParameterizedType p && raw.equals(p.getRawType())
                    && Objects.equals(getOwnerType(), p.getOwnerType()) && Arrays.equals(arguments, p.getActualTypeArguments());
        }

        @Override
        public int hashCode() {
            return Arrays.hashCode(arguments) ^ Objects.hashCode(getOwnerType()) ^ raw.hashCode();
        }

        @Override
        public String toString() {
            StringBuilder out = new StringBuilder(raw.getName()).append('<');
            for (int i = 0; i < arguments.length; i++) {
                out.append(i == 0 ? "" : ", ").append(arguments[i].getTypeName());
            }
            return out.append('>').toString();
        }
    }
}
