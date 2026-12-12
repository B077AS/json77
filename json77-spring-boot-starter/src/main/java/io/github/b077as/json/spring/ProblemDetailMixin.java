package io.github.b077as.json.spring;

import io.github.b077as.json.annotation.JsonExtras;
import io.github.b077as.json.annotation.JsonInclude;
import io.github.b077as.json.bind.Inclusion;

import java.net.URI;
import java.util.Map;

/**
 * Makes Spring's {@code ProblemDetail} follow RFC 9457: absent members are left out and extension
 * properties are written at the top level.
 */
public abstract class ProblemDetailMixin {

    @JsonInclude(Inclusion.NON_NULL)
    URI type;

    @JsonInclude(Inclusion.NON_NULL)
    String title;

    @JsonInclude(Inclusion.NON_NULL)
    String detail;

    @JsonInclude(Inclusion.NON_NULL)
    URI instance;

    @JsonExtras
    Map<String, Object> properties;
}
