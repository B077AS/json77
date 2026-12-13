package io.github.b077as.json.internal;

import io.github.b077as.json.bind.DateStyle;
import io.github.b077as.json.bind.Inclusion;
import io.github.b077as.json.bind.JsonAdapter;
import io.github.b077as.json.bind.NamingStrategy;

import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;

/** Data-binding settings. Mutable while a builder fills it, copied before use. */
public final class BindConfig {

    public NamingStrategy naming = NamingStrategy.AS_IS;
    public DateStyle dateStyle = DateStyle.ISO;
    public boolean lenientDates;
    public ZoneId zone = ZoneOffset.UTC;
    public Inclusion inclusion = Inclusion.ALWAYS;
    public boolean failOnUnknown;
    public boolean failOnMissing;
    public boolean coerceScalars;
    public boolean longsAsStrings;
    public boolean unknownEnumAsNull;
    public boolean gsonExposeOnly;
    public boolean includeGetters;
    public boolean checkConstraints;
    public boolean caseInsensitiveEnums;
    public final Map<Class<?>, JsonAdapter<?>> adapters = new HashMap<>();
    public final Map<Class<?>, Class<?>> mixins = new HashMap<>();

    public BindConfig copy() {
        BindConfig copy = new BindConfig();
        copy.naming = naming;
        copy.dateStyle = dateStyle;
        copy.lenientDates = lenientDates;
        copy.zone = zone;
        copy.inclusion = inclusion;
        copy.failOnUnknown = failOnUnknown;
        copy.failOnMissing = failOnMissing;
        copy.coerceScalars = coerceScalars;
        copy.longsAsStrings = longsAsStrings;
        copy.unknownEnumAsNull = unknownEnumAsNull;
        copy.gsonExposeOnly = gsonExposeOnly;
        copy.includeGetters = includeGetters;
        copy.checkConstraints = checkConstraints;
        copy.caseInsensitiveEnums = caseInsensitiveEnums;
        copy.adapters.putAll(adapters);
        copy.mixins.putAll(mixins);
        return copy;
    }
}
