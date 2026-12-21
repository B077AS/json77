package io.github.b077as.json.processor;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import javax.annotation.processing.AbstractProcessor;
import javax.annotation.processing.RoundEnvironment;
import javax.annotation.processing.SupportedAnnotationTypes;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.Element;
import javax.lang.model.element.TypeElement;
import javax.tools.Diagnostic;

/** Writes the native image metadata for every {@code @JsonReflect} type. */
@SupportedAnnotationTypes("io.github.b077as.json.annotation.JsonReflect")
public final class JsonReflectProcessor extends AbstractProcessor {

    private boolean written;

    /** Instantiated by the compiler. */
    public JsonReflectProcessor() {
    }

    @Override
    public SourceVersion getSupportedSourceVersion() {
        return SourceVersion.latestSupported();
    }

    @Override
    public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment round) {
        List<TypeElement> found = new ArrayList<>();
        for (TypeElement annotation : annotations) {
            for (Element element : round.getElementsAnnotatedWith(annotation)) {
                if (element instanceof TypeElement type) {
                    found.add(type);
                }
            }
        }
        if (found.isEmpty() || written) {
            return true;
        }
        written = true;
        found.sort((a, b) -> a.getQualifiedName().toString().compareTo(b.getQualifiedName().toString()));
        NativeHints hints = new NativeHints(processingEnv);
        found.forEach(type -> hints.add(type.asType()));
        try {
            hints.write("json77/" + found.get(0).getQualifiedName(), found.toArray(Element[]::new));
        } catch (IOException e) {
            processingEnv.getMessager().printMessage(Diagnostic.Kind.ERROR, "cannot write native image metadata: " + e.getMessage());
        }
        return true;
    }
}
