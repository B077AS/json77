package io.github.b077as.json.spring.boot;

import io.github.b077as.json.Limits;
import io.github.b077as.json.bind.DateStyle;
import io.github.b077as.json.bind.Inclusion;
import io.github.b077as.json.bind.NamingStrategy;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.ZoneId;

/** The {@code json77.*} settings. */
@ConfigurationProperties("json77")
public class Json77Properties {

    /** Whether json77 replaces the default JSON library. */
    private boolean enabled = true;
    /** Indent responses. */
    private boolean pretty;
    private NamingStrategy naming = NamingStrategy.AS_IS;
    private DateStyle dateStyle = DateStyle.ISO;
    /** Accept many date formats and epoch numbers. */
    private boolean lenientDates;
    private ZoneId timeZone = ZoneId.of("Z");
    private Inclusion include = Inclusion.ALWAYS;
    /** Reject request members that the target class does not have. */
    private boolean failOnUnknown;
    /** Reject requests that leave out a record or constructor parameter. */
    private boolean failOnMissing;
    /** Write 64-bit integers as strings so JavaScript keeps every digit. */
    private boolean longsAsStrings;
    /** Also write computed getter values, as Jackson does. */
    private boolean includeGetters;
    /** Bind only fields carrying Gson's {@code @Expose}. */
    private boolean gsonExposeOnly;
    /** Accept enum values in any letter case. */
    private boolean caseInsensitiveEnums;
    /** Enforce Bean Validation constraints ({@code @NotNull}, {@code @Size}, {@code @Min}...) while reading. */
    private boolean checkConstraints;
    private final Limit limits = new Limit();

    /** Resource limits applied to incoming JSON. */
    public static class Limit {
        private int maxDepth = Limits.defaults().maxDepth();
        private long maxDocumentLength = Limits.defaults().maxDocumentLength();
        private int maxStringLength = Limits.defaults().maxStringLength();
        private int maxNumberLength = Limits.defaults().maxNumberLength();
        private int maxEntries = Limits.defaults().maxEntries();
        private long maxValues = Limits.defaults().maxValues();

        public Limits toLimits() {
            return Limits.defaults().withMaxDepth(maxDepth).withMaxDocumentLength(maxDocumentLength)
                    .withMaxStringLength(maxStringLength).withMaxNumberLength(maxNumberLength)
                    .withMaxEntries(maxEntries).withMaxValues(maxValues);
        }

        public int getMaxDepth() {
            return maxDepth;
        }

        public void setMaxDepth(int maxDepth) {
            this.maxDepth = maxDepth;
        }

        public long getMaxDocumentLength() {
            return maxDocumentLength;
        }

        public void setMaxDocumentLength(long maxDocumentLength) {
            this.maxDocumentLength = maxDocumentLength;
        }

        public int getMaxStringLength() {
            return maxStringLength;
        }

        public void setMaxStringLength(int maxStringLength) {
            this.maxStringLength = maxStringLength;
        }

        public int getMaxNumberLength() {
            return maxNumberLength;
        }

        public void setMaxNumberLength(int maxNumberLength) {
            this.maxNumberLength = maxNumberLength;
        }

        public int getMaxEntries() {
            return maxEntries;
        }

        public void setMaxEntries(int maxEntries) {
            this.maxEntries = maxEntries;
        }

        public long getMaxValues() {
            return maxValues;
        }

        public void setMaxValues(long maxValues) {
            this.maxValues = maxValues;
        }
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public boolean isPretty() {
        return pretty;
    }

    public void setPretty(boolean pretty) {
        this.pretty = pretty;
    }

    public NamingStrategy getNaming() {
        return naming;
    }

    public void setNaming(NamingStrategy naming) {
        this.naming = naming;
    }

    public DateStyle getDateStyle() {
        return dateStyle;
    }

    public void setDateStyle(DateStyle dateStyle) {
        this.dateStyle = dateStyle;
    }

    public boolean isLenientDates() {
        return lenientDates;
    }

    public void setLenientDates(boolean lenientDates) {
        this.lenientDates = lenientDates;
    }

    public ZoneId getTimeZone() {
        return timeZone;
    }

    public void setTimeZone(ZoneId timeZone) {
        this.timeZone = timeZone;
    }

    public Inclusion getInclude() {
        return include;
    }

    public void setInclude(Inclusion include) {
        this.include = include;
    }

    public boolean isFailOnUnknown() {
        return failOnUnknown;
    }

    public void setFailOnUnknown(boolean failOnUnknown) {
        this.failOnUnknown = failOnUnknown;
    }

    public boolean isFailOnMissing() {
        return failOnMissing;
    }

    public void setFailOnMissing(boolean failOnMissing) {
        this.failOnMissing = failOnMissing;
    }

    public boolean isLongsAsStrings() {
        return longsAsStrings;
    }

    public void setLongsAsStrings(boolean longsAsStrings) {
        this.longsAsStrings = longsAsStrings;
    }

    public boolean isIncludeGetters() {
        return includeGetters;
    }

    public void setIncludeGetters(boolean includeGetters) {
        this.includeGetters = includeGetters;
    }

    public boolean isGsonExposeOnly() {
        return gsonExposeOnly;
    }

    public void setGsonExposeOnly(boolean gsonExposeOnly) {
        this.gsonExposeOnly = gsonExposeOnly;
    }

    public boolean isCaseInsensitiveEnums() {
        return caseInsensitiveEnums;
    }

    public void setCaseInsensitiveEnums(boolean caseInsensitiveEnums) {
        this.caseInsensitiveEnums = caseInsensitiveEnums;
    }

    public boolean isCheckConstraints() {
        return checkConstraints;
    }

    public void setCheckConstraints(boolean checkConstraints) {
        this.checkConstraints = checkConstraints;
    }

    public Limit getLimits() {
        return limits;
    }
}
