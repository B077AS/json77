/**
 * json77: secure-by-default JSON. To let it bind your classes, add to your own module:
 * {@code opens your.model.package to io.github.b077as.json;}
 */
module io.github.b077as.json {
    requires static java.sql;
    requires static transitive java.compiler;   // only the build-time processor package needs it

    exports io.github.b077as.json;
    exports io.github.b077as.json.annotation;
    exports io.github.b077as.json.processor;
    exports io.github.b077as.json.bind;
    exports io.github.b077as.json.stream;
    exports io.github.b077as.json.time;
    exports io.github.b077as.json.query;
    exports io.github.b077as.json.schema;
    exports io.github.b077as.json.tools;
}
